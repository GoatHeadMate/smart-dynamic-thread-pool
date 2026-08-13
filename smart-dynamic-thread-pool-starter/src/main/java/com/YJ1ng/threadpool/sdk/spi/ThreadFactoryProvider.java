package com.YJ1ng.threadpool.sdk.spi;

import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ScheduledExecutorService;

/**
 * 可插拔线程工厂提供者。
 *
 * <p>默认情况下组件使用普通命名线程（{@code smart-<pool>-<seq>}）。当运行环境需要由容器统一管理线程
 * 生命周期与上下文（例如应用服务器提供的受管线程工厂）时，实现本接口并注册为 Spring Bean，返回容器
 * 提供的 {@link ThreadFactory}。组件会用它创建线程并仅补充诊断名称，同时保留容器线程的既有属性。</p>
 *
 * <p>返回 {@code null} 表示不提供受管工厂，组件回退为普通命名线程。</p>
 */
public interface ThreadFactoryProvider {

    /** 返回容器受管线程工厂；返回 null 表示降级为普通命名线程。 */
    ThreadFactory getThreadFactory();

    /**
     * 可选的受管恢复调度器。
     *
     * <p>Tomcat 等普通 Servlet 容器通常返回 {@code null}，Starter 会创建并负责关闭
     * 自有调度器；TongWeb 等支持 Jakarta/Java EE Concurrency 的容器可以返回受管调度器，
     * Starter 只提交和取消自己的巡检任务，不会关闭容器资源。默认方法保证旧实现无需修改即可升级。</p>
     */
    default ScheduledExecutorService getScheduledExecutorService() {
        return null;
    }

    /** 返回 {@code true} 表示上面的调度器由容器管理，生命周期结束时不得 shutdown。 */
    default boolean isScheduledExecutorServiceManaged() {
        return true;
    }
}
