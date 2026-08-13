package com.YJ1ng.threadpool.healing.contract;

import java.util.List;

public record DeadlockReport(boolean detected, List<Long> threadIds, String summary) {
    public DeadlockReport {
        threadIds = threadIds == null ? List.of() : List.copyOf(threadIds);
    }

    public static DeadlockReport none() {
        return new DeadlockReport(false, List.of(), "no deadlocked threads detected");
    }
}
