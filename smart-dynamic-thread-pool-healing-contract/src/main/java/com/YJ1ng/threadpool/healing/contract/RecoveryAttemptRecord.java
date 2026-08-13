package com.YJ1ng.threadpool.healing.contract;

import java.time.Instant;

public record RecoveryAttemptRecord(
        String commandId,
        String incidentId,
        RecoveryActionType action,
        CommandStatus status,
        Instant attemptedAt,
        String reason) {
}
