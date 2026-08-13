package com.YJ1ng.threadpool.sdk.config;

import com.YJ1ng.threadpool.sdk.register.IRegistry;
import com.YJ1ng.threadpool.sdk.register.redis.RedisRegistry;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.codec.JsonJacksonCodec;
import org.redisson.config.Config;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

/** Optional Redisson adapter for the generic registry integration. */
@AutoConfiguration
@ConditionalOnClass(name = {"org.redisson.Redisson", "org.redisson.api.RedissonClient"})
@ConditionalOnProperty(prefix = "dynamic.thread.pool", name = "enabled",
        havingValue = "true", matchIfMissing = false)
@ConditionalOnMissingBean(IRegistry.class)
public class DynamicThreadPoolRedisAutoConfig {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(DynamicThreadPoolRedisAutoConfig.class);

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnMissingBean(RedissonClient.class)
    RedissonClient dynamicThreadPoolRedissonClient(DynamicThreadPoolAutoProperties properties) {
        DynamicThreadPoolAutoProperties.RedisConfig redis = properties.getRedis();
        if (redis == null) {
            throw new IllegalArgumentException("dynamic.thread.pool.redis must not be null");
        }
        if (redis.getHost() == null || redis.getHost().trim().isEmpty()) {
            throw new IllegalArgumentException("dynamic.thread.pool.redis.host must not be blank");
        }
        if (redis.getPort() <= 0 || redis.getPort() > 65535) {
            throw new IllegalArgumentException("dynamic.thread.pool.redis.port must be in [1, 65535]");
        }
        Config config = new Config();
        config.setCodec(JsonJacksonCodec.INSTANCE);
        config.useSingleServer()
                .setAddress("redis://" + redis.getHost() + ":" + redis.getPort())
                .setConnectionPoolSize(redis.getPoolSize())
                .setConnectionMinimumIdleSize(redis.getMinIdleSize())
                .setIdleConnectionTimeout(redis.getIdleTimeout())
                .setConnectTimeout(redis.getConnectTimeout())
                .setRetryAttempts(redis.getRetryAttempts())
                .setRetryInterval(redis.getRetryInterval())
                .setPingConnectionInterval(redis.getPingInterval())
                .setKeepAlive(redis.isKeepAlive());
        if (redis.getPassword() != null && !redis.getPassword().trim().isEmpty()) {
            config.useSingleServer().setPassword(redis.getPassword());
        }
        RedissonClient client = Redisson.create(config);
        LOGGER.info("dynamic thread pool redis registry initialized: {}:{}",
                redis.getHost(), redis.getPort());
        return client;
    }

    @Bean
    IRegistry dynamicThreadPoolRegistry(RedissonClient redissonClient) {
        return new RedisRegistry(redissonClient);
    }
}
