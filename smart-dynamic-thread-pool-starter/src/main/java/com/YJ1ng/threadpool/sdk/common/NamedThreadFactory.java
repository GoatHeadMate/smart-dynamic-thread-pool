package com.YJ1ng.threadpool.sdk.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 为 Smart 执行器生成可识别线程。
 *
 * <p>当注入容器受管线程工厂时，保留容器线程属性，仅补充诊断名称；本地降级线程显式设置类加载器和
 * 异常处理器，避免继承调用线程的上下文类加载器。</p>
 */
public final class NamedThreadFactory implements ThreadFactory {

    private static final Logger LOGGER = LoggerFactory.getLogger(NamedThreadFactory.class);

    private final String prefix;
    private final ThreadFactory managedThreadFactory;
    private final AtomicInteger sequence = new AtomicInteger(1);

    public NamedThreadFactory(String prefix, ThreadFactory managedThreadFactory) {
        this.prefix = prefix;
        this.managedThreadFactory = managedThreadFactory;
    }

    @Override
    public Thread newThread(Runnable runnable) {
        String threadName = prefix + sequence.getAndIncrement();
        if (managedThreadFactory != null) {
            Thread managedThread = managedThreadFactory.newThread(runnable);
            if (managedThread == null) {
                throw new IllegalStateException("managed thread factory returned null");
            }
            try {
                managedThread.setName(threadName);
            } catch (Throwable failure) {
                LOGGER.warn("managed thread name could not be set: requested={}, actual={}, reason={}",
                        threadName, managedThread.getName(), failure.toString());
            }
            return managedThread;
        }

        Thread thread = new Thread(runnable, threadName);
        thread.setDaemon(false);
        thread.setPriority(Thread.NORM_PRIORITY);
        thread.setContextClassLoader(NamedThreadFactory.class.getClassLoader());
        thread.setUncaughtExceptionHandler((t, e) ->
                LOGGER.error("uncaught exception in smart thread: " + t.getName(), e));
        return thread;
    }
}
