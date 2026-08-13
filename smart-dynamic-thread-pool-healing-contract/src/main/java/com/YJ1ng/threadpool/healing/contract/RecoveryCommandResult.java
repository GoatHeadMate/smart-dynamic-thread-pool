package com.YJ1ng.threadpool.healing.contract;

import java.time.Instant;

public record RecoveryCommandResult(
        String commandId,
        CommandStatus status,
        String reasonCode,
        String message,
        long configVersionBefore,
        long configVersionAfter,
        Instant completedAt) {
}
