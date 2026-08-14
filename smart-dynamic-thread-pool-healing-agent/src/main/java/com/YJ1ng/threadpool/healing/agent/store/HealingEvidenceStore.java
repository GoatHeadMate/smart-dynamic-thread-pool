package com.YJ1ng.threadpool.healing.agent.store;

import com.YJ1ng.threadpool.healing.contract.EvidenceBundle;
import com.YJ1ng.threadpool.healing.contract.PolicyDecisionRecord;
import com.YJ1ng.threadpool.healing.contract.RecoveryAttemptRecord;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.time.Duration;
import java.time.Instant;

/** Agent 只读工具访问的证据缓存；不允许通过工具修改业务状态。 */
public final class HealingEvidenceStore {

    private final Map<String, EvidenceEntry> evidence = new LinkedHashMap<>();
    private final Deque<RecoveryAttemptRecord> recoveryHistory = new ArrayDeque<>();
    private final Deque<PolicyDecisionRecord> decisionHistory = new ArrayDeque<>();
    private final int maxItems;
    private final Duration evidenceTtl;
    private final Object evidenceLock = new Object();

    public HealingEvidenceStore(int maxItems) {
        this(maxItems, Duration.ofMinutes(10));
    }

    public HealingEvidenceStore(int maxItems, Duration evidenceTtl) {
        this.maxItems = Math.max(10, Math.min(maxItems, 1_000));
        this.evidenceTtl = evidenceTtl == null || evidenceTtl.isNegative() || evidenceTtl.isZero()
                ? Duration.ofMinutes(10) : evidenceTtl;
    }

    public void put(EvidenceBundle bundle) {
        if (bundle != null && bundle.incident() != null && bundle.incident().incidentId() != null) {
            Instant now = Instant.now();
            synchronized (evidenceLock) {
                purgeExpired(now);
                String incidentId = bundle.incident().incidentId();
                evidence.remove(incidentId);
                while (evidence.size() >= maxItems) {
                    Iterator<String> keys = evidence.keySet().iterator();
                    if (!keys.hasNext()) {
                        break;
                    }
                    keys.next();
                    keys.remove();
                }
                evidence.put(incidentId, new EvidenceEntry(bundle, now.plus(evidenceTtl)));
            }
        }
    }

    public EvidenceBundle get(String incidentId) {
        if (incidentId == null) {
            return null;
        }
        synchronized (evidenceLock) {
            Instant now = Instant.now();
            purgeExpired(now);
            EvidenceEntry entry = evidence.get(incidentId);
            return entry == null ? null : entry.bundle();
        }
    }

    public int evidenceSize() {
        synchronized (evidenceLock) {
            purgeExpired(Instant.now());
            return evidence.size();
        }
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

    private void purgeExpired(Instant now) {
        Iterator<Map.Entry<String, EvidenceEntry>> entries = evidence.entrySet().iterator();
        while (entries.hasNext()) {
            if (!now.isBefore(entries.next().getValue().expiresAt())) {
                entries.remove();
            }
        }
    }

    private record EvidenceEntry(EvidenceBundle bundle, Instant expiresAt) {
    }
}
