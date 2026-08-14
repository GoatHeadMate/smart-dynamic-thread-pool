package com.YJ1ng.threadpool.healing.agent;

import com.YJ1ng.threadpool.healing.agent.config.HealingAgentProperties;
import com.YJ1ng.threadpool.healing.agent.store.HealingEvidenceStore;
import com.YJ1ng.threadpool.healing.contract.DeadlockReport;
import com.YJ1ng.threadpool.healing.contract.EvidenceBundle;
import com.YJ1ng.threadpool.healing.contract.Incident;
import com.YJ1ng.threadpool.healing.contract.IncidentSeverity;
import com.YJ1ng.threadpool.healing.contract.IncidentStatus;
import com.YJ1ng.threadpool.healing.contract.IncidentType;
import io.agentscope.core.model.Model;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentScopeHealingPlanAgentTest {

    @Test
    void disabledModelReturnsSafeEscalationPlanWithoutApiKey() {
        HealingAgentProperties properties = new HealingAgentProperties();
        properties.setEnabled(false);
        AgentScopeHealingPlanAgent agent = new AgentScopeHealingPlanAgent(properties,
                new HealingEvidenceStore(10));
        try {
            var plan = agent.diagnose(evidence()).block();

            assertThat(plan).isNotNull();
            assertThat(plan.getDiagnosisCode()).isEqualTo("AGENT_DISABLED");
            assertThat(plan.getConfidence()).isZero();
            assertThat(plan.getActions()).singleElement()
                    .extracting(action -> action.getAction().name())
                    .isEqualTo("ESCALATE_TO_HUMAN");
            assertThat(agent.stateSessionCount()).isZero();
        } finally {
            agent.close();
        }
    }

    @Test
    void harnessBuildsWithOnlyTheApprovedReadTools() {
        HealingAgentProperties properties = new HealingAgentProperties();
        properties.setEnabled(true);
        Model model = mock(Model.class);
        AgentScopeHealingPlanAgent agent = new AgentScopeHealingPlanAgent(
                properties, new HealingEvidenceStore(10), model);
        try {
            assertThat(agent.configuredToolNames())
                    .containsExactlyInAnyOrder(
                            "get_current_incident_evidence",
                            "get_current_recovery_history");
            assertThat(agent.stateSessionCount()).isZero();
        } finally {
            agent.close();
        }
    }

    private static EvidenceBundle evidence() {
        Instant now = Instant.parse("2026-08-13T12:00:00Z");
        Incident incident = new Incident("incident-1", "worker|QUEUE_GROWING",
                "test-app", "test-instance", "worker", IncidentType.QUEUE_GROWING,
                IncidentSeverity.WARNING, IncidentStatus.OPEN, now, now, 1, 0,
                "evidence-1", 1L);
        return new EvidenceBundle(incident, List.of(), List.of(), null,
                DeadlockReport.none(), List.of(), List.of(), List.of(),
                List.of("queue grew for three samples"));
    }
}
