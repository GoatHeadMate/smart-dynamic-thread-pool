package com.YJ1ng.threadpool.sdk.service.impl;

import com.YJ1ng.threadpool.sdk.domain.PoolDefinition;
import com.YJ1ng.threadpool.sdk.domain.Submission;
import com.YJ1ng.threadpool.sdk.domain.TaskOptions;
import com.YJ1ng.threadpool.sdk.domain.TaskPriority;
import com.YJ1ng.threadpool.sdk.service.RecoveryAction;
import com.YJ1ng.threadpool.sdk.service.RecoveryActionRequest;
import com.YJ1ng.threadpool.sdk.service.RecoveryActionResult;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class HealingControlCompatibilityTest {

    @Test
    void shedsLowPriorityTasksAndKeepsDiagnosticsRedacted() throws Exception {
        DynamicThreadPoolManagerImpl manager = new DynamicThreadPoolManagerImpl(
                Collections.singletonList(new PoolDefinition(
                        "worker", 1, 1, 2, 1, 0, false, "healing-test-worker-")),
                3000L, 1, null);
        CountDownLatch release = new CountDownLatch(1);
        try {
            manager.start();
            RecoveryActionResult mode = manager.executeRecoveryAction(
                    RecoveryActionRequest.builder(RecoveryAction.SET_ADMISSION_SHED_LOW_PRIORITY)
                            .commandId("command-admission-1")
                            .poolName("worker")
                            .build());
            assertThat(mode.status()).isEqualTo(RecoveryActionResult.ActionStatus.APPLIED);

            Submission<String> low = manager.submit("worker", TaskOptions.builder()
                    .taskKey("sensitive-business-key")
                    .priority(TaskPriority.LOW)
                    .build(), () -> "low");
            assertThat(low.isAccepted()).isFalse();

            Submission<String> normal = manager.submit("worker", TaskOptions.builder()
                    .taskKey("sensitive-business-key")
                    .taskType("demo")
                    .idempotent(true)
                    .safeToInterruptWhenRunning(true)
                    .build(), () -> {
                release.await(2, TimeUnit.SECONDS);
                return "normal";
            });
            assertThat(normal.isAccepted()).isTrue();
            assertThat(manager.getRunningTaskSnapshots("worker", 10)).anySatisfy(task -> {
                assertThat(task.taskKeyHash()).isNotEqualTo("sensitive-business-key");
                assertThat(task.taskKeyHash()).hasSize(64);
            });
            release.countDown();
            assertThat(normal.getFuture().get(2, TimeUnit.SECONDS)).isEqualTo("normal");
        } finally {
            release.countDown();
            manager.stop();
        }
    }

    @Test
    void recoveryCommandsAreIdempotentAndVersionAware() {
        DynamicThreadPoolManagerImpl manager = new DynamicThreadPoolManagerImpl(
                Collections.singletonList(new PoolDefinition(
                        "worker", 1, 1, 2, 1, 0, false, "healing-test-worker-")),
                3000L, 1, null);
        try {
            manager.start();
            long version = manager.getHealingPoolSnapshot("worker").getConfigVersion();
            RecoveryActionRequest request = RecoveryActionRequest
                    .builder(RecoveryAction.SET_ADMISSION_PAUSED)
                    .commandId("command-version-1")
                    .poolName("worker")
                    .expectedConfigVersion(version)
                    .build();
            RecoveryActionResult first = manager.executeRecoveryAction(request);
            RecoveryActionResult duplicate = manager.executeRecoveryAction(request);

            assertThat(first.status()).isEqualTo(RecoveryActionResult.ActionStatus.APPLIED);
            assertThat(duplicate).isEqualTo(first);
            assertThat(manager.getHealingPoolSnapshot("worker").getConfigVersion())
                    .isGreaterThan(version);

            RecoveryActionResult stale = manager.executeRecoveryAction(
                    RecoveryActionRequest.builder(RecoveryAction.SET_ADMISSION_NORMAL)
                            .commandId("command-version-2")
                            .poolName("worker")
                            .expectedConfigVersion(version)
                            .build());
            assertThat(stale.status()).isEqualTo(RecoveryActionResult.ActionStatus.STALE);
        } finally {
            manager.stop();
        }
    }
}
