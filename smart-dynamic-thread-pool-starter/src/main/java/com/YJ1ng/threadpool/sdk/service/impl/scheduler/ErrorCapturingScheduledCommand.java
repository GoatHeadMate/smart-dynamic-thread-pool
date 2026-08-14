package com.YJ1ng.threadpool.sdk.service.impl.scheduler;

import java.util.concurrent.atomic.AtomicReference;

/** 暂存 ScheduledFutureTask 本会吞掉的 Error，供外层调度 Future 再抛出。 */
public final class ErrorCapturingScheduledCommand implements Runnable {

    private final Runnable delegate;
    private final AtomicReference<Error> escapingFailure = new AtomicReference<Error>();

    public ErrorCapturingScheduledCommand(Runnable delegate) {
        if (delegate == null) {
            throw new IllegalArgumentException("scheduled command must not be null");
        }
        this.delegate = delegate;
    }

    @Override
    public void run() {
        try {
            delegate.run();
        } catch (Error failure) {
            escapingFailure.compareAndSet(null, failure);
            throw failure;
        }
    }

    Error getAndClearEscapingFailure() {
        return escapingFailure.getAndSet(null);
    }
}
