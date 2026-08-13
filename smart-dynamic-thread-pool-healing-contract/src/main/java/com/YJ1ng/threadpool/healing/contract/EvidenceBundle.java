package com.YJ1ng.threadpool.healing.contract;

import java.util.List;

/** 脱敏后提供给确定性策略和 AgentScope 的证据集合。 */
public record EvidenceBundle(
        Incident incident,
        List<PoolSample> recentSamples,
        List<RunningTaskSnapshot> runningTasks,
        JvmHealthSnapshot jvm,
        DeadlockReport deadlock,
        List<ThreadStackSummary> threadStacks,
        List<DownstreamHealth> downstreamHealth,
        List<RecoveryAttemptRecord> previousAttempts,
        List<String> deterministicFindings) {
    public EvidenceBundle {
        recentSamples = recentSamples == null ? List.of() : List.copyOf(recentSamples);
        runningTasks = runningTasks == null ? List.of() : List.copyOf(runningTasks);
        threadStacks = threadStacks == null ? List.of() : List.copyOf(threadStacks);
        downstreamHealth = downstreamHealth == null ? List.of() : List.copyOf(downstreamHealth);
        previousAttempts = previousAttempts == null ? List.of() : List.copyOf(previousAttempts);
        deterministicFindings = deterministicFindings == null ? List.of() : List.copyOf(deterministicFindings);
    }
}
