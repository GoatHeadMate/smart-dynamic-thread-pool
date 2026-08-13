package com.YJ1ng.threadpool.sdk.service;

import java.time.Instant;

public record RecoveryActionResult(
        String commandId,
        RecoveryAction action,
        ActionStatus status,
        String reasonCode,
        String message,
        long configVersionBefore,
        long configVersionAfter,
        int affectedCount,
        Instant completedAt) {

    public enum ActionStatus {
        APPLIED,
        NOOP,
        REJECTED,
        STALE,
        FAILED
    }
}
