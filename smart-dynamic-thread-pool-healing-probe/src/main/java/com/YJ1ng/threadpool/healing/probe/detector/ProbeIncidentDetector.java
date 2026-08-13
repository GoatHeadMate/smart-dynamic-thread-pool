package com.YJ1ng.threadpool.healing.probe.detector;

import com.YJ1ng.threadpool.healing.contract.DeadlockReport;
import com.YJ1ng.threadpool.healing.contract.Incident;
import com.YJ1ng.threadpool.healing.contract.IncidentSeverity;
import com.YJ1ng.threadpool.healing.contract.IncidentStatus;
import com.YJ1ng.threadpool.healing.contract.IncidentType;
import com.YJ1ng.threadpool.healing.contract.JvmHealthSnapshot;
import com.YJ1ng.threadpool.healing.contract.PoolSample;
import com.YJ1ng.threadpool.healing.probe.config.HealingProbeProperties;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 基于固定阈值和窗口的确定性检测；模型只负责后续解释，不负责发现基础事实。 */
public final class ProbeIncidentDetector {

    private static final int HISTORY_LIMIT = 8;

    private final HealingProbeProperties properties;
    private final Map<String, Deque<PoolSample>> history = new HashMap<>();
    private final Map<String, ActiveIncident> active = new HashMap<>();

    public ProbeIncidentDetector(HealingProbeProperties properties) {
        this.properties = properties;
    }

    public synchronized List<Incident> detect(List<PoolSample> samples,
                                               JvmHealthSnapshot jvm,
                                               DeadlockReport deadlock,
                                               Instant now) {
        List<Incident> result = new ArrayList<>();
        for (PoolSample sample : samples) {
            Deque<PoolSample> window = history.computeIfAbsent(sample.poolName(), ignored -> new ArrayDeque<>());
            window.addLast(sample);
            while (window.size() > HISTORY_LIMIT) {
                window.removeFirst();
            }
            List<IncidentType> types = detectPoolTypes(window);
            for (IncidentType type : types) {
                result.add(incident(sample, type, now));
            }
            active.keySet().removeIf(key -> key.startsWith(sample.poolName() + "|")
                    && !types.contains(parseType(key)));
        }

        if (jvm != null) {
            addJvmIncident(result, jvm, now, IncidentType.JVM_CPU_PRESSURE,
                    cpuPressure(jvm), "JVM CPU load is above 95%");
            addJvmIncident(result, jvm, now, IncidentType.JVM_MEMORY_PRESSURE,
                    memoryPressure(jvm), "JVM heap usage is above 90%");
            addJvmIncident(result, jvm, now, IncidentType.JVM_THREAD_PRESSURE,
                    threadPressure(jvm), "JVM live thread count is unusually high");
        }
        if (deadlock != null && deadlock.detected()) {
            String fingerprint = globalFingerprint(IncidentType.DEADLOCK_DETECTED);
            result.add(incident(fingerprint, null, IncidentType.DEADLOCK_DETECTED,
                    IncidentSeverity.CRITICAL, now, deadlock.summary()));
        } else {
            active.remove(globalFingerprint(IncidentType.DEADLOCK_DETECTED));
        }
        return List.copyOf(result);
    }

    private List<IncidentType> detectPoolTypes(Deque<PoolSample> window) {
        PoolSample latest = window.peekLast();
        List<IncidentType> types = new ArrayList<>();
        if (latest.queueSize() > 0 && latest.poolSize() == 0) {
            types.add(IncidentType.WORKER_STARVATION);
        }
        if (isQueueGrowing(window) && queueUtilization(latest) >= 0.70d) {
            types.add(IncidentType.QUEUE_GROWING);
        }
        if (isSaturated(latest)) {
            types.add(IncidentType.POOL_SATURATION);
        }
        if (window.size() >= 3 && latest.queueSize() > 0
                && latest.completedTotal() == sampleAt(window, 3).completedTotal()) {
            types.add(IncidentType.PROGRESS_STALLED);
        }
            if (rejectionRate(window) >= 0.05d && submissionDelta(window) >= 20L) {
                types.add(IncidentType.REJECTION_SURGE);
            }
            if (completionPermitUtilization(latest) >= 0.90d) {
                types.add(IncidentType.COMPLETION_BACKPRESSURE);
            }
        return types;
    }

    private Incident incident(PoolSample sample, IncidentType type, Instant now) {
        String fingerprint = sample.poolName() + "|" + type.name();
        IncidentSeverity severity = switch (type) {
            case WORKER_STARVATION, DEADLOCK_DETECTED -> IncidentSeverity.CRITICAL;
            case PROGRESS_STALLED, REJECTION_SURGE, QUEUE_GROWING, POOL_SATURATION -> IncidentSeverity.WARNING;
            default -> IncidentSeverity.INFO;
        };
        return incident(fingerprint, sample, type, severity, now,
                "deterministic threshold matched: " + type.name());
    }

