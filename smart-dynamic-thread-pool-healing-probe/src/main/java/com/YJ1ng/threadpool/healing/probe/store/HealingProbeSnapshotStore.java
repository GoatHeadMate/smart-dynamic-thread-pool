package com.YJ1ng.threadpool.healing.probe.store;

import com.YJ1ng.threadpool.healing.contract.Incident;
import com.YJ1ng.threadpool.healing.contract.ProbeSnapshot;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicReference;

/** 探针的有界内存状态；生产环境可再接入持久化事件日志。 */
public final class HealingProbeSnapshotStore {

    private final int retainedIncidents;
    private final AtomicReference<ProbeSnapshot> latest = new AtomicReference<>();
    private final Deque<Incident> incidents = new ArrayDeque<>();
    private final ConcurrentMap<String, Integer> recoveryAttempts = new ConcurrentHashMap<>();

    public HealingProbeSnapshotStore(int retainedIncidents) {
        this.retainedIncidents = Math.max(1, Math.min(retainedIncidents, 10_000));
    }

    public void publish(ProbeSnapshot snapshot) {
        latest.set(snapshot);
        synchronized (incidents) {
            for (Incident incident : snapshot.incidents()) {
                incidents.addLast(incident);
            }
            while (incidents.size() > retainedIncidents) {
                incidents.removeFirst();
            }
        }
    }

    public ProbeSnapshot latest() {
        return latest.get();
    }

    public List<Incident> incidents() {
        synchronized (incidents) {
            return List.copyOf(new ArrayList<>(incidents));
        }
    }

    public Incident findIncident(String incidentId) {
        if (incidentId == null) {
            return null;
        }
        synchronized (incidents) {
            for (Incident incident : incidents) {
                if (incidentId.equals(incident.incidentId())) {
                    return incident;
                }
            }
        }
        return null;
    }

    public int recoveryAttempts(String fingerprint) {
        return fingerprint == null ? 0 : recoveryAttempts.getOrDefault(fingerprint, 0);
    }

    public int recordRecoveryAttempt(String fingerprint) {
        if (fingerprint == null) {
            return 0;
        }
        return recoveryAttempts.compute(fingerprint, (ignored, current) ->
                Math.min(100, current == null ? 1 : current + 1));
    }
}
