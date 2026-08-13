package com.YJ1ng.threadpool.healing.agent.store;

import com.YJ1ng.threadpool.healing.contract.EvidenceBundle;
import com.YJ1ng.threadpool.healing.contract.PolicyDecisionRecord;
import com.YJ1ng.threadpool.healing.contract.RecoveryAttemptRecord;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Agent 只读工具访问的证据缓存；不允许通过工具修改业务状态。 */
public final class HealingEvidenceStore {

    private final Map<String, EvidenceBundle> evidence = new ConcurrentHashMap<>();
    private final Deque<RecoveryAttemptRecord> recoveryHistory = new ArrayDeque<>();
    private final Deque<PolicyDecisionRecord> decisionHistory = new ArrayDeque<>();
    private final int maxItems;

    public HealingEvidenceStore(int maxItems) {
        this.maxItems = Math.max(10, Math.min(maxItems, 1_000));
    }

    public void put(EvidenceBundle bundle) {
        if (bundle != null && bundle.incident() != null && bundle.incident().incidentId() != null) {
            evidence.put(bundle.incident().incidentId(), bundle);
        }
    }

    public EvidenceBundle get(String incidentId) {
        return incidentId == null ? null : evidence.get(incidentId);
    }

    public void record(RecoveryAttemptRecord record) {
        if (record == null) {
            return;
        }
        synchronized (recoveryHistory) {
            recoveryHistory.addLast(record);
            while (recoveryHistory.size() > maxItems) {
                recoveryHistory.removeFirst();
            }
        }
    }

    public List<RecoveryAttemptRecord> history(String incidentId) {
        synchronized (recoveryHistory) {
            List<RecoveryAttemptRecord> result = new ArrayList<>();
            for (RecoveryAttemptRecord record : recoveryHistory) {
                if (incidentId == null || incidentId.equals(record.incidentId())) {
                    result.add(record);
                }
            }
            return List.copyOf(result);
        }
    }

    public void recordDecision(PolicyDecisionRecord record) {
        if (record == null) {
            return;
        }
        synchronized (decisionHistory) {
            decisionHistory.addLast(record);
            while (decisionHistory.size() > maxItems) {
                decisionHistory.removeFirst();
            }
        }
    }

    public List<PolicyDecisionRecord> decisions(String incidentId) {
        synchronized (decisionHistory) {
            List<PolicyDecisionRecord> result = new ArrayList<>();
            for (PolicyDecisionRecord record : decisionHistory) {
                if (incidentId == null || incidentId.equals(record.incidentId())) {
                    result.add(record);
                }
            }
            return List.copyOf(result);
        }
    }
}
