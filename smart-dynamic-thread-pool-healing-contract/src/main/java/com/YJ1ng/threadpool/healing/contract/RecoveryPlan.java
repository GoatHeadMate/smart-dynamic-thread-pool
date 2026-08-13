package com.YJ1ng.threadpool.healing.contract;

import java.util.ArrayList;
import java.util.List;

/** AgentScope 结构化输出 DTO；不包含可执行对象、脚本或任意 HTTP。 */
public class RecoveryPlan {
    private String incidentId;
    private String diagnosisCode;
    private String summary;
    private int confidence;
    private List<ProposedAction> actions = new ArrayList<>();
    private List<String> evidenceReferences = new ArrayList<>();
    private List<String> risks = new ArrayList<>();
    private String escalationReason;

    public RecoveryPlan() {
    }

    public String getIncidentId() {
        return incidentId;
    }

    public void setIncidentId(String incidentId) {
        this.incidentId = incidentId;
    }

    public String getDiagnosisCode() {
        return diagnosisCode;
    }

    public void setDiagnosisCode(String diagnosisCode) {
        this.diagnosisCode = diagnosisCode;
    }

    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = summary;
    }

    public int getConfidence() {
        return confidence;
    }

    public void setConfidence(int confidence) {
        this.confidence = confidence;
    }

    public List<ProposedAction> getActions() {
        return actions;
    }

    public void setActions(List<ProposedAction> actions) {
        this.actions = actions == null ? new ArrayList<>() : new ArrayList<>(actions);
    }

    public List<String> getEvidenceReferences() {
        return evidenceReferences;
    }

    public void setEvidenceReferences(List<String> evidenceReferences) {
        this.evidenceReferences = evidenceReferences == null
                ? new ArrayList<>() : new ArrayList<>(evidenceReferences);
    }

    public List<String> getRisks() {
        return risks;
    }

    public void setRisks(List<String> risks) {
        this.risks = risks == null ? new ArrayList<>() : new ArrayList<>(risks);
    }

    public String getEscalationReason() {
        return escalationReason;
    }

    public void setEscalationReason(String escalationReason) {
        this.escalationReason = escalationReason;
    }
}
