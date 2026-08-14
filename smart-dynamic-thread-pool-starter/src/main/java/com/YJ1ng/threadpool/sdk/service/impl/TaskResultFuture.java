package com.YJ1ng.threadpool.sdk.service.impl;

import com.YJ1ng.threadpool.sdk.domain.ResultPublicationAbandonedException;
import com.YJ1ng.threadpool.sdk.domain.TaskRelationshipPolicy;
import com.YJ1ng.threadpool.sdk.service.impl.context.TaskExecutionContexts;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * 对外结果 Future 的取消适配器。
 *
 * <p>{@link CompletableFuture} 本身只改变结果状态；这里把直接 {@code cancel} 调用接回任务生命周期管理器，
 * 同时禁止调用方通过 {@code complete}/{@code completeAsync}/{@code obtrude} 伪造任务结果。任务结束后会切断到管理器的引用链，
 * 避免已完成 Future 长期持有任务句柄。</p>
 */
public class TaskResultFuture<T> extends CompletableFuture<T> {

    private static final VarHandle CONTROLLER;
    private static final VarHandle DIRECT_CANCELLATION_CLAIMED;
    private static final VarHandle PUBLICATION_STATE;

    static {
        try {
            MethodHandles.Lookup lookup = MethodHandles.lookup();
            CONTROLLER = lookup.findVarHandle(
                    TaskResultFuture.class, "controller", CancellationController.class);
            DIRECT_CANCELLATION_CLAIMED = lookup.findVarHandle(
                    TaskResultFuture.class, "directCancellationClaimed", boolean.class);
            PUBLICATION_STATE = lookup.findVarHandle(
                    TaskResultFuture.class, "publicationState", ResultPublicationState.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private volatile CancellationController controller;
    private volatile boolean directCancellationClaimed;
    private volatile ResultPublicationState publicationState = ResultPublicationState.PENDING;

    TaskResultFuture(CancellationController controller) {
        this.controller = controller;
    }

    static <T> TaskResultFuture<T> create(CancellationController controller,
                                          Object ownerGenerationIdentity,
                                          String ownerPoolName,
                                          TaskRelationshipPolicy relationshipPolicy) {
        if (relationshipPolicy != null
                && relationshipPolicy.isBlockingWaitProtectionEnabled()) {
            return new DirectionGuardedTaskResultFuture<T>(controller,
                    ownerGenerationIdentity, ownerPoolName, relationshipPolicy);
        }
        return new TaskResultFuture<T>(controller);
    }

    @Override
    public boolean cancel(boolean mayInterruptIfRunning) {
        CancellationController current = controller;
        if (current != null) {
            return current.cancel(mayInterruptIfRunning, false);
        }
        if (isAbandoned()) {
            return true;
        }
        return isCancelled();
    }

    /** 由管理器使用完成线程发布取消，避免调用线程执行已注册的同步回调。 */
    boolean cancelIsolated(boolean mayInterruptIfRunning) {
        CancellationController current = controller;
        if (current != null) {
            return current.cancel(mayInterruptIfRunning, true);
        }
        if (isAbandoned()) {
            return true;
        }
        return isCancelled();
    }

    /** 调用方不能伪造任务成功；结果只能由任务管理器发布。 */
    @Override
    public boolean complete(T value) {
        return false;
    }

    /** 调用方不能伪造任务失败；结果只能由任务管理器发布。 */
    @Override
    public boolean completeExceptionally(Throwable ex) {
        return false;
    }

    /** Java 9+ 的异步完成入口同样不能用于伪造任务结果。 */
    @Override
    public CompletableFuture<T> completeAsync(Supplier<? extends T> supplier) {
        throw new UnsupportedOperationException("smart task result is managed internally");
    }

    /** Java 9+ 的异步完成入口同样不能用于伪造任务结果。 */
    @Override
    public CompletableFuture<T> completeAsync(Supplier<? extends T> supplier, Executor executor) {
        throw new UnsupportedOperationException("smart task result is managed internally");
    }

    /** 禁止绕过状态机强制覆盖任务结果。 */
    @Override
    public void obtrudeValue(T value) {
        throw new UnsupportedOperationException("smart task result is managed internally");
    }

    /** 禁止绕过状态机强制覆盖任务异常。 */
    @Override
    public void obtrudeException(Throwable ex) {
        throw new UnsupportedOperationException("smart task result is managed internally");
    }

    boolean completeValueDirect(T value) {
        if (!beginDirectPublication()) {
            return false;
        }
        try {
            return super.complete(value);
        } finally {
            detachController();
        }
    }

    boolean completeFailureDirect(Throwable failure) {
        if (!beginDirectPublication()) {
            return false;
        }
        try {
            return super.completeExceptionally(failure);
        } finally {
            detachController();
        }
    }

    /**
     * 绕过覆写入口，由唯一发布者改变结果 Future 的取消状态。
     * 并发失败者只读取当前状态，不调用父类 cancel，也不归还完成许可；实际发布者会在
     * 同步回调全部返回后切断控制器引用并归还许可。
     */
    boolean cancelDirect(boolean mayInterruptIfRunning) {
        boolean claimed = DIRECT_CANCELLATION_CLAIMED.compareAndSet(this, false, true);
        if (!claimed) {
            return isCancelled();
        }
        CancellationController current = (CancellationController) CONTROLLER.getAndSet(this, null);
        PUBLICATION_STATE.compareAndSet(this, ResultPublicationState.PENDING,
                ResultPublicationState.PUBLISHING);
        boolean result = super.cancel(mayInterruptIfRunning);
        if (current != null) {
            current.finishCancellationPublication();
        }
        return result;
    }

    /** 取得放弃权后立即写入取消终态，不留下永久未完成 Future。 */
    boolean tryCompleteAbandoned(String reason, Throwable cause) {
        ResultPublicationAbandonedException abandonment =
                new ResultPublicationAbandonedException(reason, cause);
        if (!PUBLICATION_STATE.compareAndSet(this, ResultPublicationState.PENDING,
                ResultPublicationState.ABANDONED)) {
            return false;
        }
        try {
            super.completeExceptionally(abandonment);
        } finally {
            detachController();
        }
        return true;
    }

    public boolean isAbandoned() {
        return publicationState == ResultPublicationState.ABANDONED;
    }

    private boolean beginDirectPublication() {
        while (true) {
            ResultPublicationState current = publicationState;
            if (current == ResultPublicationState.PUBLISHING) {
                return false;
            }
            if (current == ResultPublicationState.ABANDONED) {
                return false;
            }
            if (PUBLICATION_STATE.compareAndSet(this, ResultPublicationState.PENDING,
                    ResultPublicationState.PUBLISHING)) {
                return true;
            }
        }
    }

    private enum ResultPublicationState {
        PENDING,
        PUBLISHING,
        ABANDONED
    }

    private void detachController() {
        controller = null;
    }

    private static void rejectUnsafeBlockingWait(
            CompletableFuture<?> future,
            Object ownerGenerationIdentity,
            String ownerPoolName,
            TaskRelationshipPolicy relationshipPolicy) {
        if (TaskExecutionContexts.isCompletionThread()) {
            throw new IllegalStateException(
                    "a smart completion thread must not wait for a smart Future");
        }
        if (future.isDone() || !relationshipPolicy.isBlockingWaitProtectionEnabled()) {
            return;
        }
        TaskExecutionContexts.TaskContext current = TaskExecutionContexts.currentTask();
        if (current != null && !current.canWaitFor(
                ownerGenerationIdentity, ownerPoolName, relationshipPolicy)) {
            throw new IllegalStateException(
                    "unsafe smart Future wait direction: sourcePool="
                            + current.getPoolName() + ", targetPool=" + ownerPoolName
                            + ", allowed=" + relationshipPolicy.getAllowedWaitDirections());
        }
    }

    /** 只在显式启用方向保护时分配并携带等待域。 */
    private static final class DirectionGuardedTaskResultFuture<T>
            extends TaskResultFuture<T> {
        private final Object ownerGenerationIdentity;
        private final String ownerPoolName;
        private final TaskRelationshipPolicy relationshipPolicy;

        private DirectionGuardedTaskResultFuture(CancellationController controller,
                                                 Object ownerGenerationIdentity,
                                                 String ownerPoolName,
                                                 TaskRelationshipPolicy relationshipPolicy) {
            super(controller);
            this.ownerGenerationIdentity = ownerGenerationIdentity;
            this.ownerPoolName = ownerPoolName;
            this.relationshipPolicy = relationshipPolicy;
        }

        @Override
        public T get() throws InterruptedException, ExecutionException {
            rejectUnsafeBlockingWait(this, ownerGenerationIdentity,
                    ownerPoolName, relationshipPolicy);
            return super.get();
        }

        @Override
        public T get(long timeout, TimeUnit unit)
                throws InterruptedException, ExecutionException, TimeoutException {
            rejectUnsafeBlockingWait(this, ownerGenerationIdentity,
                    ownerPoolName, relationshipPolicy);
            return super.get(timeout, unit);
        }

        @Override
        public T join() {
            rejectUnsafeBlockingWait(this, ownerGenerationIdentity,
                    ownerPoolName, relationshipPolicy);
            return super.join();
        }

        @Override
        public <U> CompletableFuture<U> newIncompleteFuture() {
            return new DirectionGuardedDependentFuture<U>(ownerGenerationIdentity,
                    ownerPoolName, relationshipPolicy);
        }
    }

    /** 启用方向保护时，派生阶段继承相同等待域。 */
    private static final class DirectionGuardedDependentFuture<T>
            extends CompletableFuture<T> {
        private final Object ownerGenerationIdentity;
        private final String ownerPoolName;
        private final TaskRelationshipPolicy relationshipPolicy;

        private DirectionGuardedDependentFuture(Object ownerGenerationIdentity,
                                                String ownerPoolName,
                                                TaskRelationshipPolicy relationshipPolicy) {
            this.ownerGenerationIdentity = ownerGenerationIdentity;
            this.ownerPoolName = ownerPoolName;
            this.relationshipPolicy = relationshipPolicy;
        }

        @Override
        public T get() throws InterruptedException, ExecutionException {
            rejectUnsafeBlockingWait(this, ownerGenerationIdentity,
                    ownerPoolName, relationshipPolicy);
            return super.get();
        }

        @Override
        public T get(long timeout, TimeUnit unit)
                throws InterruptedException, ExecutionException, TimeoutException {
            rejectUnsafeBlockingWait(this, ownerGenerationIdentity,
                    ownerPoolName, relationshipPolicy);
            return super.get(timeout, unit);
        }

        @Override
        public T join() {
            rejectUnsafeBlockingWait(this, ownerGenerationIdentity,
                    ownerPoolName, relationshipPolicy);
            return super.join();
        }

        @Override
        public <U> CompletableFuture<U> newIncompleteFuture() {
            return new DirectionGuardedDependentFuture<U>(ownerGenerationIdentity,
                    ownerPoolName, relationshipPolicy);
        }
    }
}