    private Incident incident(String fingerprint,
                              PoolSample sample,
                              IncidentType type,
                              IncidentSeverity severity,
                              Instant now,
                              String evidence) {
        ActiveIncident state = active.computeIfAbsent(fingerprint,
                ignored -> new ActiveIncident(now, UUID.randomUUID().toString()));
        state.consecutiveWindows++;
        state.version++;
        return new Incident(
                state.incidentId,
                fingerprint,
                properties.getApplication(),
                properties.getInstanceId(),
                sample == null ? null : sample.poolName(),
                type,
                severity,
                IncidentStatus.OPEN,
                state.firstSeen,
                now,
                state.consecutiveWindows,
                0,
                state.evidenceId,
                state.version);
    }

    private void addJvmIncident(List<Incident> result,
                                JvmHealthSnapshot jvm,
                                Instant now,
                                IncidentType type,
                                boolean matched,
                                String evidence) {
        String fingerprint = globalFingerprint(type);
        if (matched) {
            result.add(incident(fingerprint, null, type, IncidentSeverity.WARNING, now, evidence));
        } else {
            active.remove(fingerprint);
        }
    }

    private boolean isQueueGrowing(Deque<PoolSample> window) {
        if (window.size() < 3) {
            return false;
        }
        PoolSample[] samples = window.toArray(new PoolSample[0]);
        int n = samples.length;
        return samples[n - 3].queueSize() < samples[n - 2].queueSize()
                && samples[n - 2].queueSize() < samples[n - 1].queueSize();
    }

    private static boolean isSaturated(PoolSample sample) {
        if (sample.maxSize() <= 0 || sample.activeCount() < sample.maxSize()) {
            return false;
        }
        return sample.queueCapacity() == 0 || queueUtilization(sample) >= 0.80d;
    }

    private static double queueUtilization(PoolSample sample) {
        if (sample.queueCapacity() <= 0) {
            return 0.0d;
        }
        return Math.min(1.0d, Math.max(0.0d,
                (double) sample.queueSize() / (double) sample.queueCapacity()));
    }

    private static double completionPermitUtilization(PoolSample sample) {
        if (sample.completionCapacity() <= 0) {
            return 0.0d;
        }
        return 1.0d - Math.min(1.0d, Math.max(0.0d,
                (double) sample.completionAvailablePermits()
                        / (double) sample.completionCapacity()));
    }

    private static long submissionDelta(Deque<PoolSample> window) {
        if (window.size() < 2) {
            return 0L;
        }
        PoolSample latest = window.peekLast();
        PoolSample previous = sampleAt(window, 2);
        return Math.max(0L, (latest.acceptedTotal() + latest.rejectedTotal())
                - (previous.acceptedTotal() + previous.rejectedTotal()));
    }

    private static double rejectionRate(Deque<PoolSample> window) {
        if (window.size() < 2) {
            return 0.0d;
        }
        PoolSample latest = window.peekLast();
        PoolSample previous = sampleAt(window, 2);
        long attempts = submissionDelta(window);
        long rejected = Math.max(0L, latest.rejectedTotal() - previous.rejectedTotal());
        return attempts == 0L ? 0.0d : (double) rejected / (double) attempts;
    }

    private static PoolSample sampleAt(Deque<PoolSample> window, int fromEnd) {
        PoolSample[] samples = window.toArray(new PoolSample[0]);
        return samples[samples.length - fromEnd];
    }

    private boolean cpuPressure(JvmHealthSnapshot jvm) {
        return jvm.processCpuLoad() >= 0.95d || jvm.systemCpuLoad() >= 0.95d;
    }

    private boolean memoryPressure(JvmHealthSnapshot jvm) {
        return jvm.heapMaxBytes() > 0L
                && (double) jvm.heapUsedBytes() / (double) jvm.heapMaxBytes() >= 0.90d;
    }

    private boolean threadPressure(JvmHealthSnapshot jvm) {
        return jvm.availableProcessors() > 0
                && jvm.liveThreadCount() > jvm.availableProcessors() * 200;
    }

    private static String globalFingerprint(IncidentType type) {
        return "GLOBAL|" + type.name();
    }

    private static IncidentType parseType(String fingerprint) {
        int separator = fingerprint.lastIndexOf('|');
        return IncidentType.valueOf(fingerprint.substring(separator + 1));
    }

    private static final class ActiveIncident {
        private final Instant firstSeen;
        private final String incidentId;
        private final String evidenceId = UUID.randomUUID().toString();
        private int consecutiveWindows;
        private long version;

        private ActiveIncident(Instant firstSeen, String incidentId) {
            this.firstSeen = firstSeen;
            this.incidentId = incidentId;
        }
    }
}
