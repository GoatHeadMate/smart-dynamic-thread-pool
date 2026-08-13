package com.YJ1ng.threadpool.sdk.service;

import com.YJ1ng.threadpool.sdk.domain.DeadlockSnapshot;
import com.YJ1ng.threadpool.sdk.domain.PoolHealingSnapshot;
import com.YJ1ng.threadpool.sdk.domain.RunningTaskSnapshot;
import com.YJ1ng.threadpool.sdk.domain.ThreadStackSnapshot;

import java.util.List;

/** 面向探针和管理端的只读诊断接口。 */
public interface DynamicThreadPoolDiagnostics {

    List<PoolHealingSnapshot> getHealingPoolSnapshots();

    PoolHealingSnapshot getHealingPoolSnapshot(String poolName);

    List<RunningTaskSnapshot> getRunningTaskSnapshots(String poolName, int limit);

    List<ThreadStackSnapshot> getThreadStackSnapshots(String poolName, int maxDepth);

    DeadlockSnapshot detectDeadlock();
}
