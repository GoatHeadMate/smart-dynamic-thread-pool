package com.YJ1ng.threadpool.healing.probe;

import com.YJ1ng.threadpool.healing.contract.DeadlockReport;
import com.YJ1ng.threadpool.healing.contract.EvidenceBundle;
import com.YJ1ng.threadpool.healing.contract.Incident;
import com.YJ1ng.threadpool.healing.contract.JvmHealthSnapshot;
import com.YJ1ng.threadpool.healing.contract.ProbeSnapshot;
import com.YJ1ng.threadpool.healing.contract.PoolSample;
import com.YJ1ng.threadpool.healing.contract.RecoveryCommand;
import com.YJ1ng.threadpool.healing.contract.RecoveryDecision;
import com.YJ1ng.threadpool.healing.contract.RecoveryCommandResult;
import com.YJ1ng.threadpool.healing.contract.ThreadStackSummary;
import com.YJ1ng.threadpool.healing.probe.collector.JvmHealthCollector;
import com.YJ1ng.threadpool.healing.probe.collector.PoolSampleCollector;
import com.YJ1ng.threadpool.healing.probe.config.HealingProbeProperties;
import com.YJ1ng.threadpool.healing.probe.detector.ProbeIncidentDetector;
import com.YJ1ng.threadpool.healing.probe.adapter.RecoveryCommandAdapter;
import com.YJ1ng.threadpool.healing.probe.store.HealingProbeSnapshotStore;
import com.YJ1ng.threadpool.sdk.domain.DeadlockSnapshot;
import com.YJ1ng.threadpool.sdk.domain.RunningTaskSnapshot;
import com.YJ1ng.threadpool.sdk.domain.ThreadStackSnapshot;
import com.YJ1ng.threadpool.sdk.service.DynamicThreadPoolDiagnostics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Consumer;

/** 业务进程内采集器；使用独立探针线程，避免把监控任务再提交回被观测的业务池。 */
public final class HealingProbeService implements SmartLifecycle {

    private static final Logger LOGGER = LoggerFactory.getLogger(HealingProbeService.class);

    private final DynamicThreadPoolDiagnostics diagnostics;
    private final HealingProbeProperties properties;
    private final PoolSampleCollector poolCollector;
    private final JvmHealthCollector jvmCollector;
    private final ProbeIncidentDetector detector;
    private final HealingProbeSnapshotStore store;
    private final HealingProbeProperties.ControlPlaneProperties controlPlane;
    private final ScheduledExecutorService scheduler;
    private final AtomicLong sequence = new AtomicLong();
    private volatile ScheduledFuture<?> future;
    private volatile boolean running;
    private volatile RecoveryDecisionDispatcher decisionDispatcher;
    private final ConcurrentMap<String, Long> lastDispatchNanos = new ConcurrentHashMap<>();

