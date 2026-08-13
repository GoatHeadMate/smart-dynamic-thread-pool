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
    private Duration timeout = Duration.ofSeconds(20);
    private int maxEvidenceItems = 100;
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

    public int getMaxEvidenceItems() {
        return maxEvidenceItems;
    }

    public void setMaxEvidenceItems(int maxEvidenceItems) {
        this.maxEvidenceItems = maxEvidenceItems;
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
}
