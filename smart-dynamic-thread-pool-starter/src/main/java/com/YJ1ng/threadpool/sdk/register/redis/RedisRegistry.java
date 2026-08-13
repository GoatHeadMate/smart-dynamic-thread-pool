package com.YJ1ng.threadpool.sdk.register.redis;

import com.YJ1ng.threadpool.sdk.domain.model.entity.ThreadPoolConfigEntity;
import com.YJ1ng.threadpool.sdk.domain.model.valobj.RegistryEnumVO;
import com.YJ1ng.threadpool.sdk.register.IRegistry;
import com.YJ1ng.threadpool.sdk.register.RegistrySubscription;
import org.redisson.api.RBucket;
import org.redisson.api.RMap;
import org.redisson.api.RedissonClient;

import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;

/**
 * Redis 注册中心实现。
 */
public class RedisRegistry implements IRegistry {

    private final RedissonClient redisClient;

    public RedisRegistry(RedissonClient redisClient) {
        this.redisClient = redisClient;
    }

    @Override
    public void reportThreadPool(List<ThreadPoolConfigEntity> threadPoolEntities) {
        RMap<String, ThreadPoolConfigEntity> map =
                redisClient.getMap(RegistryEnumVO.THREAD_POOL_CONFIG_LIST_KEY.getKey());
        for (ThreadPoolConfigEntity entity : threadPoolEntities) {
            String uniqueKey = entity.getAppName() + "_" + entity.getThreadPoolName();
            map.put(uniqueKey, entity);
        }
    }

    @Override
    public void reportThreadPoolConfigParameter(ThreadPoolConfigEntity threadPoolConfigEntity) {
        String cacheKey = RegistryEnumVO.THREAD_POOL_CONFIG_PARAMETER_LIST_KEY.getKey()
                + "_" + threadPoolConfigEntity.getAppName()
                + "_" + threadPoolConfigEntity.getThreadPoolName();
        RBucket<ThreadPoolConfigEntity> bucket = redisClient.getBucket(cacheKey);
        bucket.set(threadPoolConfigEntity, Duration.ofDays(30));
    }

    @Override
    public ThreadPoolConfigEntity readThreadPoolConfigParameter(String appName, String threadPoolName) {
        String cacheKey = RegistryEnumVO.THREAD_POOL_CONFIG_PARAMETER_LIST_KEY.getKey()
                + "_" + appName + "_" + threadPoolName;
        return redisClient.<ThreadPoolConfigEntity>getBucket(cacheKey).get();
    }

    @Override
    public RegistrySubscription subscribe(String appName,
                                           Consumer<ThreadPoolConfigEntity> listener) {
        if (listener == null) {
            throw new IllegalArgumentException("registry listener must not be null");
        }
        String topicKey = RegistryEnumVO.DYNAMIC_THREAD_POOL_REDIS_TOPIC.getKey()
                + "_" + appName;
        org.redisson.api.RTopic topic = redisClient.getTopic(topicKey);
        int listenerId = topic.addListener(ThreadPoolConfigEntity.class,
                (channel, entity) -> listener.accept(entity));
        return () -> topic.removeListener(listenerId);
    }
}
