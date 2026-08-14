package com.YJ1ng.threadpool.healing.probe.control;

import com.YJ1ng.threadpool.healing.contract.EvidenceBundle;
import com.YJ1ng.threadpool.healing.contract.RecoveryCommand;
import com.YJ1ng.threadpool.healing.contract.RecoveryDecision;
import com.YJ1ng.threadpool.healing.probe.HealingProbeService;
import com.YJ1ng.threadpool.healing.probe.adapter.RecoveryCommandAdapter;
import com.YJ1ng.threadpool.healing.probe.config.HealingProbeProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * 业务探针到独立控制面的最小异步传输适配器。
 * 诊断请求在 WebClient 链上执行，恢复命令仍回到本地已验签的适配器执行。
 */
public final class HealingControlPlaneClient
        implements HealingProbeService.RecoveryDecisionDispatcher {

    private static final Logger LOGGER = LoggerFactory.getLogger(HealingControlPlaneClient.class);

    private final WebClient client;
    private final RecoveryCommandAdapter commandAdapter;
    private final Duration requestTimeout;

    public HealingControlPlaneClient(HealingProbeProperties properties,
                                     RecoveryCommandAdapter commandAdapter,
                                     ObjectProvider<WebClient.Builder> webClientBuilders) {
        HealingProbeProperties.ControlPlaneProperties controlPlane = properties.getControlPlane();
        String endpoint = Objects.requireNonNull(controlPlane.getEndpoint(),
                "control-plane endpoint must be configured when enabled");
        String normalized = endpoint.endsWith("/")
                ? endpoint.substring(0, endpoint.length() - 1) : endpoint;
        WebClient.Builder webClientBuilder = webClientBuilders.getIfAvailable(WebClient::builder);
        this.client = webClientBuilder.baseUrl(normalized).build();
        this.commandAdapter = commandAdapter;
        this.requestTimeout = boundedTimeout(controlPlane.getRequestTimeout());
    }

    @Override
    public void dispatch(EvidenceBundle evidence, Consumer<RecoveryDecision> callback) {
        client.post()
                .uri("/internal/thread-pool-healing/decide")
                .bodyValue(evidence)
                .retrieve()
                .bodyToMono(RecoveryDecision.class)
                .timeout(requestTimeout)
                .subscribe(callback,
                        failure -> LOGGER.warn("healing control-plane decision failed: {}",
                                failure.toString()));
    }

    @Override
    public void execute(RecoveryCommand command) {
        // The command is signed by the control plane and re-verified before this method is called.
        Mono.fromSupplier(() -> commandAdapter.execute(command))
                .subscribe(result -> LOGGER.info(
                                "healing recovery command completed: commandId={}, status={}, reason={}",
                                result.commandId(), result.status(), result.reasonCode()),
                        failure -> LOGGER.error("healing recovery command failed", failure));
    }

    private static Duration boundedTimeout(Duration timeout) {
        if (timeout == null || timeout.compareTo(Duration.ZERO) <= 0) {
            return Duration.ofSeconds(20);
        }
        return timeout.compareTo(Duration.ofMinutes(1)) > 0
                ? Duration.ofMinutes(1) : timeout;
    }
}
