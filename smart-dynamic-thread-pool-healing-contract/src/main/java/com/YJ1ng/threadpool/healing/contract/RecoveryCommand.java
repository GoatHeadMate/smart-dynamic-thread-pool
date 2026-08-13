package com.YJ1ng.threadpool.healing.contract;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 控制面签名后发送给业务探针的有限动作命令。 */
public class RecoveryCommand {
    private String commandId;
    private String incidentId;
    private String application;
    private String instanceId;
    private String poolName;
    private RecoveryActionType action;
    private Map<String, String> parameters = new LinkedHashMap<>();
    private long expectedConfigVersion;
    private Instant issuedAt;
    private Instant expiresAt;
    private String policyDecisionId;
    private String signature;

    public RecoveryCommand() {
    }

    public String getCommandId() { return commandId; }
    public void setCommandId(String commandId) { this.commandId = commandId; }
    public String getIncidentId() { return incidentId; }
    public void setIncidentId(String incidentId) { this.incidentId = incidentId; }
    public String getApplication() { return application; }
    public void setApplication(String application) { this.application = application; }
    public String getInstanceId() { return instanceId; }
    public void setInstanceId(String instanceId) { this.instanceId = instanceId; }
    public String getPoolName() { return poolName; }
    public void setPoolName(String poolName) { this.poolName = poolName; }
    public RecoveryActionType getAction() { return action; }
    public void setAction(RecoveryActionType action) { this.action = action; }
    public Map<String, String> getParameters() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(parameters));
    }
    public void setParameters(Map<String, String> parameters) {
        this.parameters = parameters == null ? new LinkedHashMap<>() : new LinkedHashMap<>(parameters);
    }
    public long getExpectedConfigVersion() { return expectedConfigVersion; }
    public void setExpectedConfigVersion(long expectedConfigVersion) { this.expectedConfigVersion = expectedConfigVersion; }
    public Instant getIssuedAt() { return issuedAt; }
    public void setIssuedAt(Instant issuedAt) { this.issuedAt = issuedAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
    public String getPolicyDecisionId() { return policyDecisionId; }
    public void setPolicyDecisionId(String policyDecisionId) { this.policyDecisionId = policyDecisionId; }
    public String getSignature() { return signature; }
    public void setSignature(String signature) { this.signature = signature; }
}
