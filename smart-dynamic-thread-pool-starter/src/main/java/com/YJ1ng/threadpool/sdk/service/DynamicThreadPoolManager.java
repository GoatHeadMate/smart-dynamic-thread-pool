package com.YJ1ng.threadpool.sdk.service;

import com.YJ1ng.threadpool.sdk.domain.CompletionSnapshot;
import com.YJ1ng.threadpool.sdk.domain.PoolSnapshot;
import com.YJ1ng.threadpool.sdk.domain.Submission;
import com.YJ1ng.threadpool.sdk.domain.TaskOptions;
import com.YJ1ng.threadpool.sdk.spi.ThreadContextCleaner;
import org.springframework.context.SmartLifecycle;

import java.util.List;
import java.util.concurrent.Callable;

/**
 * 通用动态线程池管理器。
 *
 * <p>统一管理多个「有界、命名、相互隔离」的业务线程池，将耗时任务从请求线程转移到业务线程池执行。
 * 核心能力：任务防重、超时监控、主动取消、结果发布隔离、运行指标、动态调整 core/max/queue 与优雅停机。</p>
 */
public interface DynamicThreadPoolManager extends SmartLifecycle {

    /** 注入项目自定义线程上下文清理器（由 Spring 发现）。 */
    void configureThreadContextCleaners(List<ThreadContextCleaner> cleaners);

    /** 手工注册线程上下文清理器。 */
    boolean registerThreadContextCleaner(ThreadContextCleaner cleaner);

    /** 注销线程上下文清理器。 */
    boolean unregisterThreadContextCleaner(ThreadContextCleaner cleaner);

    /** 提交无返回值任务的便捷方法。 */
    Submission<Void> submit(String poolName, String taskKey, Runnable task);

    /** 提交有返回值任务的完整方法。 */
    <T> Submission<T> submit(String poolName, TaskOptions options, Callable<T> task);

    /** 根据业务 Key 主动取消任务。 */
    boolean cancel(String poolName, String taskKey, boolean mayInterruptIfRunning);

    /** 查询指定业务 Key 是否仍被本管理器跟踪。 */
    boolean isRunning(String poolName, String taskKey);

    /** 获取全部线程池名称（排序）。 */
    List<String> getPoolNames();

    /** 获取指定线程池的只读运行快照。 */
    PoolSnapshot getSnapshot(String poolName);

    /** 获取全部线程池的运行快照。 */
    List<PoolSnapshot> getAllSnapshots();

    /** 获取共享结果发布执行器的只读快照。 */
    CompletionSnapshot getCompletionSnapshot();

    /**
     * 运行时调整线程池配置。
     *
     * @param queueCapacity 大于 0 时调整队列容量；小于等于 0 时保持不变
     * @param timeoutMillis 非空时更新该池默认超时
     */
    void updatePoolConfig(String poolName, int coreSize, int maxSize, int queueCapacity, Long timeoutMillis);
}
