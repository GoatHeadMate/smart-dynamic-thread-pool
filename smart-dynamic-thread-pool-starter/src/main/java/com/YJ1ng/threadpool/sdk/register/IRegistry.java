package com.YJ1ng.threadpool.sdk.register;

import com.YJ1ng.threadpool.sdk.domain.model.entity.ThreadPoolConfigEntity;

import java.util.List;
import java.util.function.Consumer;

/**
 * 注册中心接口（可插拔配置中心）。
 *
 * <p>默认提供 Redis(Redisson) 实现；实现本接口即可替换为 Nacos、ZooKeeper 等其他配置中心。</p>
 */
public interface IRegistry {

    /** 上报线程池运行列表。 */
    void reportThreadPool(List<ThreadPoolConfigEntity> threadPoolEntities);

    /** 上报单个线程池的配置参数（用于历史配置恢复）。 */
    void reportThreadPoolConfigParameter(ThreadPoolConfigEntity threadPoolConfigEntity);

    /** 读取单个线程池的历史配置参数；不存在时返回 null。 */
    ThreadPoolConfigEntity readThreadPoolConfigParameter(String appName, String threadPoolName);

    /**
     * 可选的配置变更订阅能力。没有消息订阅能力的注册中心可以保留默认空实现，
     * 仍然支持启动恢复和定时上报。
     */
    default RegistrySubscription subscribe(String appName,
                                           Consumer<ThreadPoolConfigEntity> listener) {
        return RegistrySubscription.noop();
    }
}
