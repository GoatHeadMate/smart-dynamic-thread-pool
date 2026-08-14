package com.YJ1ng.threadpool.sdk.domain;

import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

/**
 * 不可变的任务提交结果。
 *
 * <p>只有 {@link SubmitStatus#ACCEPTED} 状态才包含非空 {@link CompletableFuture}，拒绝状态不创建虚假
 * Future。Future 可能因任务异常、超时、主动取消或应用关闭而异常完成；优先使用 {@link #cancel(boolean)}
 * 取消，避免调用线程执行已注册的非异步取消回调。</p>
 *
 * <p>根 Future 由管理器持有结果写权限，调用方不能使用 {@code complete} 或 {@code obtrude} 伪造任务结果。</p>
 */
public final class Submission<T> {

    private final SubmitStatus status;
    private final String poolName;
    private final String taskKey;
    private final String message;
    private final CompletableFuture<T> future;
    private final Predicate<Boolean> cancelAction;

    private Submission(SubmitStatus status,
                       String poolName,
                       String taskKey,
                       String message,
                       CompletableFuture<T> future,
                       Predicate<Boolean> cancelAction) {
        this.status = status;
        this.poolName = poolName;
        this.taskKey = taskKey;
        this.message = message;
        this.future = future;
        this.cancelAction = cancelAction;
    }

    /** 框架内部使用：构造一个已接纳的提交结果。 */
    public static <T> Submission<T> accepted(String poolName,
                                             String taskKey,
                                             CompletableFuture<T> future,
                                             Predicate<Boolean> cancelAction) {
        return new Submission<T>(SubmitStatus.ACCEPTED, poolName, taskKey,
                "task accepted", future, cancelAction);
    }

    /** 框架内部使用：构造一个被拒绝的提交结果。 */
    public static <T> Submission<T> rejected(SubmitStatus status,
                                             String poolName,
                                             String taskKey,
                                             String message) {
        return new Submission<T>(status, poolName, taskKey, message, null, null);
    }

    public boolean isAccepted() {
        return SubmitStatus.ACCEPTED == status;
    }

    public SubmitStatus getStatus() {
        return status;
    }

    public String getPoolName() {
        return poolName;
    }

    public String getTaskKey() {
        return taskKey;
    }

    public String getMessage() {
        return message;
    }

    /**
     * 请求取消底层任务，并由 Smart 完成线程隔离发布 Future 取消终态。
     *
     * <p>返回 true 表示 Future 已经取消，或本次取消请求已被接受并等待完成线程发布；因此返回时
     * {@link CompletableFuture#isDone()} 不一定已经为 true。</p>
     *
     * @param mayInterruptIfRunning 是否允许向正在运行的业务线程发送中断请求
     * @return 取消已完成或已被接受时返回 true；提交被拒绝或任务已完成时返回 false
     */
    public boolean cancel(boolean mayInterruptIfRunning) {
        return cancelAction != null && cancelAction.test(mayInterruptIfRunning);
    }

    /**
     * 判断结果发布是否因强制停机或完成基础设施失效而被安全放弃。
     * 被放弃的根 Future 已经以 {@link ResultPublicationAbandonedException}
     * 进入取消终态，会唤醒所有等待者。
     */
    public boolean isAbandoned() {
        return future instanceof com.YJ1ng.threadpool.sdk.service.impl.TaskResultFuture
                && ((com.YJ1ng.threadpool.sdk.service.impl.TaskResultFuture<?>) future).isAbandoned();
    }

    /**
     * 获取任务结果 Future。
     *
     * <p>仅 ACCEPTED 状态返回非空值。Future 可能因任务异常、超时、主动取消或应用关闭而异常完成。
     * 正常结果由内部有界弹性完成线程池发布，使完成前已注册的非异步回调不会占用业务工作线程。
     * 回调仍不得执行无超时 I/O 或长时间阻塞操作，重任务应使用带显式受控执行器的 Async 组合方法。</p>
     *
     * @return ACCEPTED 状态的结果 Future；其他状态返回 null
     */
    public CompletableFuture<T> getFuture() {
        return future;
    }
}
