package com.YJ1ng.threadpool.sdk.common.queue;

import java.util.AbstractQueue;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;

/**
 * 基于容量许可的可伸缩阻塞队列实验实现。
 *
 * <p>生产者通过 Semaphore 取得逻辑容量许可后再进入无界 LinkedBlockingQueue，避免当前实现中
 * 所有生产者先串行竞争额外容量锁。缩容时允许许可暂时为负数，已有排队任务不被删除，后续入队
 * 会等到实际占用降到新容量以下。</p>
 *
 * <p>该类不作为默认后端；必须先通过并发正确性测试和基准测试。</p>
 */
public final class PermitResizableBlockingQueue<E> extends AbstractQueue<E>
        implements BlockingQueue<E>, CapacityAdjustableQueue {

    private final LinkedBlockingQueue<E> delegate = new LinkedBlockingQueue<E>();
    private final ResizableSemaphore capacityPermits;
    private final ReentrantLock resizeLock = new ReentrantLock();
    private volatile int capacity;

    public PermitResizableBlockingQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("queue capacity must be greater than zero: " + capacity);
        }
        this.capacity = capacity;
        this.capacityPermits = new ResizableSemaphore(capacity);
    }

    @Override
    public boolean offer(E element) {
        Objects.requireNonNull(element, "element");
        if (!capacityPermits.tryAcquire()) {
            return false;
        }
        boolean enqueued = false;
        try {
            enqueued = delegate.offer(element);
            return enqueued;
        } finally {
            if (!enqueued) {
                capacityPermits.release();
            }
        }
    }

    @Override
    public void put(E element) throws InterruptedException {
        Objects.requireNonNull(element, "element");
        capacityPermits.acquire();
        boolean enqueued = false;
        try {
            enqueued = delegate.offer(element);
            if (!enqueued) {
                throw new IllegalStateException("unbounded delegate queue refused an element");
            }
        } finally {
            if (!enqueued) {
                capacityPermits.release();
            }
        }
    }

    @Override
    public boolean offer(E element, long timeout, TimeUnit unit) throws InterruptedException {
        Objects.requireNonNull(element, "element");
        Objects.requireNonNull(unit, "unit");
        if (!capacityPermits.tryAcquire(timeout, unit)) {
            return false;
        }
        boolean enqueued = false;
        try {
            enqueued = delegate.offer(element);
            if (!enqueued) {
                throw new IllegalStateException("unbounded delegate queue refused an element");
            }
            return true;
        } finally {
            if (!enqueued) {
                capacityPermits.release();
            }
        }
    }

    @Override
    public E take() throws InterruptedException {
        E element = delegate.take();
        capacityPermits.release();
        return element;
    }

    @Override
    public E poll(long timeout, TimeUnit unit) throws InterruptedException {
        Objects.requireNonNull(unit, "unit");
        E element = delegate.poll(timeout, unit);
        if (element != null) {
            capacityPermits.release();
        }
        return element;
    }

    @Override
    public E poll() {
        E element = delegate.poll();
        if (element != null) {
            capacityPermits.release();
        }
        return element;
    }

    @Override
    public E peek() {
        return delegate.peek();
    }

    @Override
    public boolean remove(Object element) {
        boolean removed = delegate.remove(element);
        if (removed) {
            capacityPermits.release();
        }
        return removed;
    }

    @Override
    public int size() {
        return delegate.size();
    }

    @Override
    public int remainingCapacity() {
        return Math.max(0, capacityPermits.availablePermits());
    }

    @Override
    public int getCapacity() {
        return capacity;
    }

    @Override
    public boolean setCapacity(int newCapacity) {
        if (newCapacity <= 0) {
            throw new IllegalArgumentException("queue capacity must be greater than zero: " + newCapacity);
        }
        resizeLock.lock();
        try {
            int oldCapacity = capacity;
            if (oldCapacity == newCapacity) {
                return true;
            }
            if (newCapacity > oldCapacity) {
                capacity = newCapacity;
                capacityPermits.release(newCapacity - oldCapacity);
            } else {
                capacityPermits.reduceAvailablePermits(oldCapacity - newCapacity);
                capacity = newCapacity;
            }
            return true;
        } finally {
            resizeLock.unlock();
        }
    }

    @Override
    public void clear() {
        while (poll() != null) {
            // poll() returns one permit for every removed element.
        }
    }

    @Override
    public int drainTo(Collection<? super E> target) {
        return drainTo(target, Integer.MAX_VALUE);
    }

    @Override
    public int drainTo(Collection<? super E> target, int maxElements) {
        Objects.requireNonNull(target, "target");
        if (target == this) {
            throw new IllegalArgumentException("cannot drain queue to itself");
        }
        if (maxElements <= 0) {
            if (maxElements < 0) {
                throw new IllegalArgumentException("maxElements must not be negative");
            }
            return 0;
        }
        int transferred = 0;
        while (transferred < maxElements) {
            E element = delegate.poll();
            if (element == null) {
                break;
            }
            try {
                target.add(element);
                transferred++;
            } finally {
                capacityPermits.release();
            }
        }
        return transferred;
    }

    @Override
    public boolean removeIf(Predicate<? super E> filter) {
        Objects.requireNonNull(filter, "filter");
        boolean changed = false;
        for (E element : snapshot()) {
            if (filter.test(element) && remove(element)) {
                changed = true;
            }
        }
        return changed;
    }

    @Override
    public boolean removeAll(Collection<?> collection) {
        Objects.requireNonNull(collection, "collection");
        boolean changed = false;
        for (E element : snapshot()) {
            if (collection.contains(element) && remove(element)) {
                changed = true;
            }
        }
        return changed;
    }

    @Override
    public boolean retainAll(Collection<?> collection) {
        Objects.requireNonNull(collection, "collection");
        boolean changed = false;
        for (E element : snapshot()) {
            if (!collection.contains(element) && remove(element)) {
                changed = true;
            }
        }
        return changed;
    }

    @Override
    public Iterator<E> iterator() {
        final Iterator<E> delegateIterator = delegate.iterator();
        return new Iterator<E>() {
            private E lastReturned;
            private boolean canRemove;

            @Override
            public boolean hasNext() {
                return delegateIterator.hasNext();
            }

            @Override
            public E next() {
                lastReturned = delegateIterator.next();
                canRemove = true;
                return lastReturned;
            }

            @Override
            public void remove() {
                if (!canRemove) {
                    throw new IllegalStateException();
                }
                // Use the delegate iterator's removal point. Calling the outer
                // remove(Object) would remove an arbitrary equal element when
                // the queue contains duplicates and would leave the iterator's
                // cursor out of sync.
                delegateIterator.remove();
                capacityPermits.release();
                canRemove = false;
            }
        };
    }

    @Override
    public Object[] toArray() {
        return delegate.toArray();
    }

    @Override
    public <T> T[] toArray(T[] target) {
        return delegate.toArray(target);
    }

    private ArrayList<E> snapshot() {
        return new ArrayList<E>(delegate);
    }

    private static final class ResizableSemaphore extends java.util.concurrent.Semaphore {
        private static final long serialVersionUID = 1L;

        private ResizableSemaphore(int permits) {
            super(permits, false);
        }

        private void reduceAvailablePermits(int reduction) {
            super.reducePermits(reduction);
        }
    }
}
