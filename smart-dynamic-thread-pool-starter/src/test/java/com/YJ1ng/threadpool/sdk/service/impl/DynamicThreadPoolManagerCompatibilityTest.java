package com.YJ1ng.threadpool.sdk.service.impl;

import com.YJ1ng.threadpool.sdk.domain.PoolDefinition;
import com.YJ1ng.threadpool.sdk.domain.PoolSnapshot;
import com.YJ1ng.threadpool.sdk.domain.Submission;
import com.YJ1ng.threadpool.sdk.domain.TaskOptions;
import com.YJ1ng.threadpool.sdk.service.DynamicThreadPoolManager;
import com.YJ1ng.threadpool.sdk.service.enums.ManagerState;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DynamicThreadPoolManagerCompatibilityTest {

    @Test
    void preventsCallersFromCompletingTaskResultAsynchronously() {
        TaskResultFuture<String> future = new TaskResultFuture<String>(new CancellationController() {
            @Override
            public boolean cancel(boolean mayInterruptIfRunning, boolean isolate) {
                return false;
            }

            @Override
            public void finishCancellationPublication() {
            }
        });
        AtomicBoolean supplierInvoked = new AtomicBoolean(false);

        assertThrows(UnsupportedOperationException.class,
                () -> future.completeAsync(() -> {
                    supplierInvoked.set(true);
                    return "forged";
                }));
        assertThrows(UnsupportedOperationException.class,
                () -> future.completeAsync(() -> {
                    supplierInvoked.set(true);
                    return "forged";
                }, Runnable::run));

        assertFalse(supplierInvoked.get());
        assertFalse(future.isDone());
        assertTrue(future.completeValueDirect("real"));
        assertEquals("real", future.join());
    }

    @Test
    void preservesAcceptedWhenExecutorThrowsAfterTaskStarted() throws Exception {
        DynamicThreadPoolManagerImpl manager = newManager(null, false);
        PoolRuntime original = null;
        ThreadPoolExecutor throwingExecutor = new RunThenRejectExecutor();
        try {
            manager.start();
            original = replaceWorkerExecutor(manager, throwingExecutor);

            Submission<String> submission = manager.submit("worker", TaskOptions.builder()
                    .taskKey("started-before-execute-failure")
                    .build(), () -> "completed");

            assertTrue(submission.isAccepted());
            assertEquals("completed", submission.getFuture().get(2, TimeUnit.SECONDS));
            assertEquals(1L, manager.pools.get("worker").acceptedTaskCount.get());
        } finally {
            restoreWorkerExecutor(manager, original, throwingExecutor);
            manager.stop();
        }
    }

    @Test
    void rejectsAndRemovesTaskWhenExecutorThrowsBeforeTaskStarts() {
        DynamicThreadPoolManagerImpl manager = newManager(null, false);
        PoolRuntime original = null;
        ThreadPoolExecutor throwingExecutor = new QueueThenRejectExecutor();
        AtomicBoolean taskInvoked = new AtomicBoolean(false);
        try {
            manager.start();
            original = replaceWorkerExecutor(manager, throwingExecutor);

            Submission<String> submission = manager.submit("worker", TaskOptions.builder()
                    .taskKey("queued-before-execute-failure")
                    .build(), () -> {
                taskInvoked.set(true);
                return "unexpected";
            });

            assertEquals(com.YJ1ng.threadpool.sdk.domain.SubmitStatus.BUSY,
                    submission.getStatus());
            assertFalse(taskInvoked.get());
            assertTrue(throwingExecutor.getQueue().isEmpty());
            assertEquals(manager.pools.get("worker").completionCapacity,
                    manager.pools.get("worker").completionPermits.availablePermits());
        } finally {
            restoreWorkerExecutor(manager, original, throwingExecutor);
            manager.stop();
        }
    }

    @Test
    void supportsTomcatStyleLocalThreadsAndRestart() throws Exception {
        DynamicThreadPoolManagerImpl manager = newManager(null, false);

        manager.start();
        assertTrue(manager.isRunning());
        Submission<String> first = manager.submit("worker", TaskOptions.builder()
                .taskKey("first")
                .build(), () -> "ok");
        assertEquals("ok", first.getFuture().get(2, TimeUnit.SECONDS));

        manager.stop();
        assertFalse(manager.isRunning());

        manager.start();
        assertTrue(manager.isRunning());
        Submission<String> second = manager.submit("worker", TaskOptions.builder()
                .taskKey("second")
                .build(), () -> "restarted");
        assertEquals("restarted", second.getFuture().get(2, TimeUnit.SECONDS));
        manager.stop();
    }

    @Test
    void propagatesErrorBeyondFutureTaskAndReplacesWorkerThread() throws Exception {
        CountDownLatch uncaughtError = new CountDownLatch(1);
        AtomicReference<Throwable> uncaughtFailure = new AtomicReference<Throwable>();
        ThreadFactory threadFactory = runnable -> {
            Thread thread = new Thread(runnable);
            thread.setUncaughtExceptionHandler((failedThread, failure) -> {
                uncaughtFailure.set(failure);
                uncaughtError.countDown();
            });
            return thread;
        };
        DynamicThreadPoolManagerImpl manager = new DynamicThreadPoolManagerImpl(
                Collections.singletonList(new PoolDefinition(
                        "worker", 1, 1, 2, 1, 0, false, "error-worker-")),
                3000L,
                1,
                threadFactory);
        AtomicReference<String> failedWorkerName = new AtomicReference<String>();
        WorkerPoisonError poison = new WorkerPoisonError("retire worker");
        try {
            manager.start();
            Submission<Void> failed = manager.submit("worker", TaskOptions.builder()
                    .taskKey("fatal-error")
                    .build(), () -> {
                failedWorkerName.set(Thread.currentThread().getName());
                throw poison;
            });

            ExecutionException publishedFailure = assertThrows(ExecutionException.class,
                    () -> failed.getFuture().get(2, TimeUnit.SECONDS));
            assertSame(poison, publishedFailure.getCause());
            assertTrue(uncaughtError.await(2, TimeUnit.SECONDS));
            assertSame(poison, uncaughtFailure.get());

            Submission<String> replacement = manager.submit("worker", TaskOptions.builder()
                    .taskKey("replacement-worker")
                    .build(), () -> Thread.currentThread().getName());
            assertNotEquals(failedWorkerName.get(),
                    replacement.getFuture().get(2, TimeUnit.SECONDS));
        } finally {
            manager.stop();
        }
    }

    @Test
    void doesNotShutdownContainerOwnedRecoveryScheduler() throws Exception {
        ScheduledThreadPoolExecutor managedScheduler = new ScheduledThreadPoolExecutor(1);
        DynamicThreadPoolManagerImpl manager = newManager(managedScheduler, true);
        try {
            manager.start();
            assertTrue(managedScheduler.getQueue().size() >= 1);
            manager.stop();
            assertFalse(managedScheduler.isShutdown());
        } finally {
            managedScheduler.shutdownNow();
        }
    }

    @Test
    void usesContainerThreadFactoryWithoutOwningContainerScheduler() throws Exception {
        AtomicInteger createdThreads = new AtomicInteger();
        ThreadFactory containerThreadFactory = runnable -> {
            createdThreads.incrementAndGet();
            return new Thread(runnable);
        };
        ScheduledThreadPoolExecutor managedScheduler =
                new ScheduledThreadPoolExecutor(1, containerThreadFactory);
        DynamicThreadPoolManagerImpl manager = new DynamicThreadPoolManagerImpl(
                Collections.singletonList(new PoolDefinition(
                        "worker", 1, 1, 2, 1, 0, false, "container-worker-")),
                3000L,
                1,
                containerThreadFactory,
                managedScheduler,
                true);
        try {
            manager.start();
            Submission<String> submission = manager.submit("worker", TaskOptions.builder()
                    .taskKey("managed-thread-factory")
                    .build(), () -> Thread.currentThread().getName());

            assertTrue(submission.getFuture().get(2, TimeUnit.SECONDS)
                    .startsWith("container-worker-"));
            assertTrue(createdThreads.get() > 0);
            manager.stop();
            assertFalse(managedScheduler.isShutdown());
        } finally {
            manager.stop();
            managedScheduler.shutdownNow();
        }
    }

    @Test
    void preservesDuplicateTimeoutCancellationAndDynamicUpdate() throws Exception {
        DynamicThreadPoolManagerImpl manager = newManager(null, false);
        CountDownLatch started = new CountDownLatch(1);
        try {
            manager.start();
            Submission<String> running = manager.submit("worker", TaskOptions.builder()
                    .taskKey("same")
                    .timeoutMillis(0)
                    .build(), () -> {
                started.countDown();
                Thread.sleep(5000L);
                return "late";
            });
            assertTrue(started.await(2, TimeUnit.SECONDS));

            Submission<String> duplicate = manager.submit("worker", TaskOptions.builder()
                    .taskKey("same")
                    .build(), () -> "duplicate");
            assertEquals(com.YJ1ng.threadpool.sdk.domain.SubmitStatus.DUPLICATE, duplicate.getStatus());
            assertTrue(running.cancel(true));
            assertThrows(CancellationException.class,
                    () -> running.getFuture().get(2, TimeUnit.SECONDS));

            Submission<String> timed = manager.submit("worker", TaskOptions.builder()
                    .taskKey("timeout")
                    .timeoutMillis(50)
                    .build(), () -> {
                Thread.sleep(5000L);
                return "late";
            });
            assertNotNull(timed.getFuture());
            ExecutionException failure = org.junit.jupiter.api.Assertions.assertThrows(
                    ExecutionException.class,
                    () -> timed.getFuture().get(2, TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof TimeoutException);

            manager.updatePoolConfig("worker", 2, 3, 5, 1000L);
            PoolSnapshot snapshot = manager.getSnapshot("worker");
            assertEquals(2, snapshot.getCorePoolSize());
            assertEquals(3, snapshot.getMaximumPoolSize());
            assertEquals(5, snapshot.getQueueCapacity());
        } finally {
            manager.stop();
        }
    }

    @Test
    void derivesCompletionCapacityFromConfiguredInFlightCapacity() throws Exception {
        DynamicThreadPoolManagerImpl manager = new DynamicThreadPoolManagerImpl(
                Collections.singletonList(new PoolDefinition(
                        "worker", 1, 1, 128, 1, 0, false, "capacity-worker-")),
                3000L,
                1,
                null);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch firstTaskStarted = new CountDownLatch(1);
        List<Submission<Void>> accepted = new ArrayList<Submission<Void>>();
        TaskOptions options = TaskOptions.builder().timeoutMillis(0).build();
        try {
            manager.start();
            assertEquals(129, manager.getSnapshot("worker").getCompletionCapacity());
            for (int i = 0; i < 129; i++) {
                final int taskIndex = i;
                Submission<Void> submission = manager.submit("worker", options, () -> {
                    if (taskIndex == 0) {
                        firstTaskStarted.countDown();
                    }
                    release.await();
                    return null;
                });
                assertTrue(submission.isAccepted(), "unexpected rejection at task " + i);
                accepted.add(submission);
                if (i == 0) {
                    assertTrue(firstTaskStarted.await(2, TimeUnit.SECONDS));
                }
            }

            Submission<Void> overflow = manager.submit("worker", options, () -> null);
            assertEquals(com.YJ1ng.threadpool.sdk.domain.SubmitStatus.BUSY,
                    overflow.getStatus());

            release.countDown();
            for (Submission<Void> submission : accepted) {
                submission.getFuture().get(3, TimeUnit.SECONDS);
            }
        } finally {
            release.countDown();
            manager.stop();
        }
    }

    @Test
    void shutdownWaitsForSubmissionAlreadyInsideExecutorHandoff() throws Exception {
        DynamicThreadPoolManagerImpl manager = newManager(null, false);
        BlockingExecuteExecutor blockingExecutor = new BlockingExecuteExecutor();
        PoolRuntime original = null;
        AtomicReference<Submission<String>> submission = new AtomicReference<Submission<String>>();
        CountDownLatch stopped = new CountDownLatch(1);
        Thread submitter = null;
        Thread stopper = null;
        try {
            manager.start();
            original = replaceWorkerExecutor(manager, blockingExecutor);
            submitter = new Thread(() -> submission.set(manager.submit(
                    "worker", TaskOptions.builder().timeoutMillis(0).build(), () -> "done")));
            submitter.start();
            assertTrue(blockingExecutor.executeEntered.await(2, TimeUnit.SECONDS));

            stopper = new Thread(() -> {
                manager.stop();
                stopped.countDown();
            });
            stopper.start();
            long stateDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (manager.state.get() != ManagerState.SHUTTING_DOWN
                    && System.nanoTime() < stateDeadline) {
                Thread.yield();
            }
            assertEquals(ManagerState.SHUTTING_DOWN, manager.state.get());
            assertFalse(stopped.await(100, TimeUnit.MILLISECONDS));

            blockingExecutor.releaseExecute.countDown();
            assertTrue(stopped.await(3, TimeUnit.SECONDS));
            submitter.join(3000L);
            stopper.join(3000L);
            assertEquals(0, manager.activeSubmissions.get());
            assertNotNull(submission.get());
            assertTrue(submission.get().isAccepted());
        } finally {
            blockingExecutor.releaseExecute.countDown();
            if (submitter != null) {
                submitter.join(3000L);
            }
            if (stopper != null) {
                stopper.join(3000L);
            }
            manager.stop();
            blockingExecutor.shutdownNow();
            if (original != null) {
                original.executor.shutdownNow();
            }
        }
    }

    @Test
    void abandonsQueuedCompletionDuringForcedShutdownAndReleasesPermit() throws Exception {
        DynamicThreadPoolManagerImpl manager = new DynamicThreadPoolManagerImpl(
                Collections.singletonList(new PoolDefinition(
                        "worker", 1, 1, 63, 1, 0, false, "test-worker-")),
                0L,
                1,
                null);
        CountDownLatch callbacksEntered = new CountDownLatch(4);
        CountDownLatch releaseCallbacks = new CountDownLatch(1);
        Submission<String>[] submissions = new Submission[5];
        try {
            manager.start();
            for (int i = 0; i < submissions.length; i++) {
                final int index = i;
                submissions[i] = manager.submit("worker", TaskOptions.builder()
                        .taskKey("completion-" + i)
                        .build(), () -> "value-" + index);
                submissions[i].getFuture().thenRun(() -> {
                    callbacksEntered.countDown();
                    try {
                        releaseCallbacks.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            assertTrue(callbacksEntered.await(2, TimeUnit.SECONDS));
            List<Runnable> dropped = manager.core.completionExecutor.shutdownNow();
            manager.publisher.abandonDroppedCompletions(dropped);
            manager.stop();

            Submission<String> abandoned = null;
            for (Submission<String> submission : submissions) {
                if (submission.isAbandoned()) {
                    abandoned = submission;
                    break;
                }
            }
            assertNotNull(abandoned);
            assertTrue(manager.getCompletionSnapshot().getAbandonedCount() >= 1L);
            assertTrue(abandoned.getFuture().isDone());
            assertTrue(abandoned.getFuture().isCancelled());
            releaseCallbacks.countDown();
            assertTrue(abandoned.cancel(false));
            assertTrue(abandoned.getFuture().isCancelled());
        } finally {
            releaseCallbacks.countDown();
            manager.stop();
        }
    }

    private static DynamicThreadPoolManagerImpl newManager(
            ScheduledExecutorService recoveryScheduler,
            boolean managed) {
        return new DynamicThreadPoolManagerImpl(
                Collections.singletonList(new PoolDefinition(
                        "worker", 1, 1, 2, 1, 0, false, "test-worker-")),
                3000L,
                1,
                null,
                recoveryScheduler,
                managed);
    }

    private static PoolRuntime replaceWorkerExecutor(DynamicThreadPoolManagerImpl manager,
                                                     ThreadPoolExecutor executor) {
        PoolRuntime original = manager.pools.get("worker");
        ExecutorRecovery recovery = new ExecutorRecovery("test-worker");
        recovery.attach(executor);
        PoolRuntime replacement = new PoolRuntime("worker", original.defaultTimeoutMillis,
                executor, recovery, original.completionCapacity);
        manager.pools = Collections.singletonMap("worker", replacement);
        return original;
    }

    private static void restoreWorkerExecutor(DynamicThreadPoolManagerImpl manager,
                                              PoolRuntime original,
                                              ThreadPoolExecutor replacement) {
        replacement.shutdownNow();
        if (original != null) {
            manager.pools = Collections.singletonMap("worker", original);
        }
    }

    private static class RunThenRejectExecutor extends ThreadPoolExecutor {
        private RunThenRejectExecutor() {
            super(1, 1, 1L, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>());
        }

        @Override
        public void execute(Runnable command) {
            command.run();
            throw new RejectedExecutionException("simulated failure after task start");
        }
    }

    private static class QueueThenRejectExecutor extends ThreadPoolExecutor {
        private QueueThenRejectExecutor() {
            super(1, 1, 1L, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>());
        }

        @Override
        public void execute(Runnable command) {
            getQueue().add(command);
            throw new RejectedExecutionException("simulated failure after enqueue");
        }
    }

    private static class BlockingExecuteExecutor extends ThreadPoolExecutor {
        private final CountDownLatch executeEntered = new CountDownLatch(1);
        private final CountDownLatch releaseExecute = new CountDownLatch(1);

        private BlockingExecuteExecutor() {
            super(1, 1, 1L, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>());
        }

        @Override
        public void execute(Runnable command) {
            executeEntered.countDown();
            try {
                releaseExecute.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RejectedExecutionException("interrupted while blocking execute", e);
            }
            super.execute(command);
        }
    }

    private static final class WorkerPoisonError extends Error {
        private WorkerPoisonError(String message) {
            super(message);
        }
    }
}
