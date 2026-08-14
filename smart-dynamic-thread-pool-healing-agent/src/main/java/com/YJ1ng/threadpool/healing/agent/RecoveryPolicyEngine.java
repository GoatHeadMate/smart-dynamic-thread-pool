package com.YJ1ng.threadpool.healing.agent;

import com.YJ1ng.threadpool.healing.agent.config.HealingAgentProperties;
import com.YJ1ng.threadpool.healing.contract.EvidenceBundle;
import com.YJ1ng.threadpool.healing.contract.HealingMode;
import com.YJ1ng.threadpool.healing.contract.IncidentType;
import com.YJ1ng.threadpool.healing.contract.PoolSample;
import com.YJ1ng.threadpool.healing.contract.ProposedAction;
import com.YJ1ng.threadpool.healing.contract.RecoveryActionType;
import com.YJ1ng.threadpool.healing.contract.RecoveryCommand;
import com.YJ1ng.threadpool.healing.contract.RecoveryDecision;
import com.YJ1ng.threadpool.healing.contract.RecoveryPlan;
import com.YJ1ng.threadpool.healing.contract.security.RecoveryCommandSignature;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 控制面策略引擎。它把 AgentScope 的候选动作压缩到固定白名单、证据边界和配置版本内。
 * 已知的低风险故障有确定性 Runbook，因此模型关闭时仍可执行有限的 SAFE_AUTO 动作。
 */
final class RecoveryPolicyEngine {

    private final HealingAgentProperties properties;

    RecoveryPolicyEngine(HealingAgentProperties properties) {
        this.properties = properties;
    }

    RecoveryDecision decide(EvidenceBundle evidence, RecoveryPlan modelPlan) {
        Instant now = Instant.now();
        String decisionId = UUID.randomUUID().toString();
        HealingMode mode = properties.getMode() == null ? HealingMode.OBSERVE : properties.getMode();
        if (evidence == null || evidence.incident() == null) {
            return new RecoveryDecision(modelPlan, null, decisionId, mode, false,
                    "EVIDENCE_MISSING", now);
        }
        if (!mode.allowsAutomaticExecution()) {
            return new RecoveryDecision(modelPlan, null, decisionId, mode, false,
                    "MODE_DOES_NOT_ALLOW_AUTOMATIC_EXECUTION", now);
        }
        if (attemptLimitReached(evidence)) {
            return new RecoveryDecision(modelPlan, null, decisionId, mode, false,
                    "RECOVERY_ATTEMPT_LIMIT_REACHED", now);
        }
        ProposedAction action = selectAction(evidence, modelPlan);
        if (action == null || action.getAction() == null) {
            return new RecoveryDecision(modelPlan, null, decisionId, mode, false,
                    "NO_SAFE_ACTION", now);
        }
        RecoveryCommand command = buildCommand(evidence, action, decisionId, now);
        if (command == null) {
            return new RecoveryDecision(modelPlan, null, decisionId, mode, false,
                    "ACTION_FAILED_POLICY_VALIDATION", now);
        }
        String secret = properties.getCommandSigningSecret();
        if (secret == null || secret.trim().isEmpty()) {
            return new RecoveryDecision(modelPlan, null, decisionId, mode, false,
                    "COMMAND_SIGNING_SECRET_MISSING", now);
        }
        command.setSignature(RecoveryCommandSignature.sign(secret, command));
        return new RecoveryDecision(modelPlan, command, decisionId, mode, true,
                "SAFE_ACTION_SIGNED", now);
    }

    private boolean attemptLimitReached(EvidenceBundle evidence) {
        int limit = Math.max(1, Math.min(properties.getMaxAutomaticRecoveryAttempts(), 10));
        return evidence.incident().recoveryAttempts() >= limit;
    }

    private ProposedAction selectAction(EvidenceBundle evidence, RecoveryPlan modelPlan) {
        if (modelPlan != null && modelPlan.getConfidence() >= boundedConfidence()
                && modelPlan.getActions() != null) {
            for (ProposedAction action : modelPlan.getActions()) {
                if (isLocalCandidate(action)) {
                    return action;
                }
            }
        }
        // A model fallback is deliberately not an authorization path. Deterministic
        // runbooks may still be selected below for known low-risk incident types.
        return deterministicAction(evidence);
    }

