package com.YJ1ng.threadpool.sdk.config;

import com.YJ1ng.threadpool.sdk.service.DynamicThreadPoolManager;
import com.YJ1ng.threadpool.sdk.register.IRegistry;
import com.YJ1ng.threadpool.sdk.spi.ThreadFactoryProvider;
import com.YJ1ng.threadpool.sdk.domain.model.entity.ThreadPoolConfigEntity;
import org.redisson.api.RedissonClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.FilteredClassLoader;

import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;

import static org.assertj.core.api.Assertions.assertThat;

/** Verifies that the generic starter can run without Redis in a servlet container. */
class AutoConfigurationCompatibilityTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DynamicThreadPoolAutoConfig.class));

    private final ApplicationContextRunner completeAutoConfigurationRunner =
            new ApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(
                            DynamicThreadPoolAutoConfig.class,
                            DynamicThreadPoolRedisAutoConfig.class));

    @Test
    void startsInTomcatStyleLocalThreadModeWithoutRedis() {
        contextRunner
                .withPropertyValues(
                        "dynamic.thread.pool.enabled=false",
                        "dynamic.thread.pool.pools.worker.core-size=1",
                        "dynamic.thread.pool.pools.worker.max-size=1",
                        "dynamic.thread.pool.pools.worker.queue-capacity=2",
                        "dynamic.thread.pool.pools.worker.default-timeout-millis=0")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(DynamicThreadPoolManager.class);
                    assertThat(context).doesNotHaveBean(RedissonClient.class);
                    assertThat(context.getBean(DynamicThreadPoolManager.class).getPoolNames())
                            .containsExactly("worker");
                });
    }

    @Test
    void bindsExplicitCompletionCapacityWithoutChangingPoolQueueCapacity() {
        contextRunner
                .withPropertyValues(
                        "dynamic.thread.pool.enabled=false",
                        "dynamic.thread.pool.completion-capacity=3",
                        "dynamic.thread.pool.pools.worker.core-size=1",
                        "dynamic.thread.pool.pools.worker.max-size=1",
                        "dynamic.thread.pool.pools.worker.queue-capacity=20")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    DynamicThreadPoolManager manager = context.getBean(DynamicThreadPoolManager.class);
                    assertThat(manager.getSnapshot("worker").getCompletionCapacity()).isEqualTo(3);
                    assertThat(manager.getSnapshot("worker").getQueueCapacity()).isEqualTo(20);
                });
    }

    @Test
    void bindsQueueTypeAndResizableQueueImplementation() {
        contextRunner
                .withPropertyValues(
                        "dynamic.thread.pool.enabled=false",
                        "dynamic.thread.pool.performance.resizable-queue-implementation=PERMIT",
                        "dynamic.thread.pool.pools.worker.core-size=1",
                        "dynamic.thread.pool.pools.worker.max-size=1",
                        "dynamic.thread.pool.pools.worker.queue-capacity=2",
                        "dynamic.thread.pool.pools.worker.queue-type=ARRAY")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    DynamicThreadPoolManager manager = context.getBean(DynamicThreadPoolManager.class);
                    assertThat(manager.getSnapshot("worker").getQueueType()).isEqualTo("ARRAY");
                    assertThat(manager.getSnapshot("worker").isQueueResizable()).isFalse();
                });
    }

    @Test
    void bindsMonitorAndTaskRelationshipSafetyOptions() {
        contextRunner
                .withPropertyValues(
                        "dynamic.thread.pool.enabled=false",
                        "dynamic.thread.pool.monitor-stall-millis=12345",
                        "dynamic.thread.pool.task-relationship.parent-child-scope-enabled=true",
                        "dynamic.thread.pool.task-relationship.blocking-wait-protection-enabled=true",
                        "dynamic.thread.pool.task-relationship.allowed-wait-directions[0]=coordinator->worker",
                        "dynamic.thread.pool.pools.worker.core-size=1",
                        "dynamic.thread.pool.pools.worker.max-size=1",
                        "dynamic.thread.pool.pools.worker.queue-capacity=2")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    DynamicThreadPoolAutoProperties properties =
                            context.getBean(DynamicThreadPoolAutoProperties.class);
                    assertThat(properties.getMonitorStallMillis()).isEqualTo(12345L);
                    assertThat(properties.getTaskRelationship().isParentChildScopeEnabled()).isTrue();
                    assertThat(properties.getTaskRelationship().isBlockingWaitProtectionEnabled()).isTrue();
                    assertThat(properties.getTaskRelationship().getAllowedWaitDirections())
                            .containsExactly("coordinator->worker");
                });
    }

    @Test
    void keepsGenericLegacyConfigurationPrefixUsable() {
        contextRunner
                .withPropertyValues(
                        "smart.thread-pool.require-managed-thread-factory=false",
                        "smart.thread-pool.pools.smart-worker.core-size=1",
                        "smart.thread-pool.pools.smart-worker.max-size=1",
                        "smart.thread-pool.pools.smart-worker.queue-capacity=2",
                        "smart.thread-pool.pools.smart-worker.default-timeout-millis=0")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(DynamicThreadPoolManager.class);
                    assertThat(context).doesNotHaveBean(RedissonClient.class);
                    assertThat(context.getBean(DynamicThreadPoolManager.class).getPoolNames())
                            .contains("smart-coordinator", "smart-worker");
                });
    }

    @Test
    void customRegistryWorksWithoutRedissonOnTheRuntimeClasspath() {
        completeAutoConfigurationRunner
                .withClassLoader(new FilteredClassLoader(RedissonClient.class))
                .withUserConfiguration(CustomRegistryConfiguration.class)
                .withPropertyValues(
                        "dynamic.thread.pool.enabled=true",
                        "dynamic.thread.pool.pools.worker.core-size=1",
                        "dynamic.thread.pool.pools.worker.max-size=1",
                        "dynamic.thread.pool.pools.worker.queue-capacity=2",
                        "dynamic.thread.pool.pools.worker.default-timeout-millis=0")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(DynamicThreadPoolManager.class);
                    assertThat(context).hasSingleBean(IRegistry.class);
                    assertThat(context).doesNotHaveBean(RedissonClient.class);
                });
    }

    @Test
    void customRegistryTakesPrecedenceWhenRedissonIsPresent() {
        completeAutoConfigurationRunner
                .withUserConfiguration(CustomRegistryConfiguration.class)
                .withPropertyValues(
                        "dynamic.thread.pool.enabled=true",
                        "dynamic.thread.pool.pools.worker.core-size=1",
                        "dynamic.thread.pool.pools.worker.max-size=1",
                        "dynamic.thread.pool.pools.worker.queue-capacity=2",
                        "dynamic.thread.pool.pools.worker.default-timeout-millis=0")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(IRegistry.class);
                    assertThat(context).doesNotHaveBean(RedissonClient.class);
                });
    }

    @Test
    void providerOwnershipMetadataFailureFallsBackToLocalLifecycle() {
        FailingOwnershipProvider provider = new FailingOwnershipProvider();
        contextRunner
                .withBean(ThreadFactoryProvider.class, () -> provider)
                .withPropertyValues(
                        "dynamic.thread.pool.enabled=false",
                        "dynamic.thread.pool.pools.worker.core-size=1",
                        "dynamic.thread.pool.pools.worker.max-size=1",
                        "dynamic.thread.pool.pools.worker.queue-capacity=2")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    DynamicThreadPoolManager manager = context.getBean(DynamicThreadPoolManager.class);
                    manager.stop();
                    assertThat(provider.scheduler.isShutdown()).isFalse();
                    provider.scheduler.shutdownNow();
                });
    }

    private static final class FailingOwnershipProvider implements ThreadFactoryProvider {
        private final ScheduledThreadPoolExecutor scheduler =
                new ScheduledThreadPoolExecutor(1);

        @Override
        public ThreadFactory getThreadFactory() {
            return Thread::new;
        }

        @Override
        public ScheduledExecutorService getScheduledExecutorService() {
            return scheduler;
        }

        @Override
        public boolean isScheduledExecutorServiceManaged() {
            throw new IllegalStateException("provider metadata unavailable");
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class CustomRegistryConfiguration {
        @Bean
        IRegistry customRegistry() {
            return new IRegistry() {
                @Override
                public void reportThreadPool(List<ThreadPoolConfigEntity> entities) {
                }

                @Override
                public void reportThreadPoolConfigParameter(ThreadPoolConfigEntity entity) {
                }

                @Override
                public ThreadPoolConfigEntity readThreadPoolConfigParameter(
                        String appName, String poolName) {
                    return null;
                }
            };
        }
    }
}
