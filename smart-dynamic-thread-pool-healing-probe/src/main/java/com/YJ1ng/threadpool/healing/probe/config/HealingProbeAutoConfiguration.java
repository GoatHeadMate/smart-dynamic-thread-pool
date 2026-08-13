package com.YJ1ng.threadpool.healing.probe.config;

import com.YJ1ng.threadpool.healing.probe.HealingProbeService;
import com.YJ1ng.threadpool.healing.probe.adapter.RecoveryCommandAdapter;
import com.YJ1ng.threadpool.healing.probe.collector.JvmHealthCollector;
import com.YJ1ng.threadpool.healing.probe.control.HealingControlPlaneClient;
import com.YJ1ng.threadpool.healing.probe.collector.PoolSampleCollector;
import com.YJ1ng.threadpool.healing.probe.detector.ProbeIncidentDetector;
import com.YJ1ng.threadpool.healing.probe.security.RecoveryCommandVerifier;
import com.YJ1ng.threadpool.healing.probe.store.HealingProbeSnapshotStore;
import com.YJ1ng.threadpool.healing.probe.web.HealingProbeController;
import com.YJ1ng.threadpool.sdk.service.DynamicThreadPoolDiagnostics;
import com.YJ1ng.threadpool.sdk.service.DynamicThreadPoolManager;
import com.YJ1ng.threadpool.sdk.service.DynamicThreadPoolRecoveryControl;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.reactive.function.client.WebClient;

/** 业务 JVM 内自愈探针自动装配；默认关闭，启用后才创建采集线程和管理命令入口。 */
@AutoConfiguration
@AutoConfigureAfter(name = "com.YJ1ng.threadpool.sdk.config.DynamicThreadPoolAutoConfig")
@EnableConfigurationProperties(HealingProbeProperties.class)
@ConditionalOnProperty(prefix = "dynamic.thread.pool.healing", name = "enabled",
        havingValue = "true", matchIfMissing = false)
@ConditionalOnBean(DynamicThreadPoolManager.class)
public class HealingProbeAutoConfiguration {

    @Bean
    PoolSampleCollector healingPoolSampleCollector(DynamicThreadPoolDiagnostics diagnostics,
                                                   HealingProbeProperties properties) {
        return new PoolSampleCollector(diagnostics, properties);
    }

    @Bean
    JvmHealthCollector healingJvmHealthCollector() {
        return new JvmHealthCollector();
    }

    @Bean
    ProbeIncidentDetector healingProbeIncidentDetector(HealingProbeProperties properties) {
        return new ProbeIncidentDetector(properties);
    }

    @Bean
    HealingProbeSnapshotStore healingProbeSnapshotStore(HealingProbeProperties properties) {
        return new HealingProbeSnapshotStore(properties.getRetainedIncidents());
    }

    @Bean
    HealingProbeService healingProbeService(DynamicThreadPoolDiagnostics diagnostics,
                                            HealingProbeProperties properties,
                                            PoolSampleCollector poolCollector,
                                            JvmHealthCollector jvmCollector,
                                            ProbeIncidentDetector detector,
                                            HealingProbeSnapshotStore store,
                                            ObjectProvider<HealingControlPlaneClient> controlPlaneClient) {
        HealingProbeService service = new HealingProbeService(diagnostics, properties, poolCollector,
                jvmCollector, detector, store);
        controlPlaneClient.ifAvailable(service::setDecisionDispatcher);
        return service;
    }

    @Bean
    RecoveryCommandVerifier recoveryCommandVerifier(HealingProbeProperties properties) {
        return new RecoveryCommandVerifier(properties.getCommandSigningSecret());
    }

    @Bean
    @ConditionalOnBean(DynamicThreadPoolManager.class)
    RecoveryCommandAdapter recoveryCommandAdapter(DynamicThreadPoolRecoveryControl control,
                                                  HealingProbeProperties properties,
                                                  RecoveryCommandVerifier verifier) {
        return new RecoveryCommandAdapter(control, properties, verifier);
    }

    @Bean
    @ConditionalOnProperty(prefix = "dynamic.thread.pool.healing.control-plane", name = "enabled",
            havingValue = "true", matchIfMissing = false)
    @ConditionalOnBean(RecoveryCommandAdapter.class)
    HealingControlPlaneClient healingControlPlaneClient(HealingProbeProperties properties,
                                                        RecoveryCommandAdapter commandAdapter,
                                                        ObjectProvider<WebClient.Builder> webClientBuilders) {
        return new HealingControlPlaneClient(properties, commandAdapter, webClientBuilders);
    }

    @Bean
    @ConditionalOnBean(RecoveryCommandAdapter.class)
    HealingProbeController healingProbeController(HealingProbeService service,
                                                   HealingProbeSnapshotStore store,
                                                   RecoveryCommandAdapter commandAdapter) {
        return new HealingProbeController(service, store, commandAdapter);
    }

}
