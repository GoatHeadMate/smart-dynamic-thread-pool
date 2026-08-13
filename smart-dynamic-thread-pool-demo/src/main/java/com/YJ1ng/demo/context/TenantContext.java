package com.YJ1ng.demo.context;

/**
 * 示例：业务侧自定义的租户 ThreadLocal 上下文。
 *
 * <p>线程池复用线程，任务结束后必须清理，否则会串到下一个任务。组件不反射清空所有 ThreadLocal，
 * 由项目通过 {@link com.YJ1ng.threadpool.sdk.spi.ThreadContextCleaner} 显式清理。</p>
 */
public final class TenantContext {

    private static final ThreadLocal<String> TENANT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static void set(String tenant) {
        TENANT.set(tenant);
    }

    public static String get() {
        return TENANT.get();
    }

    public static void clear() {
        TENANT.remove();
    }
}
