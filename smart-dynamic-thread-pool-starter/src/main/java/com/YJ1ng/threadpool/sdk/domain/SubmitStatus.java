package com.YJ1ng.threadpool.sdk.domain;

/**
 * 任务提交状态。
 *
 * <ul>
 *     <li>{@link #ACCEPTED}：任务已进入线程池，{@link Submission#getFuture()} 返回非空 Future；</li>
 *     <li>{@link #DUPLICATE}：同 Key 任务已存在（单 JVM 防重）；</li>
 *     <li>{@link #BUSY}：业务线程池/队列已满，或结果发布容量已耗尽；</li>
 *     <li>{@link #SHUTDOWN}：应用正在关闭。</li>
 * </ul>
 */
public enum SubmitStatus {
    ACCEPTED,
    DUPLICATE,
    BUSY,
    SHUTDOWN
}
