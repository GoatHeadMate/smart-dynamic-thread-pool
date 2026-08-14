package com.YJ1ng.threadpool.healing.probe.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.UUID;

/** 业务 JVM 内探针配置。默认关闭，避免仅引入依赖就打开管理端点。 */
@ConfigurationProperties(prefix = "dynamic.thread.pool.healing")
public class HealingProbeProperties {

    private boolean enabled;
    private String application = "dynamic-thread-pool-app";
    private String instanceId = UUID.randomUUID().toString();
    private Duration sampleInterval = Duration.ofSeconds(5);
    private int maxTasksPerPool = 100;
    private int maxStackDepth = 64;
    private int retainedIncidents = 256;
    private String commandSigningSecret;
    private ControlPlaneProperties controlPlane = new ControlPlaneProperties();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getApplication() {
        return application;
    }

    public void setApplication(String application) {
        this.application = application;
    }

    public String getInstanceId() {
        return instanceId;
    }

    public void setInstanceId(String instanceId) {
        this.instanceId = instanceId;
    }

    public Duration getSampleInterval() {
        return sampleInterval;
    }

    public void setSampleInterval(Duration sampleInterval) {
        this.sampleInterval = sampleInterval;
    }

    public int getMaxTasksPerPool() {
        return maxTasksPerPool;
    }

    public void setMaxTasksPerPool(int maxTasksPerPool) {
        this.maxTasksPerPool = maxTasksPerPool;
    }

    public int getMaxStackDepth() {
        return maxStackDepth;
    }

    public void setMaxStackDepth(int maxStackDepth) {
        this.maxStackDepth = maxStackDepth;
    }

    public int getRetainedIncidents() {
        return retainedIncidents;
    }

    public void setRetainedIncidents(int retainedIncidents) {
        this.retainedIncidents = retainedIncidents;
    }

    public String getCommandSigningSecret() {
        return commandSigningSecret;
    }

    public void setCommandSigningSecret(String commandSigningSecret) {
        this.commandSigningSecret = commandSigningSecret;
    }

    public ControlPlaneProperties getControlPlane() {
        return controlPlane;
    }

    public void setControlPlane(ControlPlaneProperties controlPlane) {
        this.controlPlane = controlPlane == null ? new ControlPlaneProperties() : controlPlane;
    }

    public static class ControlPlaneProperties {
        private boolean enabled;
        private String endpoint;
        /** Must exceed the control-plane Harness whole-call budget plus transport overhead. */
        private Duration requestTimeout = Duration.ofSeconds(20);
        private Duration dispatchCooldown = Duration.ofSeconds(60);
        private boolean autoExecuteCommands;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getEndpoint() {
            return endpoint;
        }

        public void setEndpoint(String endpoint) {
            this.endpoint = endpoint;
        }

        public Duration getRequestTimeout() {
            return requestTimeout;
        }

        public void setRequestTimeout(Duration requestTimeout) {
            this.requestTimeout = requestTimeout;
        }

        public Duration getDispatchCooldown() {
            return dispatchCooldown;
        }

        public void setDispatchCooldown(Duration dispatchCooldown) {
            this.dispatchCooldown = dispatchCooldown;
        }

        public boolean isAutoExecuteCommands() {
            return autoExecuteCommands;
        }

        public void setAutoExecuteCommands(boolean autoExecuteCommands) {
            this.autoExecuteCommands = autoExecuteCommands;
        }
    }
}
