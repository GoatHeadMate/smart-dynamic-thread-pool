package com.YJ1ng.threadpool.sdk.service.impl;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * 对外结果 Future 的取消适配器。
 *
 * <p>{@link CompletableFuture} 本身只改变结果状态；这里把直接 {@code cancel} 调用接回任务生命周期管理器，
 * 同时禁止调用方通过 {@code complete}/{@code completeAsync}/{@code obtrude} 伪造任务结果。任务结束后会切断到管理器的引用链，
 * 避免已完成 Future 长期持有任务句柄。</p>
 */
public final class TaskResultFuture<T> extends CompletableFuture<T> {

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

    @Override
    public boolean cancel(boolean mayInterruptIfRunning) {
        CancellationController current = controller;
        if (current != null) {
            return current.cancel(mayInterruptIfRunning, false);
        }
        if (isAbandoned()) {
            return cancelDirect(mayInterruptIfRunning) || isCancelled();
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
            return cancelDirect(mayInterruptIfRunning) || isCancelled();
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

    /** 原子标记结果发布已被放弃，避免停机时把用户回调执行在关闭线程。 */
    boolean tryMarkAbandoned() {
        if (!PUBLICATION_STATE.compareAndSet(this, ResultPublicationState.PENDING,
                ResultPublicationState.ABANDONED)) {
            return false;
        }
        detachController();
        return true;
    }

    public boolean isAbandoned() {
        return publicationState == ResultPublicationState.ABANDONED;
    }

    private boolean beginDirectPublication() {
        while (true) {
            ResultPublicationState current = publicationState;
            if (current == ResultPublicationState.PUBLISHING) {
                return true;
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
}
