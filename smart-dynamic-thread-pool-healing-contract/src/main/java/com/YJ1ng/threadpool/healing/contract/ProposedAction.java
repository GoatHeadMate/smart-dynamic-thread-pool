package com.YJ1ng.threadpool.healing.contract;

import java.util.LinkedHashMap;
import java.util.Map;

/** AgentScope 只能填写候选动作，真正执行前还要过策略引擎。 */
public class ProposedAction {
    private RecoveryActionType action;
    private String poolName;
    private String taskKeyHash;
    private Map<String, String> parameters = new LinkedHashMap<>();
    private String rationale;
    private String expectedEffect;
    private String risk;

    public ProposedAction() {
    }

    public RecoveryActionType getAction() {
        return action;
    }

    public void setAction(RecoveryActionType action) {
        this.action = action;
    }

    public String getPoolName() {
        return poolName;
    }

    public void setPoolName(String poolName) {
        this.poolName = poolName;
    }

    public String getTaskKeyHash() {
        return taskKeyHash;
    }

    public void setTaskKeyHash(String taskKeyHash) {
        this.taskKeyHash = taskKeyHash;
    }

    public Map<String, String> getParameters() {
        return parameters;
    }

    public void setParameters(Map<String, String> parameters) {
        this.parameters = parameters == null ? new LinkedHashMap<>() : new LinkedHashMap<>(parameters);
    }

    public String getRationale() {
        return rationale;
    }

    public void setRationale(String rationale) {
        this.rationale = rationale;
    }

    public String getExpectedEffect() {
        return expectedEffect;
    }

    public void setExpectedEffect(String expectedEffect) {
        this.expectedEffect = expectedEffect;
    }

    public String getRisk() {
        return risk;
    }

    public void setRisk(String risk) {
        this.risk = risk;
    }
}
