package com.YJ1ng.threadpool.sdk.service.impl.scheduler;

import java.util.concurrent.Delayed;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RunnableScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 在 JDK 调度 Future 完成内部记账后把 Error 重新抛到线程边界。
 *
 * <p>只装饰 {@link ErrorCapturingScheduledCommand}，普通第三方任务保持 JDK 原生语义。</p>
 */
public final class ErrorPropagatingScheduledThreadPoolExecutor
        extends ScheduledThreadPoolExecutor {

    public ErrorPropagatingScheduledThreadPoolExecutor(int corePoolSize,
                                                       ThreadFactory threadFactory) {
        super(corePoolSize, threadFactory);
    }

    @Override
    protected <V> RunnableScheduledFuture<V> decorateTask(
            Runnable runnable, RunnableScheduledFuture<V> task) {
        if (runnable instanceof ErrorCapturingScheduledCommand) {
            return new ErrorPropagatingScheduledFuture<V>(this,
                    (ErrorCapturingScheduledCommand) runnable, task);
        }
        return task;
    }

    private static final class ErrorPropagatingScheduledFuture<V>
            implements RunnableScheduledFuture<V> {
        private final ErrorPropagatingScheduledThreadPoolExecutor owner;
        private final ErrorCapturingScheduledCommand command;
        private final RunnableScheduledFuture<V> delegate;

        private ErrorPropagatingScheduledFuture(
                ErrorPropagatingScheduledThreadPoolExecutor owner,
                ErrorCapturingScheduledCommand command,
                RunnableScheduledFuture<V> delegate) {
            this.owner = owner;
            this.command = command;
            this.delegate = delegate;
        }

        @Override
        public boolean isPeriodic() {
            return delegate.isPeriodic();
        }

        @Override
        public long getDelay(TimeUnit unit) {
            return delegate.getDelay(unit);
        }

        @Override
        public int compareTo(Delayed other) {
            Delayed target = other;
            if (other instanceof ErrorPropagatingScheduledFuture) {
                target = ((ErrorPropagatingScheduledFuture<?>) other).delegate;
            }
            return delegate.compareTo(target);
        }

        @Override
        public void run() {
            delegate.run();
            Error failure = command.getAndClearEscapingFailure();
            if (failure != null) {
                throw failure;
            }
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            boolean cancelled = delegate.cancel(mayInterruptIfRunning);
            if (cancelled) {
                owner.remove(this);
            }
            return cancelled;
        }

        @Override public boolean isCancelled() { return delegate.isCancelled(); }
        @Override public boolean isDone() { return delegate.isDone(); }
        @Override public V get() throws InterruptedException, ExecutionException {
            return delegate.get();
        }
        @Override public V get(long timeout, TimeUnit unit)
                throws InterruptedException, ExecutionException, TimeoutException {
            return delegate.get(timeout, unit);
        }
    }
}
