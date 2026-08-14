package com.YJ1ng.threadpool.sdk.service.impl.container;

/** 受管线程已被容器请求退出，用 Error 跨过执行器内部边界。 */
public final class ManagedThreadShutdownError extends Error {
    private static final long serialVersionUID = 1L;

    public ManagedThreadShutdownError(String message) {
        super(message);
    }
}
