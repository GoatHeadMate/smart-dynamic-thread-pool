package com.YJ1ng.threadpool.sdk.domain;

import java.util.List;

public record DeadlockSnapshot(boolean detected, List<Long> threadIds, String summary) {
    public DeadlockSnapshot {
        threadIds = threadIds == null ? List.of() : List.copyOf(threadIds);
    }

    public static DeadlockSnapshot none() {
        return new DeadlockSnapshot(false, List.of(), "no deadlocked threads detected");
    }
}
