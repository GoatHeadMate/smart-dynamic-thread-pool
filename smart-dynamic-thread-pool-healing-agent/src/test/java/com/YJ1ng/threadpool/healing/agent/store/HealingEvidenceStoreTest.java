package com.YJ1ng.threadpool.healing.agent.store;

import com.YJ1ng.threadpool.healing.contract.DeadlockReport;
import com.YJ1ng.threadpool.healing.contract.EvidenceBundle;
import com.YJ1ng.threadpool.healing.contract.Incident;
import com.YJ1ng.threadpool.healing.contract.IncidentSeverity;
import com.YJ1ng.threadpool.healing.contract.IncidentStatus;
import com.YJ1ng.threadpool.healing.contract.IncidentType;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class HealingEvidenceStoreTest {

    @Test
    void evidenceCacheIsBoundedAndExpires() throws InterruptedException {
        HealingEvidenceStore store = new HealingEvidenceStore(10, Duration.ofMillis(1));
        for (int i = 0; i < 12; i++) {
            store.put(evidence("incident-" + i));
        }

        assertThat(store.evidenceSize()).isEqualTo(10);
        assertThat(store.get("incident-0")).isNull();

        Thread.sleep(10L);
        assertThat(store.evidenceSize()).isZero();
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