    private ProposedAction deterministicAction(EvidenceBundle evidence) {
        IncidentType type = evidence.incident().type();
        RecoveryActionType actionType;
        switch (type) {
            case WORKER_STARVATION -> actionType = RecoveryActionType.TRIGGER_WORKER_RECOVERY;
            case JVM_MEMORY_PRESSURE, COMPLETION_BACKPRESSURE, POOL_SATURATION,
                    REJECTION_SURGE -> actionType = RecoveryActionType.SET_ADMISSION_SHED_LOW_PRIORITY;
            case PROGRESS_STALLED -> {
                boolean hasSafeQueuedTask = evidence.runningTasks().stream()
                        .anyMatch(task -> "QUEUED".equals(task.state())
                                && task.recoveryHints() != null
                                && task.recoveryHints().safeToCancelWhileQueued());
                if (!hasSafeQueuedTask) {
                    return null;
                }
                ProposedAction action = proposed(RecoveryActionType.CANCEL_OVERDUE_QUEUED_TASKS,
                        evidence.incident().poolName());
                action.getParameters().put("overdueMillis", "30000");
                return action;
            }
            default -> {
                return null;
            }
        }
        return proposed(actionType, evidence.incident().poolName());
    }

    private RecoveryCommand buildCommand(EvidenceBundle evidence,
                                         ProposedAction proposed,
                                         String decisionId,
                                         Instant now) {
        RecoveryActionType action = proposed.getAction();
        if (!isLocalCandidate(proposed)) {
            return null;
        }
        String poolName = normalizePoolName(evidence, proposed);
        PoolSample sample = latestSample(evidence, poolName);
        if (requiresPool(action) && (poolName == null || sample == null)) {
            return null;
        }
        Map<String, String> parameters = boundedParameters(proposed.getParameters());
        if (!validateParameters(evidence, action, poolName, sample, proposed, parameters)) {
            return null;
        }
        Instant expiresAt = now.plus(commandExpiration());
        RecoveryCommand command = new RecoveryCommand();
        command.setCommandId(UUID.randomUUID().toString());
        command.setIncidentId(evidence.incident().incidentId());
        command.setApplication(evidence.incident().application());
        command.setInstanceId(evidence.incident().instanceId());
        command.setPoolName(poolName);
        command.setAction(action);
        command.setParameters(parameters);
        command.setExpectedConfigVersion(sample == null ? -1L : sample.configVersion());
        command.setIssuedAt(now);
        command.setExpiresAt(expiresAt);
        command.setPolicyDecisionId(decisionId);
        return command;
    }

    private boolean validateParameters(EvidenceBundle evidence,
                                       RecoveryActionType action,
                                       String poolName,
                                       PoolSample sample,
                                       ProposedAction proposed,
                                       Map<String, String> parameters) {
        if (action == RecoveryActionType.INTERRUPT_SAFE_RUNNING_TASK) {
            String hash = firstNonBlank(proposed.getTaskKeyHash(), parameters.get("taskKeyHash"));
            if (hash == null || !evidence.runningTasks().stream().anyMatch(task ->
                    poolName.equals(task.poolName()) && hash.equals(task.taskKeyHash())
                            && "RUNNING".equals(task.state())
                            && task.recoveryHints() != null
                            && task.recoveryHints().safeToInterruptWhenRunning())) {
                return false;
            }
            parameters.put("taskKeyHash", hash);
        }
        if (action == RecoveryActionType.CANCEL_OVERDUE_QUEUED_TASKS) {
            long overdue = parseLong(parameters.get("overdueMillis"), 30_000L);
            if (overdue <= 0L || overdue > 86_400_000L) {
                return false;
            }
            parameters.put("overdueMillis", Long.toString(overdue));
        }
        if (action == RecoveryActionType.SET_ADMISSION_SHED_LOW_PRIORITY
                || action == RecoveryActionType.SET_ADMISSION_PAUSED) {
            long ttl = parseLong(parameters.get("ttlMillis"), 60_000L);
            if (ttl <= 0L || ttl > 3_600_000L) {
                return false;
            }
            parameters.put("ttlMillis", Long.toString(ttl));
        }
        if (action == RecoveryActionType.TEMPORARY_RESIZE) {
            int core = parseInt(parameters.get("coreSize"), -1);
            int max = parseInt(parameters.get("maxSize"), -1);
            long ttl = parseLong(parameters.get("ttlMillis"), -1L);
            if (sample == null || !sample.queueResizable()
                    || core <= 0 || max < core || ttl <= 0L || ttl > 3_600_000L
                    || core > 64 || max > 256
                    || core > Math.max(sample.coreSize() * 2, sample.coreSize() + 1)) {
                return false;
            }
            parameters.put("coreSize", Integer.toString(core));
            parameters.put("maxSize", Integer.toString(max));
            parameters.put("ttlMillis", Long.toString(ttl));
            parameters.putIfAbsent("queueCapacity", Integer.toString(sample.queueCapacity()));
        }
        return true;
    }

