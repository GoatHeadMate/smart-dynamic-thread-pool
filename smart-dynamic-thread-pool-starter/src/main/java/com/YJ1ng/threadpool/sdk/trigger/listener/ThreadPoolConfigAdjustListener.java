package com.YJ1ng.threadpool.sdk.trigger.listener;

import com.YJ1ng.threadpool.sdk.service.IDynamicThreadPoolService;
import com.YJ1ng.threadpool.sdk.domain.model.entity.ThreadPoolConfigEntity;
import com.YJ1ng.threadpool.sdk.register.IRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 线程池配置调整监听器：收到 Redis 主题消息后应用新配置并回写最新数据。
 */
public class ThreadPoolConfigAdjustListener {

    private final Logger logger = LoggerFactory.getLogger(ThreadPoolConfigAdjustListener.class);

    private final IDynamicThreadPoolService dynamicThreadPoolService;
    private final IRegistry registry;

    public ThreadPoolConfigAdjustListener(IDynamicThreadPoolService dynamicThreadPoolService,
                                          IRegistry registry) {
        this.dynamicThreadPoolService = dynamicThreadPoolService;
        this.registry = registry;
    }

    public void onMessage(ThreadPoolConfigEntity entity) {
        if (entity == null || entity.getThreadPoolName() == null
                || entity.getThreadPoolName().trim().isEmpty()) {
            logger.warn("ignore empty dynamic thread pool config message");
            return;
        }
        try {
            logger.info("dynamic thread pool adjust: pool={}, core={}, max={}, queue={}",
                    entity.getThreadPoolName(), entity.getCorePoolSize(),
                    entity.getMaximumPoolSize(), entity.getQueueCapacity());
            dynamicThreadPoolService.updateThreadPoolConfig(entity);

            registry.reportThreadPool(dynamicThreadPoolService.queryThreadPoolList());
            registry.reportThreadPoolConfigParameter(
                    dynamicThreadPoolService.queryThreadPoolConfigByName(entity.getThreadPoolName()));
        } catch (RuntimeException failure) {
            // A malformed message or a temporarily unavailable registry must not terminate
            // the Redisson listener callback thread or affect business executors.
            logger.warn("dynamic thread pool adjustment ignored: pool={}, reason={}",
                    entity.getThreadPoolName(), failure.toString());
        }
    }
}
