package com.YJ1ng.threadpool.healing.probe.config;

import com.YJ1ng.threadpool.healing.probe.HealingProbeService;
import com.YJ1ng.threadpool.sdk.service.DynamicThreadPoolManager;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class HealingProbeAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    com.YJ1ng.threadpool.sdk.config.DynamicThreadPoolAutoConfig.class,
                    HealingProbeAutoConfiguration.class));

    @Test
    void staysDisabledByDefault() {
        contextRunner.run(context -> assertThat(context)
                .doesNotHaveBean(HealingProbeService.class));
    }

    @Test
    void startsProbeOnlyWhenEnabledAndStarterIsAvailable() {
        contextRunner.withPropertyValues(
                        "dynamic.thread.pool.healing.enabled=true",
                        "dynamic.thread.pool.pools.worker.core-size=1",
                        "dynamic.thread.pool.pools.worker.max-size=1",
                        "dynamic.thread.pool.pools.worker.queue-capacity=2",
                        "dynamic.thread.pool.pools.worker.default-timeout-millis=0")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(DynamicThreadPoolManager.class);
                    assertThat(context).hasSingleBean(HealingProbeService.class);
                });
    }
}