    private boolean isLocalCandidate(ProposedAction action) {
        if (action == null || action.getAction() == null) {
            return false;
        }
        return switch (action.getAction()) {
            case TRIGGER_WORKER_RECOVERY, CANCEL_OVERDUE_QUEUED_TASKS,
                    INTERRUPT_SAFE_RUNNING_TASK, SET_ADMISSION_NORMAL,
                    SET_ADMISSION_SHED_LOW_PRIORITY, SET_ADMISSION_PAUSED,
                    TEMPORARY_RESIZE, RESTORE_BASELINE_CONFIG -> true;
            default -> false;
        };
    }

    private static boolean requiresPool(RecoveryActionType action) {
        return action != RecoveryActionType.NO_ACTION
                && action != RecoveryActionType.ESCALATE_TO_HUMAN;
    }

    private String normalizePoolName(EvidenceBundle evidence, ProposedAction action) {
        String proposedPool = firstNonBlank(action.getPoolName(), evidence.incident().poolName());
        if (proposedPool == null) {
            return null;
        }
        return evidence.recentSamples().stream().anyMatch(sample -> proposedPool.equals(sample.poolName()))
                ? proposedPool : null;
    }

    private static PoolSample latestSample(EvidenceBundle evidence, String poolName) {
        PoolSample latest = null;
        for (PoolSample sample : evidence.recentSamples()) {
            if (poolName != null && poolName.equals(sample.poolName())
                    && (latest == null || sample.sampledAt().isAfter(latest.sampledAt()))) {
                latest = sample;
            }
        }
        return latest;
    }

    private Map<String, String> boundedParameters(Map<String, String> source) {
        Map<String, String> result = new LinkedHashMap<>();
        if (source == null) {
            return result;
        }
        for (Map.Entry<String, String> entry : source.entrySet()) {
            if (result.size() >= 16 || entry.getKey() == null || entry.getValue() == null
                    || entry.getKey().length() > 64 || entry.getValue().length() > 256) {
                continue;
            }
            result.put(entry.getKey(), entry.getValue());
        }
        return result;
    }

    private int boundedConfidence() {
        return Math.max(0, Math.min(properties.getMinimumConfidence(), 100));
    }

    private Duration commandExpiration() {
        Duration duration = properties.getCommandExpiration();
        return duration == null ? Duration.ofSeconds(30)
                : duration.compareTo(Duration.ZERO) <= 0 ? Duration.ofSeconds(30)
                : duration.compareTo(Duration.ofMinutes(5)) > 0 ? Duration.ofMinutes(5) : duration;
    }

    private static ProposedAction proposed(RecoveryActionType action, String poolName) {
        ProposedAction proposed = new ProposedAction();
        proposed.setAction(action);
        proposed.setPoolName(poolName);
        proposed.setRationale("deterministic low-risk runbook");
        proposed.setRisk("bounded local action; verify metrics after execution");
        return proposed;
    }

    private static String firstNonBlank(String first, String second) {
        return first != null && !first.isBlank() ? first
                : second != null && !second.isBlank() ? second : null;
    }

    private static long parseLong(String value, long fallback) {
        try {
            return value == null ? fallback : Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static int parseInt(String value, int fallback) {
        try {
            return value == null ? fallback : Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
