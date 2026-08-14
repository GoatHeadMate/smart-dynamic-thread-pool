package com.YJ1ng.threadpool.healing.agent.config;

import com.YJ1ng.threadpool.healing.contract.HealingMode;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** AgentScope 2.0 诊断服务配置；默认关闭模型调用，便于先以确定性规则运行。 */
@ConfigurationProperties(prefix = "dynamic.thread.pool.healing.agent")
public class HealingAgentProperties {

    private boolean enabled;
    private HealingMode mode = HealingMode.OBSERVE;
    private String model = "dashscope:qwen-plus";
    private int maxIters = 4;
    private Duration timeout = Duration.ofSeconds(15);
    private Duration modelTimeout = Duration.ofSeconds(8);
    private Duration toolTimeout = Duration.ofSeconds(1);
    private int modelMaxAttempts = 1;
    private int toolMaxAttempts = 1;
    private int maxConcurrentCalls = 4;
    private Duration bulkheadWait = Duration.ofMillis(200);
    private int maxModelCalls = 4;
    private int maxToolCalls = 8;
    private int maxEvidenceItems = 100;
    private Duration evidenceTtl = Duration.ofMinutes(10);
    private String commandSigningSecret;
    private Duration commandExpiration = Duration.ofSeconds(30);
    private int minimumConfidence = 80;
    private int maxAutomaticRecoveryAttempts = 3;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public HealingMode getMode() {
        return mode;
    }

    public void setMode(HealingMode mode) {
        this.mode = mode == null ? HealingMode.OBSERVE : mode;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public int getMaxIters() {
        return maxIters;
    }

    public void setMaxIters(int maxIters) {
        this.maxIters = maxIters;
    }

    public Duration getTimeout() {
        return timeout;
    }

    public void setTimeout(Duration timeout) {
        this.timeout = timeout;
    }

    public Duration getModelTimeout() {
        return modelTimeout;
    }

    public void setModelTimeout(Duration modelTimeout) {
        this.modelTimeout = modelTimeout;
    }

    public Duration getToolTimeout() {
        return toolTimeout;
    }

    public void setToolTimeout(Duration toolTimeout) {
        this.toolTimeout = toolTimeout;
    }

    public int getModelMaxAttempts() {
        return modelMaxAttempts;
    }

    public void setModelMaxAttempts(int modelMaxAttempts) {
        this.modelMaxAttempts = modelMaxAttempts;
    }

    public int getToolMaxAttempts() {
        return toolMaxAttempts;
    }

    public void setToolMaxAttempts(int toolMaxAttempts) {
        this.toolMaxAttempts = toolMaxAttempts;
    }

    public int getMaxConcurrentCalls() {
        return maxConcurrentCalls;
    }

    public void setMaxConcurrentCalls(int maxConcurrentCalls) {
        this.maxConcurrentCalls = maxConcurrentCalls;
    }

    public Duration getBulkheadWait() {
        return bulkheadWait;
    }

    public void setBulkheadWait(Duration bulkheadWait) {
        this.bulkheadWait = bulkheadWait;
    }

    public int getMaxModelCalls() {
        return maxModelCalls;
    }

    public void setMaxModelCalls(int maxModelCalls) {
        this.maxModelCalls = maxModelCalls;
    }

    public int getMaxToolCalls() {
        return maxToolCalls;
    }

    public void setMaxToolCalls(int maxToolCalls) {
        this.maxToolCalls = maxToolCalls;
    }

    public int getMaxEvidenceItems() {
        return maxEvidenceItems;
    }

    public void setMaxEvidenceItems(int maxEvidenceItems) {
        this.maxEvidenceItems = maxEvidenceItems;
    }

    public Duration getEvidenceTtl() {
        return evidenceTtl;
    }

    public void setEvidenceTtl(Duration evidenceTtl) {
        this.evidenceTtl = evidenceTtl;
    }

    public String getCommandSigningSecret() {
        return commandSigningSecret;
    }

    public void setCommandSigningSecret(String commandSigningSecret) {
        this.commandSigningSecret = commandSigningSecret;
    }

    public Duration getCommandExpiration() {
        return commandExpiration;
    }

    public void setCommandExpiration(Duration commandExpiration) {
        this.commandExpiration = commandExpiration;
    }

    public int getMinimumConfidence() {
        return minimumConfidence;
    }

    public void setMinimumConfidence(int minimumConfidence) {
        this.minimumConfidence = minimumConfidence;
    }

    public int getMaxAutomaticRecoveryAttempts() {
        return maxAutomaticRecoveryAttempts;
    }

    public void setMaxAutomaticRecoveryAttempts(int maxAutomaticRecoveryAttempts) {
        this.maxAutomaticRecoveryAttempts = maxAutomaticRecoveryAttempts;
    }

    /**
     * Validates the fail-closed runtime limits before an AgentScope instance is built.
     *
     * <p>This is intentionally stricter than silently clamping values: an accidental production
     * configuration that removes the time or concurrency budget must fail at startup.
     */
    public void validate() {
        requirePositive("timeout", timeout);
        requirePositive("modelTimeout", modelTimeout);
        requirePositive("toolTimeout", toolTimeout);
        requirePositive("bulkheadWait", bulkheadWait);
        if (maxIters < 1 || maxIters > 4) {
            throw new IllegalStateException("agent.max-iters must be between 1 and 4");
        }
        if (modelMaxAttempts != 1 || toolMaxAttempts != 1) {
            throw new IllegalStateException("agent model/tool max-attempts must both be 1");
        }
        if (maxConcurrentCalls < 1 || maxConcurrentCalls > 32) {
            throw new IllegalStateException("agent.max-concurrent-calls must be between 1 and 32");
        }
        if (maxModelCalls < 1 || maxModelCalls > 8) {
            throw new IllegalStateException("agent.max-model-calls must be between 1 and 8");
        }
        if (maxToolCalls < 1 || maxToolCalls > 16) {
            throw new IllegalStateException("agent.max-tool-calls must be between 1 and 16");
        }
        if (maxEvidenceItems < 10 || maxEvidenceItems > 1_000) {
            throw new IllegalStateException("agent.max-evidence-items must be between 10 and 1000");
        }
        requirePositive("evidenceTtl", evidenceTtl);
        if (mode == HealingMode.SAFE_AUTO || mode == HealingMode.GUARDED_AUTO) {
            if (commandSigningSecret == null || commandSigningSecret.isBlank()) {
                throw new IllegalStateException(
                        "agent.command-signing-secret is required when automatic execution is enabled");
            }
        }
    }

    private static void requirePositive(String name, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalStateException("agent." + name + " must be positive");
        }
    }
}
