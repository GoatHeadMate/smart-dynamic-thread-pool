package com.YJ1ng.threadpool.sdk.service.impl;
import com.YJ1ng.threadpool.sdk.service.IDynamicThreadPoolService;
import com.YJ1ng.threadpool.sdk.service.DynamicThreadPoolManager;

import com.YJ1ng.threadpool.sdk.domain.PoolSnapshot;
import com.YJ1ng.threadpool.sdk.domain.model.entity.ThreadPoolConfigEntity;
import com.YJ1ng.threadpool.sdk.register.IRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.context.event.EventListener;

import java.util.ArrayList;
import java.util.List;

/**
 * 动态线程池服务实现，委托 {@link DynamicThreadPoolManager} 完成查询与调整。
 */
public class DynamicThreadPoolService implements IDynamicThreadPoolService {

    private final Logger logger = LoggerFactory.getLogger(DynamicThreadPoolService.class);

    private final String applicationName;
    private final DynamicThreadPoolManager manager;
    private final IRegistry registry;

    public DynamicThreadPoolService(String applicationName,
                                    DynamicThreadPoolManager manager,
                                    IRegistry registry) {
        this.applicationName = applicationName;
        this.manager = manager;
        this.registry = registry;
    }

    @Override
    public List<ThreadPoolConfigEntity> queryThreadPoolList() {
        List<PoolSnapshot> snapshots = manager.getAllSnapshots();
        List<ThreadPoolConfigEntity> entities = new ArrayList<ThreadPoolConfigEntity>(snapshots.size());
        for (PoolSnapshot snapshot : snapshots) {
            entities.add(toEntity(snapshot));
        }
        return entities;
    }

    @Override
    public ThreadPoolConfigEntity queryThreadPoolConfigByName(String threadPoolName) {
        return toEntity(manager.getSnapshot(threadPoolName));
    }

    @Override
    public void updateThreadPoolConfig(ThreadPoolConfigEntity entity) {
        if (entity == null || !applicationName.equals(entity.getAppName())) {
            return;
        }
        PoolSnapshot current = manager.getSnapshot(entity.getThreadPoolName());
        String requestedQueueType = entity.getQueueType();
        if (requestedQueueType != null && !requestedQueueType.trim().isEmpty()
                && !requestedQueueType.equalsIgnoreCase(current.getQueueType())) {
            throw new IllegalArgumentException("queue type cannot be changed online: current="
                    + current.getQueueType() + ", requested=" + requestedQueueType);
        }
        manager.updatePoolConfig(entity.getThreadPoolName(),
                entity.getCorePoolSize(),
                entity.getMaximumPoolSize(),
                entity.getQueueCapacity(),
                null);
    }

    @Override
    public String getApplicationName() {
        return applicationName;
    }

    @Override
    @EventListener(ApplicationStartedEvent.class)
    public void restoreFromRegistry() {
        for (String poolName : manager.getPoolNames()) {
            try {
                ThreadPoolConfigEntity saved = registry.readThreadPoolConfigParameter(applicationName, poolName);
                if (saved == null) {
                    continue;
                }
                manager.updatePoolConfig(poolName,
                        saved.getCorePoolSize(),
                        saved.getMaximumPoolSize(),
                        saved.getQueueCapacity(),
                        null);
                logger.info("dynamic thread pool restored config: pool={}, core={}, max={}, queue={}",
                        poolName, saved.getCorePoolSize(), saved.getMaximumPoolSize(),
                        saved.getQueueCapacity());
            } catch (RuntimeException failure) {
                logger.warn("dynamic thread pool restore skipped: pool={}, reason={}",
                        poolName, failure.toString());
            }
        }
    }

    private ThreadPoolConfigEntity toEntity(PoolSnapshot snapshot) {
        ThreadPoolConfigEntity entity = new ThreadPoolConfigEntity();
        entity.setAppName(applicationName);
        entity.setThreadPoolName(snapshot.getPoolName());
        entity.setCorePoolSize(snapshot.getCorePoolSize());
        entity.setMaximumPoolSize(snapshot.getMaximumPoolSize());
        entity.setQueueCapacity(snapshot.getQueueCapacity());
        entity.setActiveCount(snapshot.getActiveCount());
        entity.setPoolSize(snapshot.getPoolSize());
        entity.setQueueType(snapshot.getQueueType());
        entity.setQueueResizable(snapshot.isQueueResizable());
        entity.setQueueSize(snapshot.getQueueSize());
        entity.setRemainingCapacity(snapshot.getQueueRemainingCapacity());
        return entity;
    }
}
