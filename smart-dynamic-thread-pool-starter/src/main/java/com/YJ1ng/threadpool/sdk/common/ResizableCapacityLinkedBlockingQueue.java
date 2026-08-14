package com.YJ1ng.threadpool.sdk.common;

import com.YJ1ng.threadpool.sdk.common.queue.CapacityAdjustableQueue;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 容量可在运行期调整的有界阻塞队列。
 *
 * <p>{@link java.util.concurrent.ThreadPoolExecutor} 的工作队列容量在构造后不可变；本队列把容量收敛到
 * 一个 volatile 字段，从而支持动态线程池在运行期调整队列容量。底层使用链表实现，容量调整不会预分配大数组，
 * 缩容时只影响后续入队（已排队任务不受影响）。</p>
 */
public final class ResizableCapacityLinkedBlockingQueue<E> extends LinkedBlockingQueue<E>
        implements CapacityAdjustableQueue {

    private static final long serialVersionUID = 1L;

    /** 逻辑容量；底层 LinkedBlockingQueue 以 {@link Integer#MAX_VALUE} 构造，由本字段自行约束。 */
    private volatile int capacity;
    /** 将容量检查与真正入队合并，避免并发 offer 突破逻辑容量。 */
    private final ReentrantLock capacityLock = new ReentrantLock();

    public ResizableCapacityLinkedBlockingQueue(int capacity) {
        super(Integer.MAX_VALUE);
        if (capacity <= 0) {
            throw new IllegalArgumentException("queue capacity must be greater than zero: " + capacity);
        }
        this.capacity = capacity;
    }

    @Override
    public boolean offer(E e) {
        capacityLock.lock();
        try {
            if (size() >= capacity) {
                return false;
            }
            return super.offer(e);
        } finally {
            capacityLock.unlock();
        }
    }

    @Override
    public void put(E e) throws InterruptedException {
        while (!offer(e)) {
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedException();
            }
            LockSupport.parkNanos(1_000_000L);
        }
    }

    @Override
    public boolean offer(E e, long timeout, TimeUnit unit) throws InterruptedException {
        long nanos = unit.toNanos(timeout);
        long deadline = System.nanoTime() + nanos;
        while (true) {
            if (offer(e)) {
                return true;
            }
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedException();
            }
            if (deadline - System.nanoTime() <= 0L) {
                return false;
            }
            LockSupport.parkNanos(1_000_000L);
        }
    }

    @Override
    public int remainingCapacity() {
        return Math.max(0, capacity - size());
    }

    public int getCapacity() {
        return capacity;
    }

    /**
     * 调整队列容量；缩容时只影响后续入队。
     *
     * @param newCapacity 新容量，必须大于 0
     * @return true 表示调整成功
     */
    @Override
    public boolean setCapacity(int newCapacity) {
        if (newCapacity <= 0) {
            throw new IllegalArgumentException("queue capacity must be greater than zero: " + newCapacity);
        }
        capacityLock.lock();
        try {
            this.capacity = newCapacity;
        } finally {
            capacityLock.unlock();
        }
        return true;
    }
}
