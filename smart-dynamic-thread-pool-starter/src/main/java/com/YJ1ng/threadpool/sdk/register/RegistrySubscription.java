package com.YJ1ng.threadpool.sdk.register;

/** 注册中心配置订阅的生命周期句柄。 */
@FunctionalInterface
public interface RegistrySubscription {

    /** 取消订阅；该方法必须幂等。 */
    void close();

    /** 没有订阅能力的注册中心使用的空句柄。 */
    static RegistrySubscription noop() {
        return () -> { };
    }
}
