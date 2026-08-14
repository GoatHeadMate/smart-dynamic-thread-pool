package com.YJ1ng.threadpool.sdk.service.impl.container;

import java.util.AbstractQueue;
import java.util.Collection;
import java.util.Iterator;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * 业务队列空闲时周期查询容器受管线程停机信号。
 *
 * <p>队列有数据时先直接取数，不在繁忙消费路径执行反射探测。</p>
 */
public final class ManagedShutdownAwareBlockingQueue<E>
        extends AbstractQueue<E> implements BlockingQueue<E> {

    private static final long PROBE_INTERVAL_MILLIS = 1000L;

    private final BlockingQueue<E> delegate;
    private final BooleanSupplier shutdownProbe;
    private final AtomicReference<ThreadPoolExecutor> owner =
            new AtomicReference<ThreadPoolExecutor>();

    public ManagedShutdownAwareBlockingQueue(BlockingQueue<E> delegate,
                                             BooleanSupplier shutdownProbe) {
        this.delegate = delegate;
        this.shutdownProbe = shutdownProbe;
    }

    public void attachOwner(ThreadPoolExecutor executor) {
        if (!owner.compareAndSet(null, executor)) {
            throw new IllegalStateException("managed shutdown queue already has an owner");
        }
    }

    public BlockingQueue<E> getDelegate() {
        return delegate;
    }

    @Override
    public E take() throws InterruptedException {
        while (true) {
            E immediate = delegate.poll();
            if (immediate != null) {
                return immediate;
            }
            rejectManagedShutdown("business-queue-take");
            try {
                E value = delegate.poll(PROBE_INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
                if (value != null) {
                    return value;
                }
            } catch (InterruptedException interrupted) {
                rejectManagedShutdown("business-queue-take-interrupted");
                throw interrupted;
            }
        }
    }

    @Override
    public E poll(long timeout, TimeUnit unit) throws InterruptedException {
        long remaining = unit.toNanos(timeout);
        long deadline = System.nanoTime() + remaining;
        while (remaining > 0L) {
            E immediate = delegate.poll();
            if (immediate != null) {
                return immediate;
            }
            rejectManagedShutdown("business-queue-poll");
            long slice = Math.min(remaining,
                    TimeUnit.MILLISECONDS.toNanos(PROBE_INTERVAL_MILLIS));
            try {
                E value = delegate.poll(slice, TimeUnit.NANOSECONDS);
                if (value != null) {
                    return value;
                }
            } catch (InterruptedException interrupted) {
                rejectManagedShutdown("business-queue-poll-interrupted");
                throw interrupted;
            }
            remaining = deadline - System.nanoTime();
        }
        return null;
    }

    private void rejectManagedShutdown(String phase) {
        if (!shutdownProbe.getAsBoolean()) {
            return;
        }
        ThreadPoolExecutor executor = owner.get();
        if (executor != null) {
            executor.shutdown();
        }
        throw new ManagedThreadShutdownError(
                "container requested managed business thread shutdown: " + phase);
    }

    @Override public boolean offer(E value) { return delegate.offer(value); }
    @Override public void put(E value) throws InterruptedException { delegate.put(value); }
    @Override public boolean offer(E value, long timeout, TimeUnit unit)
            throws InterruptedException { return delegate.offer(value, timeout, unit); }
    @Override public E poll() { return delegate.poll(); }
    @Override public E peek() { return delegate.peek(); }
    @Override public int size() { return delegate.size(); }
    @Override public int remainingCapacity() { return delegate.remainingCapacity(); }
    @Override public int drainTo(Collection<? super E> collection) {
        return delegate.drainTo(collection);
    }
    @Override public int drainTo(Collection<? super E> collection, int maxElements) {
        return delegate.drainTo(collection, maxElements);
    }
    @Override public Iterator<E> iterator() { return delegate.iterator(); }
    @Override public boolean remove(Object value) { return delegate.remove(value); }
    @Override public boolean contains(Object value) { return delegate.contains(value); }
    @Override public void clear() { delegate.clear(); }
}
