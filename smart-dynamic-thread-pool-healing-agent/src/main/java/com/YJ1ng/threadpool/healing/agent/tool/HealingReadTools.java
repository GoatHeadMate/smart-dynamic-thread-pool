package com.YJ1ng.threadpool.healing.agent.tool;

import com.YJ1ng.threadpool.healing.agent.store.HealingEvidenceStore;
import com.YJ1ng.threadpool.healing.contract.EvidenceBundle;
import com.YJ1ng.threadpool.healing.contract.RecoveryAttemptRecord;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;

import java.util.List;

/** AgentScope 2.0 只读工具。所有工具均标记 readOnly，不能直接执行恢复命令。 */
public final class HealingReadTools {

    private final HealingEvidenceStore store;

    public HealingReadTools(HealingEvidenceStore store) {
        this.store = store;
    }

    @Tool(name = "get_incident_evidence", strict = true, readOnly = true,
            description = "Read the sanitized evidence bundle for an incident. It contains pool samples, JVM health, deadlock and bounded stack summaries.")
    public EvidenceBundle getIncidentEvidence(
            @ToolParam(name = "incident_id", required = true,
                    description = "The incident identifier") String incidentId) {
        return store.get(incidentId);
    }

    @Tool(name = "get_recovery_history", strict = true, readOnly = true,
            description = "Read previously attempted recovery actions for an incident. This is read-only audit data.")
    public List<RecoveryAttemptRecord> getRecoveryHistory(
            @ToolParam(name = "incident_id", required = true,
                    description = "The incident identifier") String incidentId) {
        return store.history(incidentId);
    }
}
