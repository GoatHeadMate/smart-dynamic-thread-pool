package com.YJ1ng.threadpool.healing.agent;

import com.YJ1ng.threadpool.healing.agent.config.HealingAgentProperties;
import com.YJ1ng.threadpool.healing.agent.store.HealingEvidenceStore;
import com.YJ1ng.threadpool.healing.contract.AdmissionMode;
import com.YJ1ng.threadpool.healing.contract.DeadlockReport;
import com.YJ1ng.threadpool.healing.contract.EvidenceBundle;
import com.YJ1ng.threadpool.healing.contract.HealingMode;
import com.YJ1ng.threadpool.healing.contract.Incident;
import com.YJ1ng.threadpool.healing.contract.IncidentSeverity;
import com.YJ1ng.threadpool.healing.contract.IncidentStatus;
import com.YJ1ng.threadpool.healing.contract.IncidentType;
import com.YJ1ng.threadpool.healing.contract.PoolSample;
import com.YJ1ng.threadpool.healing.contract.RecoveryActionType;
import com.YJ1ng.threadpool.healing.contract.RecoveryPlan;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class HealingDecisionServiceTest {

    @Test
    void observeModeNeverReturnsExecutableCommand() {
        HealingAgentProperties properties = new HealingAgentProperties();
        properties.setMode(HealingMode.OBSERVE);
        HealingEvidenceStore store = new HealingEvidenceStore(10);
        HealingDecisionService service = new HealingDecisionService(
                evidence -> Mono.just(plan(RecoveryActionType.TRIGGER_WORKER_RECOVERY)), properties, store);

        var decision = service.decide(evidence(IncidentType.WORKER_STARVATION, 0)).block();

        assertThat(decision).isNotNull();
        assertThat(decision.executionAllowed()).isFalse();
        assertThat(decision.command()).isNull();
        assertThat(decision.decisionReason()).isEqualTo("MODE_DOES_NOT_ALLOW_AUTOMATIC_EXECUTION");
        assertThat(store.decisions("incident-1")).singleElement()
                .satisfies(record -> assertThat(record.executionAllowed()).isFalse());
    }

    @Test
    void safeAutoSignsBoundedDeterministicCommand() {
        HealingAgentProperties properties = new HealingAgentProperties();
        properties.setMode(HealingMode.SAFE_AUTO);
        properties.setCommandSigningSecret("test-secret");
        HealingDecisionService service = new HealingDecisionService(
                evidence -> Mono.just(plan(RecoveryActionType.TRIGGER_WORKER_RECOVERY)), properties,
                new HealingEvidenceStore(10));

        var decision = service.decide(evidence(IncidentType.WORKER_STARVATION, 0)).block();

        assertThat(decision).isNotNull();
        assertThat(decision.executionAllowed()).isTrue();
        assertThat(decision.command()).isNotNull();
        assertThat(decision.command().getAction()).isEqualTo(RecoveryActionType.TRIGGER_WORKER_RECOVERY);
        assertThat(decision.command().getSignature()).isNotBlank();
        assertThat(decision.command().getExpectedConfigVersion()).isEqualTo(7L);
    }

    @Test
    void fixedArrayCannotBeSelectedForTemporaryResize() {
        HealingAgentProperties properties = new HealingAgentProperties();
        properties.setMode(HealingMode.SAFE_AUTO);
        properties.setCommandSigningSecret("test-secret");
        HealingDecisionService service = new HealingDecisionService(
                evidence -> Mono.just(plan(RecoveryActionType.TEMPORARY_RESIZE)), properties,
                new HealingEvidenceStore(10));

        var decision = service.decide(evidence(IncidentType.POOL_SATURATION, 0,
                "ARRAY", false)).block();

        assertThat(decision).isNotNull();
        assertThat(decision.executionAllowed()).isFalse();
        assertThat(decision.command()).isNull();
        assertThat(decision.decisionReason()).isEqualTo("ACTION_FAILED_POLICY_VALIDATION");
    }

    @Test
    void attemptLimitFailsClosed() {
        HealingAgentProperties properties = new HealingAgentProperties();
        properties.setMode(HealingMode.SAFE_AUTO);
        properties.setCommandSigningSecret("test-secret");
        properties.setMaxAutomaticRecoveryAttempts(1);
        HealingDecisionService service = new HealingDecisionService(
                evidence -> Mono.just(plan(RecoveryActionType.TRIGGER_WORKER_RECOVERY)), properties,
                new HealingEvidenceStore(10));

        var decision = service.decide(evidence(IncidentType.WORKER_STARVATION, 1)).block();

        assertThat(decision).isNotNull();
        assertThat(decision.executionAllowed()).isFalse();
        assertThat(decision.decisionReason()).isEqualTo("RECOVERY_ATTEMPT_LIMIT_REACHED");
    }

    private static RecoveryPlan plan(RecoveryActionType action) {
        RecoveryPlan plan = new RecoveryPlan();
        plan.setConfidence(100);
        var proposed = new com.YJ1ng.threadpool.healing.contract.ProposedAction();
        proposed.setAction(action);
        proposed.setPoolName("worker");
        if (action == RecoveryActionType.TEMPORARY_RESIZE) {
            proposed.getParameters().put("coreSize", "2");
            proposed.getParameters().put("maxSize", "3");
            proposed.getParameters().put("ttlMillis", "60000");
        }
        plan.setActions(List.of(proposed));
        return plan;
    }

    private static EvidenceBundle evidence(IncidentType type, int attempts) {
        return evidence(type, attempts, "RESIZABLE", true);
    }

    private static EvidenceBundle evidence(IncidentType type, int attempts,
                                           String queueType, boolean queueResizable) {
        Instant now = Instant.parse("2026-08-13T12:00:00Z");
        Incident incident = new Incident("incident-1", "worker|" + type.name(), "test-app",
                "test-instance", "worker", type, IncidentSeverity.CRITICAL, IncidentStatus.OPEN,
                now, now, 1, attempts, "evidence-1", 1L);
        PoolSample sample = new PoolSample("test-app", "test-instance", "worker", 1L, now,
                1, 2, 0, 0, 1, 2, 3, 3, 0L, 0L, 0L, 0L, 0L,
                "HEALTHY", 7L, AdmissionMode.NORMAL, queueType, queueResizable);
        return new EvidenceBundle(incident, List.of(sample), List.of(), null,
                DeadlockReport.none(), List.of(), List.of(), List.of(), List.of("worker starvation"));
    }
}
