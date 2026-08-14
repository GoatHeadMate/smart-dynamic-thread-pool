package com.YJ1ng.threadpool.healing.agent.tool;

import com.YJ1ng.threadpool.healing.agent.store.HealingEvidenceStore;
import com.YJ1ng.threadpool.healing.agent.runtime.context.HealingCallContext;
import com.YJ1ng.threadpool.healing.contract.EvidenceBundle;
import com.YJ1ng.threadpool.healing.contract.RecoveryAttemptRecord;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.tool.Tool;

import java.util.List;

/** AgentScope 2.0 只读工具。所有工具均标记 readOnly，不能直接执行恢复命令。 */
public final class HealingReadTools {

    private final HealingEvidenceStore store;

    public HealingReadTools(HealingEvidenceStore store) {
        this.store = store;
    }

    @Tool(name = "get_current_incident_evidence", strict = true, readOnly = true,
            description = "Read the bounded sanitized evidence assigned to this diagnosis call. "
                    + "The incident identity is fixed by the runtime context and cannot be supplied by the model.")
    public EvidenceBundle getCurrentIncidentEvidence(RuntimeContext runtimeContext) {
        HealingCallContext callContext = callContext(runtimeContext);
        return callContext == null ? null : store.get(callContext.incidentId());
    }

    @Tool(name = "get_current_recovery_history", strict = true, readOnly = true,
            description = "Read bounded recovery history for the incident assigned to this diagnosis call. "
                    + "This is read-only audit data and the incident identity is fixed by the runtime context.")
    public List<RecoveryAttemptRecord> getCurrentRecoveryHistory(RuntimeContext runtimeContext) {
        HealingCallContext callContext = callContext(runtimeContext);
        return callContext == null ? List.of() : store.history(callContext.incidentId());
    }

    private static HealingCallContext callContext(RuntimeContext runtimeContext) {
        return runtimeContext == null ? null : runtimeContext.get(HealingCallContext.class);
    }
}
