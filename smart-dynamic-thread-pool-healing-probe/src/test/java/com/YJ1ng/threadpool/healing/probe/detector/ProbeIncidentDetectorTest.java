package com.YJ1ng.threadpool.healing.probe.detector;

import com.YJ1ng.threadpool.healing.contract.DeadlockReport;
import com.YJ1ng.threadpool.healing.contract.IncidentType;
import com.YJ1ng.threadpool.healing.contract.PoolSample;
import com.YJ1ng.threadpool.healing.probe.config.HealingProbeProperties;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ProbeIncidentDetectorTest {

    private static final Instant BASE = Instant.parse("2026-08-13T12:00:00Z");

    @Test
    void detectsWorkerStarvationAndCompletionBackpressure() {
        HealingProbeProperties properties = properties();
        ProbeIncidentDetector detector = new ProbeIncidentDetector(properties);
        PoolSample sample = sample("worker", 1, 0, 1, 10, 100, 10,
                0, 0, 0, 0, 0, 0);

        var incidents = detector.detect(List.of(sample), null, DeadlockReport.none(), BASE);

        assertThat(incidents).extracting(i -> i.type())
                .contains(IncidentType.WORKER_STARVATION, IncidentType.COMPLETION_BACKPRESSURE);
    }

    @Test
    void detectsQueueGrowthOnlyAfterThreeIncreasingSamples() {
        ProbeIncidentDetector detector = new ProbeIncidentDetector(properties());
        detector.detect(List.of(sample("worker", 1, 2, 2, 7, 10, 100, 100,
                0, 0, 0, 0, 0)), null, DeadlockReport.none(), BASE);
        detector.detect(List.of(sample("worker", 2, 2, 2, 8, 10, 100, 100,
                0, 0, 0, 0, 0)), null, DeadlockReport.none(), BASE.plusSeconds(5));
        var incidents = detector.detect(List.of(sample("worker", 3, 2, 2, 9, 10, 100, 100,
                0, 0, 0, 0, 0)), null, DeadlockReport.none(), BASE.plusSeconds(10));

        assertThat(incidents).extracting(i -> i.type()).contains(IncidentType.QUEUE_GROWING);
    }

    @Test
    void detectsRejectionSurgeFromWindowDelta() {
        ProbeIncidentDetector detector = new ProbeIncidentDetector(properties());
        detector.detect(List.of(sample("worker", 1, 2, 1, 0, 10, 100, 100,
                10, 0, 0, 0, 0)), null, DeadlockReport.none(), BASE);
        var incidents = detector.detect(List.of(sample("worker", 2, 2, 1, 0, 10, 100, 100,
                28, 2, 0, 0, 0)), null, DeadlockReport.none(), BASE.plusSeconds(5));

        assertThat(incidents).extracting(i -> i.type()).contains(IncidentType.REJECTION_SURGE);
    }

    private static HealingProbeProperties properties() {
        HealingProbeProperties properties = new HealingProbeProperties();
        properties.setApplication("test-app");
        properties.setInstanceId("test-instance");
        return properties;
    }

    private static PoolSample sample(String pool,
                                     long sequence,
                                     int poolSize,
                                     int active,
                                     int queueSize,
                                     int queueCapacity,
                                     int completionCapacity,
                                     int completionAvailable,
                                     long accepted,
                                     long rejected,
                                     long failed,
                                     long timedOut,
                                     long completed) {
        return new PoolSample("test-app", "test-instance", pool, sequence,
                BASE.plusSeconds(sequence * 5), 1, 2, poolSize, active, queueSize,
                queueCapacity, completionCapacity, completionAvailable, accepted,
                rejected, failed, timedOut, completed, "HEALTHY", 1,
                com.YJ1ng.threadpool.healing.contract.AdmissionMode.NORMAL);
    }
}