    public HealingProbeService(DynamicThreadPoolDiagnostics diagnostics,
                               HealingProbeProperties properties,
                               PoolSampleCollector poolCollector,
                               JvmHealthCollector jvmCollector,
                               ProbeIncidentDetector detector,
                               HealingProbeSnapshotStore store) {
        this.diagnostics = diagnostics;
        this.properties = properties;
        this.poolCollector = poolCollector;
        this.jvmCollector = jvmCollector;
        this.detector = detector;
        this.store = store;
        this.controlPlane = properties.getControlPlane();
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "smart-healing-probe-1");
            thread.setDaemon(true);
            return thread;
        };
        this.scheduler = Executors.newSingleThreadScheduledExecutor(factory);
    }

    @Override
    public void start() {
        if (running) {
            return;
        }
        Duration interval = properties.getSampleInterval();
        long intervalMillis = interval == null ? 5_000L : Math.max(100L, interval.toMillis());
        running = true;
        future = scheduler.scheduleWithFixedDelay(this::sampleSafely, 0L, intervalMillis,
                TimeUnit.MILLISECONDS);
    }

    @Override
    public void stop() {
        running = false;
        ScheduledFuture<?> current = future;
        if (current != null) {
            current.cancel(false);
        }
        scheduler.shutdownNow();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public boolean isAutoStartup() {
        return true;
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 200;
    }

    public ProbeSnapshot sampleNow() {
        Instant sampledAt = Instant.now();
        List<PoolSample> pools = poolCollector.collect(sampledAt);
        com.YJ1ng.threadpool.healing.contract.JvmHealthSnapshot jvm = jvmCollector.collect(sampledAt);
        DeadlockSnapshot localDeadlock = diagnostics.detectDeadlock();
        DeadlockReport deadlock = new DeadlockReport(localDeadlock.detected(),
                localDeadlock.threadIds(), localDeadlock.summary());
        List<Incident> incidents = detector.detect(pools, jvm, deadlock, sampledAt);
        ProbeSnapshot snapshot = new ProbeSnapshot(
                properties.getApplication(), properties.getInstanceId(), sequence.incrementAndGet(),
                sampledAt, pools, jvm, deadlock, incidents);
        store.publish(snapshot);
        if (!incidents.isEmpty()) {
            LOGGER.warn("thread pool healing incidents detected: application={}, instance={}, count={}, types={}",
                    properties.getApplication(), properties.getInstanceId(), incidents.size(),
                    incidents.stream().map(Incident::type).distinct().toList());
        }
        return snapshot;
    }

    /** 注入控制面分发器；不注入时探针只采样，避免业务进程隐式发起外部网络请求。 */
    public void setDecisionDispatcher(RecoveryDecisionDispatcher decisionDispatcher) {
        this.decisionDispatcher = decisionDispatcher;
    }

    /** 在独立探针线程上触发一次控制面编排，默认通过配置关闭。 */
    public void dispatchIncidents(ProbeSnapshot snapshot) {
        if (snapshot == null || !controlPlane.isEnabled() || decisionDispatcher == null) {
            return;
        }
        long cooldownNanos = cooldownNanos();
        for (Incident incident : snapshot.incidents()) {
            long now = System.nanoTime();
            Long previous = lastDispatchNanos.putIfAbsent(incident.fingerprint(), now);
            if (previous != null && now - previous < cooldownNanos) {
                continue;
            }
            lastDispatchNanos.put(incident.fingerprint(), now);
            EvidenceBundle evidence = evidenceFor(snapshot, incident);
            decisionDispatcher.dispatch(evidence, decision -> {
                if (decision != null && decision.command() != null
                        && controlPlane.isAutoExecuteCommands()) {
                    store.recordRecoveryAttempt(incident.fingerprint());
                    decisionDispatcher.execute(decision.command());
                }
            });
        }
    }

    public List<RunningTaskSnapshot> runningTasks(String poolName, int limit) {
        return diagnostics.getRunningTaskSnapshots(poolName,
                Math.min(properties.getMaxTasksPerPool(), limit));
    }

    public List<ThreadStackSnapshot> threadStacks(String poolName, int depth) {
        return diagnostics.getThreadStackSnapshots(poolName,
                Math.min(properties.getMaxStackDepth(), depth));
    }

    public HealingProbeSnapshotStore store() {
        return store;
    }

    private void sampleSafely() {
        try {
            ProbeSnapshot snapshot = sampleNow();
            dispatchIncidents(snapshot);
        } catch (Throwable failure) {
            // 探针故障不能影响业务线程池；ThreadDeath/VM error 仍按 JVM 语义传播。
            if (failure instanceof ThreadDeath) {
                throw (ThreadDeath) failure;
            }
            if (failure instanceof VirtualMachineError) {
                throw (VirtualMachineError) failure;
            }
            LOGGER.error("thread pool healing probe sample failed", failure);
        }
    }

    private EvidenceBundle evidenceFor(ProbeSnapshot snapshot, Incident incident) {
        Incident evidenceIncident = withRecoveryAttempts(incident,
                store.recoveryAttempts(incident.fingerprint()));
        List<PoolSample> samples = snapshot.pools().stream()
                .filter(sample -> evidenceIncident.poolName() == null
                        || evidenceIncident.poolName().equals(sample.poolName()))
                .toList();
        List<RunningTaskSnapshot> tasks = evidenceIncident.poolName() == null ? List.of()
                : diagnostics.getRunningTaskSnapshots(evidenceIncident.poolName(), properties.getMaxTasksPerPool());
        List<ThreadStackSummary> stacks = evidenceIncident.poolName() == null ? List.of()
                : diagnostics.getThreadStackSnapshots(evidenceIncident.poolName(), properties.getMaxStackDepth())
                .stream()
                .map(stack -> new ThreadStackSummary(stack.threadId(), stack.threadName(),
                        stack.threadState(), stack.cpuTimeNanos(), stack.blockedCount(),
                        stack.waitedCount(), stack.stackSignature(), stack.frames()))
                .toList();
        return new EvidenceBundle(evidenceIncident, samples, toContractTasks(tasks), snapshot.jvm(),
                snapshot.deadlock(), stacks, List.of(), List.of(), deterministicFindings(evidenceIncident, samples));
    }

    private static Incident withRecoveryAttempts(Incident incident, int attempts) {
        return new Incident(incident.incidentId(), incident.fingerprint(), incident.application(),
                incident.instanceId(), incident.poolName(), incident.type(), incident.severity(),
                incident.status(), incident.firstSeen(), incident.lastSeen(), incident.consecutiveWindows(),
                attempts, incident.evidenceId(), incident.version());
    }

    private static List<com.YJ1ng.threadpool.healing.contract.RunningTaskSnapshot> toContractTasks(
            List<RunningTaskSnapshot> tasks) {
        return tasks.stream().map(task -> new com.YJ1ng.threadpool.healing.contract.RunningTaskSnapshot(
                task.poolName(), task.taskKeyHash(), task.taskName(), task.taskType(), task.downstream(),
                task.priority() == null ? null
                        : com.YJ1ng.threadpool.healing.contract.TaskPriority.valueOf(task.priority().name()),
                task.state(), task.outcome(), task.queuedMillis(), task.runningMillis(),
                task.workerThreadId(), task.workerThreadName(), task.stackSignature(),
                task.recoveryHints() == null ? null : new com.YJ1ng.threadpool.healing.contract.TaskRecoveryHints(
                        task.recoveryHints().taskType(), task.recoveryHints().downstream(),
                        task.recoveryHints().priority() == null ? null
                                : com.YJ1ng.threadpool.healing.contract.TaskPriority.valueOf(
                                task.recoveryHints().priority().name()),
                        task.recoveryHints().idempotent(), task.recoveryHints().safeToCancelWhileQueued(),
                        task.recoveryHints().safeToInterruptWhenRunning())))
                .toList();
    }

    private static List<String> deterministicFindings(Incident incident, List<PoolSample> samples) {
        return List.of("detector matched " + incident.type(),
                "sample count=" + samples.size());
    }

    private long cooldownNanos() {
        Duration duration = controlPlane.getDispatchCooldown();
        return (duration == null ? Duration.ofSeconds(60) : duration)
                .toNanos();
    }

    public interface RecoveryDecisionDispatcher {
        void dispatch(EvidenceBundle evidence, Consumer<RecoveryDecision> callback);

        void execute(RecoveryCommand command);
    }
}
