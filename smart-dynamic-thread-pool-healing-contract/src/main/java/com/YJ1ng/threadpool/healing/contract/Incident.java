package com.YJ1ng.threadpool.healing.contract;

import java.time.Instant;

public record Incident(
        String incidentId,
        String fingerprint,
        String application,
        String instanceId,
        String poolName,
        IncidentType type,
        IncidentSeverity severity,
        IncidentStatus status,
        Instant firstSeen,
        Instant lastSeen,
        int consecutiveWindows,
        int recoveryAttempts,
        String evidenceId,
        long version) {
}
