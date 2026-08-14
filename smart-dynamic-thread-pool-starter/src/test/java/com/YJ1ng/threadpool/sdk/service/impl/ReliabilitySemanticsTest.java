package com.YJ1ng.threadpool.sdk.service.impl;

import com.YJ1ng.threadpool.sdk.common.queue.ResizableQueueImplementation;
import com.YJ1ng.threadpool.sdk.domain.PoolDefinition;
import com.YJ1ng.threadpool.sdk.domain.ResultPublicationAbandonedException;
import com.YJ1ng.threadpool.sdk.domain.Submission;
import com.YJ1ng.threadpool.sdk.domain.TaskOptions;
import com.YJ1ng.threadpool.sdk.domain.TaskRelationshipPolicy;
import com.YJ1ng.threadpool.sdk.service.enums.ManagerState;
import com.YJ1ng.threadpool.sdk.service.impl.container.ManagedThreadShutdownProbe;
import com.YJ1ng.threadpool.sdk.service.impl.scheduler.ErrorCapturingScheduledCommand;
import com.YJ1ng.threadpool.sdk.service.impl.scheduler.ErrorPropagatingScheduledThreadPoolExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReliabilitySemanticsTest {

    @AfterEach
    void resetManagedShutdownStubs() {
        jakarta.enterprise.concurrent.ManagedExecutors.shutdown = false;
        javax.enterprise.concurrent.ManagedExecutors.shutdown = false;
    }

    @Test
    void abandonedFutureImmediatelyReachesCancellationTerminalState() {
        TaskResultFuture<String> future = new TaskResultFuture<String>(null);

        assertTrue(future.tryCompleteAbandoned("completion infrastructure stopped", null));
        assertTrue(future.isDone());
        assertTrue(future.isCancelled());
        assertTrue(future.isAbandoned());
        CancellationException failure = assertThrows(CancellationException.class, future::join);
        assertTrue(failure instanceof ResultPublicationAbandonedException);
        assertFalse(future.tryCompleteAbandoned("second publisher", null));
    }

    @Test
    void scheduledErrorEscapesFutureAndRetiresSchedulerThread() throws Exception {
        CountDownLatch uncaught = new CountDownLatch(1);
        AtomicReference<Throwable> uncaughtFailure = new AtomicReference<Throwable>();
        AtomicInteger sequence = new AtomicInteger();
        ErrorPropagatingScheduledThreadPoolExecutor scheduler =
                new ErrorPropagatingScheduledThreadPoolExecutor(1, runnable -> {
                    Thread thread = new Thread(runnable, "scheduled-error-" + sequence.incrementAndGet());
                    thread.setUncaughtExceptionHandler((failedThread, failure) -> {
                        uncaughtFailure.set(failure);
                        uncaught.countDown();
                    });
                    return thread;
                });
        SchedulerPoisonError poison = new SchedulerPoisonError("retire scheduler thread");
        try {
            ScheduledFuture<?> failed = scheduler.scheduleWithFixedDelay(
                    new ErrorCapturingScheduledCommand(() -> { throw poison; }),
                    0L, 1L, TimeUnit.SECONDS);
            assertTrue(uncaught.await(2, TimeUnit.SECONDS));
            assertSame(poison, uncaughtFailure.get());
            assertTrue(failed.isDone());

            String replacement = scheduler.schedule(
                    () -> Thread.currentThread().getName(), 0L, TimeUnit.MILLISECONDS)
                    .get(2, TimeUnit.SECONDS);
            assertNotEquals("scheduled-error-1", replacement);
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    void springStopIsAsynchronousAndCallbackWaitsForTrueTermination() throws Exception {
        DynamicThreadPoolManagerImpl manager = manager(3000L, 30000L,
                TaskRelationshipPolicy.disabled(), workerPool());
        CountDownLatch taskStarted = new CountDownLatch(1);
        CountDownLatch releaseTask = new CountDownLatch(1);
        CountDownLatch callback = new CountDownLatch(1);
        try {
            manager.start();
            manager.submit("worker", TaskOptions.defaults(), () -> {
                taskStarted.countDown();
                releaseTask.await();
                return null;
            });
            assertTrue(taskStarted.await(2, TimeUnit.SECONDS));

            long startedNanos = System.nanoTime();
            manager.stop(callback::countDown);
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
            assertTrue(elapsedMillis < 500L, "stop(callback) blocked for " + elapsedMillis + "ms");
            assertFalse(callback.await(100, TimeUnit.MILLISECONDS));
            assertEquals(ManagerState.SHUTTING_DOWN, manager.state.get());

            releaseTask.countDown();
            assertTrue(callback.await(3, TimeUnit.SECONDS));
            assertEquals(ManagerState.TERMINATED, manager.state.get());
        } finally {
            releaseTask.countDown();
            manager.stop();
        }
    }

    @Test
    void incompleteStopKeepsCallbacksAndPublishesStopFailedUntilRetry() throws Exception {
        DynamicThreadPoolManagerImpl manager = manager(0L, 30000L,
                TaskRelationshipPolicy.disabled(), workerPool());
        CountDownLatch taskStarted = new CountDownLatch(1);
        CountDownLatch releaseTask = new CountDownLatch(1);
        CountDownLatch firstCallback = new CountDownLatch(1);
        CountDownLatch retryCallback = new CountDownLatch(1);
        try {
            manager.start();
            manager.submit("worker", TaskOptions.defaults(), () -> {
                taskStarted.countDown();
                boolean released = false;
                while (!released) {
                    try {
                        released = releaseTask.await(50L, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException ignored) {
                        // 故意模拟不响应中断的外部 I/O。
                    }
                }
                return null;
            });
            assertTrue(taskStarted.await(2, TimeUnit.SECONDS));
            manager.stop(firstCallback::countDown);

            awaitState(manager, ManagerState.STOP_FAILED, 3000L);
            assertEquals(ManagerState.STOP_FAILED, manager.state.get());
            assertTrue(manager.isRunning(), "Spring must still see STOP_FAILED as requiring stop");
            assertEquals(1L, firstCallback.getCount());

            releaseTask.countDown();
            manager.stop(retryCallback::countDown);
            assertTrue(firstCallback.await(3, TimeUnit.SECONDS));
            assertTrue(retryCallback.await(3, TimeUnit.SECONDS));
            assertEquals(ManagerState.TERMINATED, manager.state.get());
        } finally {
            releaseTask.countDown();
            manager.stop();
        }
    }

    @Test
    void reportsStalledWhenPeriodicMonitorsStopMakingProgress() throws Exception {
        DynamicThreadPoolManagerImpl manager = manager(3000L, 20L,
                TaskRelationshipPolicy.disabled(), workerPool());
        try {
            manager.start();
            Thread.sleep(60L);
            assertEquals("STALLED", manager.getCompletionSnapshot().getRecoveryMonitorState());
            assertEquals(com.YJ1ng.threadpool.sdk.domain.SubmitStatus.BUSY,
                    manager.submit("worker", TaskOptions.defaults(), () -> null).getStatus());
        } finally {
            manager.stop();
        }
    }

    @Test
    void probesJakartaAndLegacyJavaxManagedExecutorsNamespaces() {
        ClassLoader loader = getClass().getClassLoader();
        ManagedThreadShutdownProbe jakartaProbe = new ManagedThreadShutdownProbe(
                Collections.singletonList("jakarta.enterprise.concurrent.ManagedExecutors"), loader);
        ManagedThreadShutdownProbe javaxProbe = new ManagedThreadShutdownProbe(
                Arrays.asList("missing.ManagedExecutors",
                        "javax.enterprise.concurrent.ManagedExecutors"), loader);

        jakarta.enterprise.concurrent.ManagedExecutors.shutdown = true;
        assertTrue(jakartaProbe.isAvailable());
        assertTrue(jakartaProbe.isCurrentThreadShutdown());
        jakarta.enterprise.concurrent.ManagedExecutors.shutdown = false;

        javax.enterprise.concurrent.ManagedExecutors.shutdown = true;
        assertTrue(javaxProbe.isAvailable());
        assertTrue(javaxProbe.isCurrentThreadShutdown());
    }

    @Test
    void idleManagedWorkerObservesContainerShutdownAndClosesAdmission() throws Exception {
        DynamicThreadPoolManagerImpl manager = manager(3000L, 30000L,
                TaskRelationshipPolicy.disabled(), workerPool());
        try {
            manager.start();
            jakarta.enterprise.concurrent.ManagedExecutors.shutdown = true;

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3L);
            while (manager.state.get() == ManagerState.RUNNING && System.nanoTime() < deadline) {
                Thread.sleep(10L);
            }
            assertNotEquals(ManagerState.RUNNING, manager.state.get());
            assertEquals(com.YJ1ng.threadpool.sdk.domain.SubmitStatus.SHUTDOWN,
                    manager.submit("worker", TaskOptions.defaults(), () -> null).getStatus());
        } finally {
            jakarta.enterprise.concurrent.ManagedExecutors.shutdown = false;
            manager.stop();
        }
    }

    @Test
    void configuredParentScopeCancelsUnfinishedChildren() throws Exception {
        TaskRelationshipPolicy policy = TaskRelationshipPolicy.of(true, false,
                Collections.<String>emptyList());
        DynamicThreadPoolManagerImpl manager = manager(3000L, 30000L, policy,
                new PoolDefinition("parent", 1, 1, 2, 1, 0, false, "parent-"),
                new PoolDefinition("child", 1, 1, 2, 1, 0, false, "child-"));
        AtomicReference<Submission<String>> childSubmission = new AtomicReference<Submission<String>>();
        CountDownLatch childStarted = new CountDownLatch(1);
        try {
            manager.start();
            Submission<String> parent = manager.submit("parent", TaskOptions.defaults(), () -> {
                childSubmission.set(manager.submit("child", TaskOptions.defaults(), () -> {
                    childStarted.countDown();
                    Thread.sleep(10000L);
                    return "orphan";
                }));
                assertTrue(childStarted.await(2, TimeUnit.SECONDS));
                return "parent-done";
            });

            assertEquals("parent-done", parent.getFuture().get(2, TimeUnit.SECONDS));
            Submission<String> child = childSubmission.get();
            assertNotNull(child);
            assertThrows(CancellationException.class,
                    () -> child.getFuture().get(2, TimeUnit.SECONDS));
        } finally {
            manager.stop();
        }
    }

    @Test
    void configuredWaitDirectionsAllowOnlySameGenerationEdges() throws Exception {
        TaskRelationshipPolicy policy = TaskRelationshipPolicy.of(false, true,
                Collections.singletonList("coordinator->worker"));
        DynamicThreadPoolManagerImpl manager = manager(3000L, 30000L, policy,
                new PoolDefinition("coordinator", 1, 1, 2, 1, 0, false, "coordinator-"),
                new PoolDefinition("worker", 1, 1, 2, 1, 0, false, "worker-"));
        try {
            manager.start();
            Submission<String> allowed = manager.submit("coordinator", TaskOptions.defaults(), () -> {
                Submission<String> worker = manager.submit(
                        "worker", TaskOptions.defaults(), () -> "allowed");
                return worker.getFuture().get(2, TimeUnit.SECONDS);
            });
            assertEquals("allowed", allowed.getFuture().get(3, TimeUnit.SECONDS));

            Submission<String> reverse = manager.submit("worker", TaskOptions.defaults(), () -> {
                Submission<String> coordinator = manager.submit(
                        "coordinator", TaskOptions.defaults(), () -> "unsafe");
                return coordinator.getFuture().get(2, TimeUnit.SECONDS);
            });
            ExecutionException reverseFailure = assertThrows(ExecutionException.class,
                    () -> reverse.getFuture().get(3, TimeUnit.SECONDS));
            assertTrue(reverseFailure.getCause() instanceof IllegalStateException);
        } finally {
            manager.stop();
        }
    }

    @Test
    void derivedCompletableFutureCannotSelfWaitOnCompletionThread() throws Exception {
        TaskRelationshipPolicy policy = TaskRelationshipPolicy.of(false, true,
                Collections.singletonList("worker->worker"));
        DynamicThreadPoolManagerImpl manager = manager(3000L, 30000L,
                policy, workerPool());
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<CompletableFuture<String>> derivedReference =
                new AtomicReference<CompletableFuture<String>>();
        try {
            manager.start();
            Submission<String> submission = manager.submit(
                    "worker", TaskOptions.defaults(), () -> {
                        release.await();
                        return "root";
                    });
            CompletableFuture<String> derived = submission.getFuture().thenApply(
                    value -> derivedReference.get().join());
            derivedReference.set(derived);
            release.countDown();

            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> derived.get(2, TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof IllegalStateException);
        } finally {
            release.countDown();
            manager.stop();
        }
    }

    private static DynamicThreadPoolManagerImpl manager(
            long shutdownMillis,
            long monitorStallMillis,
            TaskRelationshipPolicy relationshipPolicy,
            PoolDefinition... definitions) {
        return new DynamicThreadPoolManagerImpl(Arrays.asList(definitions),
                shutdownMillis, 1, 0, null, null, false,
                ResizableQueueImplementation.LOCKED, monitorStallMillis, relationshipPolicy);
    }

    private static PoolDefinition workerPool() {
        return new PoolDefinition("worker", 1, 1, 2, 1, 0, false, "reliable-worker-");
    }

    private static void awaitState(DynamicThreadPoolManagerImpl manager,
                                   ManagerState expected,
                                   long timeoutMillis) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        while (manager.state.get() != expected && System.nanoTime() < deadline) {
            Thread.sleep(5L);
        }
    }

    private static final class SchedulerPoisonError extends Error {
        private static final long serialVersionUID = 1L;

        private SchedulerPoisonError(String message) {
            super(message);
        }
    }
}
