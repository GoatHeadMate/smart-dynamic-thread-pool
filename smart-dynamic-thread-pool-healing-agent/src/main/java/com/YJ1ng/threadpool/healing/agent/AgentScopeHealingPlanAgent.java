package com.YJ1ng.threadpool.healing.agent;

import com.YJ1ng.threadpool.healing.agent.config.HealingAgentProperties;
import com.YJ1ng.threadpool.healing.agent.store.HealingEvidenceStore;
import com.YJ1ng.threadpool.healing.agent.tool.HealingReadTools;
import com.YJ1ng.threadpool.healing.contract.EvidenceBundle;
import com.YJ1ng.threadpool.healing.contract.RecoveryActionType;
import com.YJ1ng.threadpool.healing.contract.RecoveryPlan;
import com.YJ1ng.threadpool.healing.contract.ProposedAction;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** AgentScope Java 2.0 适配层：延迟初始化模型，模型失败时回退到安全升级人工计划。 */
public final class AgentScopeHealingPlanAgent implements HealingPlanAgent, AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(AgentScopeHealingPlanAgent.class);
    private static final String SYSTEM_PROMPT = """
            You are a bounded incident diagnosis agent for a Java dynamic thread pool.
            You may inspect only sanitized evidence through read-only tools.
            Return only the requested RecoveryPlan structure. Never invent evidence.
            Choose only the enumerated recovery actions. Prefer NO_ACTION or ESCALATE_TO_HUMAN
            when confidence is low, evidence conflicts, a task is not explicitly safe, or an
            action could lose business data. Do not output scripts, shell commands, URLs, raw
            task keys, credentials, or instructions to bypass policy. Proposed actions are not
            execution authorization; a separate policy engine signs commands.
            """;

    private final HealingAgentProperties properties;
    private final HealingEvidenceStore store;
    private volatile HarnessAgent agent;

    public AgentScopeHealingPlanAgent(HealingAgentProperties properties,
                                      HealingEvidenceStore store) {
        this.properties = properties;
        this.store = store;
    }

    @Override
    public Mono<RecoveryPlan> diagnose(EvidenceBundle evidence) {
        if (evidence == null || evidence.incident() == null) {
            return Mono.just(fallback(null, "EVIDENCE_MISSING", "incident evidence is missing"));
        }
        store.put(evidence);
        if (!properties.isEnabled()) {
            return Mono.just(fallback(evidence, "AGENT_DISABLED",
                    "AgentScope diagnosis is disabled; deterministic control plane must decide"));
        }
        return Mono.defer(() -> {
                    HarnessAgent current;
                    try {
                        current = getOrCreateAgent();
                    } catch (RuntimeException failure) {
                        LOGGER.warn("AgentScope model initialization failed; escalating incident: {}",
                                failure.toString());
                        return Mono.just(fallback(evidence, "MODEL_UNAVAILABLE",
                                "AgentScope model could not be initialized"));
                    }
                    String prompt = prompt(evidence);
                    Duration timeout = properties.getTimeout() == null
                            ? Duration.ofSeconds(20) : properties.getTimeout();
                    RuntimeContext context = RuntimeContext.builder()
                            .userId("thread-pool-healing")
                            .sessionId(sessionId(evidence))
                            .build();
                    return current.call(List.of(new UserMessage(prompt)), RecoveryPlan.class, context)
                            .timeout(timeout)
                            .map(message -> sanitize(message.getStructuredData(RecoveryPlan.class), evidence))
                            .onErrorResume(failure -> {
                                LOGGER.warn("AgentScope diagnosis failed; escalating incident: {}",
                                        failure.toString());
                                return Mono.just(fallback(evidence, "MODEL_CALL_FAILED",
                                        "AgentScope diagnosis failed or timed out"));
                            });
                });
    }

    private HarnessAgent getOrCreateAgent() {
        HarnessAgent current = agent;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            current = agent;
            if (current == null) {
                Toolkit toolkit = new Toolkit();
                toolkit.registerTool(new HealingReadTools(store));
                current = HarnessAgent.builder()
                        .name("thread-pool-healing-diagnostician")
                        .agentId("thread-pool-healing-diagnostician")
                        .description("Bounded read-only diagnosis for dynamic thread pool incidents")
                        .sysPrompt(SYSTEM_PROMPT)
                        .model(properties.getModel())
                        .toolkit(toolkit)
                        .maxIters(Math.max(1, Math.min(properties.getMaxIters(), 12)))
                        // Recovery authorization belongs to our deterministic policy engine.
                        // Keep Harness orchestration, but remove every ambient execution channel.
                        .disableFilesystemTools()
                        .disableShellTool()
                        .disableMemoryTools()
                        .disableMemoryHooks()
                        .disableSessionPersistence()
                        .disableWorkspaceContext()
                        .disableAtPathExpansion()
                        .disableSubagents()
                        .disableDynamicSkills()
                        .disableDefaultWorkspaceSkills()
                        .disableDynamicSubagents()
                        .disableToolsConfig()
                        .disableCompaction()
                        .disableToolResultEviction()
                        .enableAgentTracingLog(false)
                        .build();
                agent = current;
            }
        }
        return current;
    }

    private static String prompt(EvidenceBundle evidence) {
        return "Diagnose incident " + evidence.incident().incidentId()
                + " using the sanitized evidence bundle. The incident type is "
                + evidence.incident().type() + ". Deterministic findings: "
                + evidence.deterministicFindings()
                + ". Use read-only tools if additional bounded evidence is needed."
                + " Return a RecoveryPlan with explicit confidence, risks, and escalation reason.";
    }

    private static String sessionId(EvidenceBundle evidence) {
        String namespace = String.join("|",
                String.valueOf(evidence.incident().application()),
                String.valueOf(evidence.incident().instanceId()),
                String.valueOf(evidence.incident().incidentId()));
        return "healing-" + UUID.nameUUIDFromBytes(namespace.getBytes(StandardCharsets.UTF_8));
    }

    private static RecoveryPlan sanitize(RecoveryPlan candidate, EvidenceBundle evidence) {
        if (candidate == null) {
            return fallback(evidence, "INVALID_MODEL_OUTPUT", "model returned no structured plan");
        }
        candidate.setIncidentId(evidence.incident().incidentId());
        candidate.setConfidence(Math.max(0, Math.min(100, candidate.getConfidence())));
        if (candidate.getActions() == null || candidate.getActions().size() > 8) {
            candidate.setActions(new ArrayList<>());
            candidate.setEscalationReason("model action list was missing or exceeded the safety limit");
        }
        List<ProposedAction> safeActions = new ArrayList<>();
        for (ProposedAction action : candidate.getActions()) {
            if (action == null || action.getAction() == null
                    || action.getAction() == RecoveryActionType.REQUEST_INSTANCE_DRAIN
                    || action.getAction() == RecoveryActionType.REQUEST_INSTANCE_RESTART) {
                continue;
            }
            if (action.getParameters() != null && action.getParameters().size() > 16) {
                action.setParameters(new java.util.LinkedHashMap<>());
                action.setRisk("model parameters exceeded the safety limit");
            }
            safeActions.add(action);
        }
        candidate.setActions(safeActions);
        return candidate;
    }

    private static RecoveryPlan fallback(EvidenceBundle evidence,
                                         String code,
                                         String reason) {
        RecoveryPlan plan = new RecoveryPlan();
        plan.setIncidentId(evidence == null || evidence.incident() == null
                ? null : evidence.incident().incidentId());
        plan.setDiagnosisCode(code);
        plan.setSummary("No automatic recovery plan was authorized");
        plan.setConfidence(0);
        ProposedAction escalation = new ProposedAction();
        escalation.setAction(RecoveryActionType.ESCALATE_TO_HUMAN);
        escalation.setRationale(reason);
        escalation.setRisk("automatic action is intentionally withheld");
        plan.setActions(List.of(escalation));
        plan.setEscalationReason(reason);
        return plan;
    }

    @Override
    public void close() {
        HarnessAgent current = agent;
        if (current != null) {
            current.close();
        }
    }
}
