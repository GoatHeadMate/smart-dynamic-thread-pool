package com.YJ1ng.threadpool.healing.agent.tool;

import com.YJ1ng.threadpool.healing.agent.runtime.context.HealingCallContext;
import com.YJ1ng.threadpool.healing.agent.store.HealingEvidenceStore;
import com.YJ1ng.threadpool.healing.contract.DeadlockReport;
import com.YJ1ng.threadpool.healing.contract.EvidenceBundle;
import com.YJ1ng.threadpool.healing.contract.Incident;
import com.YJ1ng.threadpool.healing.contract.IncidentSeverity;
import com.YJ1ng.threadpool.healing.contract.IncidentStatus;
import com.YJ1ng.threadpool.healing.contract.IncidentType;
import io.agentscope.core.agent.RuntimeContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class HealingReadToolsTest {

    @Test
    void toolsResolveOnlyTheIncidentBoundToRuntimeContext() {
        HealingEvidenceStore store = new HealingEvidenceStore(10);
        EvidenceBundle first = evidence("incident-1");
        EvidenceBundle second = evidence("incident-2");
        store.put(first);
        store.put(second);

        HealingReadTools tools = new HealingReadTools(store);
        RuntimeContext context = RuntimeContext.builder()
                .userId("thread-pool-healing")
                .sessionId("session-1")
                .put(HealingCallContext.class,
                        new HealingCallContext("incident-1", true, 4, 8))
                .build();

        assertThat(tools.getCurrentIncidentEvidence(context)).isEqualTo(first);
        assertThat(tools.getCurrentIncidentEvidence(context)).isNotEqualTo(second);
        assertThat(tools.getCurrentRecoveryHistory(context)).isEmpty();
    }

    private static EvidenceBundle evidence(String incidentId) {
        Instant now = Instant.now();
        Incident incident = new Incident(incidentId, incidentId + "-fingerprint",
                "test-app", "test-instance", "worker", IncidentType.QUEUE_GROWING,
                IncidentSeverity.WARNING, IncidentStatus.OPEN, now, now, 1, 0,
                incidentId + "-evidence", 1L);
        return new EvidenceBundle(incident, List.of(), List.of(), null,
                DeadlockReport.none(), List.of(), List.of(), List.of(), List.of());
    }
}
