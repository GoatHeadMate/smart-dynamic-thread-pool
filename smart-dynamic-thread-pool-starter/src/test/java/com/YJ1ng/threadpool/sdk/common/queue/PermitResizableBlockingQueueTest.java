package com.YJ1ng.threadpool.sdk.common.queue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PermitResizableBlockingQueueTest {

    @Test
    void offerTakeAndResizeKeepCapacityLedgerConsistent() throws Exception {
        PermitResizableBlockingQueue<Integer> queue = new PermitResizableBlockingQueue<Integer>(2);

        assertThat(queue.offer(1)).isTrue();
        assertThat(queue.offer(2)).isTrue();
        assertThat(queue.offer(3)).isFalse();
        assertThat(queue.size()).isEqualTo(2);
        assertThat(queue.remainingCapacity()).isZero();

        queue.setCapacity(3);
        assertThat(queue.offer(3)).isTrue();
        queue.setCapacity(1);
        assertThat(queue.size()).isEqualTo(3);
        assertThat(queue.remainingCapacity()).isZero();
        assertThat(queue.offer(4)).isFalse();

        assertThat(queue.take()).isEqualTo(1);
        assertThat(queue.take()).isEqualTo(2);
        assertThat(queue.take()).isEqualTo(3);
        assertThat(queue.offer(4)).isTrue();
        assertThat(queue.take()).isEqualTo(4);
        assertThat(queue.remainingCapacity()).isEqualTo(1);
    }

    @Test
    void interruptedPutAndTimedOfferDoNotLeakPermit() throws Exception {
        PermitResizableBlockingQueue<Integer> queue = new PermitResizableBlockingQueue<Integer>(1);
        assertThat(queue.offer(1)).isTrue();

        CountDownLatch started = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<?> blocked = executor.submit(() -> {
            started.countDown();
            try {
                queue.put(2);
            } catch (InterruptedException expected) {
                Thread.currentThread().interrupt();
            }
        });
        started.await(1L, TimeUnit.SECONDS);
        blocked.cancel(true);
        assertThatThrownBy(() -> blocked.get(1L, TimeUnit.SECONDS))
                .isInstanceOf(java.util.concurrent.CancellationException.class);

        assertThat(queue.remainingCapacity()).isZero();
        assertThat(queue.poll()).isEqualTo(1);
        assertThat(queue.remainingCapacity()).isEqualTo(1);
        assertThat(queue.offer(2, 1L, TimeUnit.MILLISECONDS)).isTrue();
        assertThat(queue.offer(3, 1L, TimeUnit.MILLISECONDS)).isFalse();
        executor.shutdownNow();
    }

    @Test
    void removeClearDrainAndPurgeStyleRemovalReturnPermits() {
        PermitResizableBlockingQueue<Integer> queue = new PermitResizableBlockingQueue<Integer>(8);
        for (int i = 0; i < 8; i++) {
            assertThat(queue.offer(i)).isTrue();
        }

        assertThat(queue.remove(2)).isTrue();
        assertThat(queue.removeIf(value -> value % 2 == 0)).isTrue();
        List<Integer> drained = new ArrayList<Integer>();
        assertThat(queue.drainTo(drained, 2)).isEqualTo(2);
        queue.clear();

        assertThat(queue.size()).isZero();
        assertThat(queue.remainingCapacity()).isEqualTo(8);
        assertThat(queue.offer(99)).isTrue();
    }

    @Test
    void iteratorRemovalTargetsReturnedElementAndReturnsPermit() {
        PermitResizableBlockingQueue<Integer> queue = new PermitResizableBlockingQueue<Integer>(2);
        queue.offer(7);
        queue.offer(7);

        Iterator<Integer> iterator = queue.iterator();
        assertThat(iterator.next()).isEqualTo(7);
        iterator.remove();

        assertThat(queue.size()).isEqualTo(1);
        assertThat(queue.remainingCapacity()).isEqualTo(1);
        assertThat(iterator.next()).isEqualTo(7);
        assertThat(queue.poll()).isEqualTo(7);
        assertThat(queue.remainingCapacity()).isEqualTo(2);
    }

    @Test
    void drainToTargetFailureStillReturnsPermitForRemovedElement() {
        PermitResizableBlockingQueue<Integer> queue = new PermitResizableBlockingQueue<Integer>(2);
        queue.offer(1);
        queue.offer(2);
        Collection<Integer> failingTarget = new ArrayList<Integer>() {
            @Override
            public boolean add(Integer value) {
                throw new IllegalStateException("target rejected element");
            }
        };

        assertThatThrownBy(() -> queue.drainTo(failingTarget, 1))
                .isInstanceOf(IllegalStateException.class);
        assertThat(queue.size()).isEqualTo(1);
        assertThat(queue.remainingCapacity()).isEqualTo(1);
        assertThat(queue.poll()).isEqualTo(2);
        assertThat(queue.remainingCapacity()).isEqualTo(2);
    }

    @Test
    void concurrentProducersAndConsumersDoNotLoseElements() throws Exception {
        int producers = 4;
        int consumers = 4;
        int perProducer = 500;
        PermitResizableBlockingQueue<Integer> queue = new PermitResizableBlockingQueue<Integer>(32);
        ExecutorService executor = Executors.newFixedThreadPool(producers + consumers);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger consumed = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<Future<?>>();
        CountDownLatch producersDone = new CountDownLatch(producers);

        for (int producer = 0; producer < producers; producer++) {
            final int base = producer * perProducer;
            futures.add(executor.submit(() -> {
                start.await();
                try {
                    for (int i = 0; i < perProducer; i++) {
                        queue.put(base + i);
                    }
                } finally {
                    producersDone.countDown();
                }
                return null;
            }));
        }
        start.countDown();
        for (int consumer = 0; consumer < consumers; consumer++) {
            futures.add(executor.submit(() -> {
                while (consumed.get() < producers * perProducer) {
                    Integer value = queue.poll(100L, TimeUnit.MILLISECONDS);
                    if (value != null) {
                        consumed.incrementAndGet();
                    } else if (producersDone.getCount() == 0L && queue.isEmpty()) {
                        break;
                    }
                }
                return null;
            }));
        }
        for (Future<?> future : futures) {
            future.get(10L, TimeUnit.SECONDS);
        }
        executor.shutdownNow();

        assertThat(consumed.get()).isEqualTo(producers * perProducer);
        assertThat(queue.size()).isZero();
        assertThat(queue.remainingCapacity()).isEqualTo(32);
    }

    @Test
    void concurrentResizeWithProductionAndConsumptionKeepsLedgerConsistent() throws Exception {
        int producers = 8;
        int consumers = 8;
        int perProducer = 200;
        int total = producers * perProducer;
        PermitResizableBlockingQueue<Integer> queue = new PermitResizableBlockingQueue<Integer>(32);
        ExecutorService executor = Executors.newFixedThreadPool(producers + consumers + 1);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch producersDone = new CountDownLatch(producers);
        AtomicInteger consumed = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<Future<?>>();

        for (int producer = 0; producer < producers; producer++) {
            final int base = producer * perProducer;
            futures.add(executor.submit(() -> {
                start.await();
                try {
                    for (int i = 0; i < perProducer; i++) {
                        queue.put(base + i);
                    }
                } finally {
                    producersDone.countDown();
                }
                return null;
            }));
        }
        for (int consumer = 0; consumer < consumers; consumer++) {
            futures.add(executor.submit(() -> {
                start.await();
                while (consumed.get() < total
                        || producersDone.getCount() > 0L
                        || !queue.isEmpty()) {
                    Integer value = queue.poll(100L, TimeUnit.MILLISECONDS);
                    if (value != null) {
                        consumed.incrementAndGet();
                    }
                }
                return null;
            }));
        }
        futures.add(executor.submit(() -> {
            start.await();
            for (int i = 0; i < 5_000; i++) {
                queue.setCapacity(i % 2 == 0 ? 8 : 64);
            }
            return null;
        }));

        start.countDown();
        for (Future<?> future : futures) {
            future.get(15L, TimeUnit.SECONDS);
        }
        executor.shutdownNow();

        assertThat(consumed.get()).isEqualTo(total);
        assertThat(queue).isEmpty();
        assertThat(queue.remainingCapacity()).isEqualTo(queue.getCapacity());
    }

    @Test
    void invalidCapacityIsRejected() {
        assertThatThrownBy(() -> new PermitResizableBlockingQueue<Integer>(0))
                .isInstanceOf(IllegalArgumentException.class);
        PermitResizableBlockingQueue<Integer> queue = new PermitResizableBlockingQueue<Integer>(1);
        assertThatThrownBy(() -> queue.setCapacity(0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
