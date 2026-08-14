package com.YJ1ng.threadpool.sdk.service.impl;

import com.YJ1ng.threadpool.sdk.common.ResizableCapacityLinkedBlockingQueue;
import com.YJ1ng.threadpool.sdk.common.queue.PermitResizableBlockingQueue;
import com.YJ1ng.threadpool.sdk.common.queue.ResizableQueueImplementation;
import com.YJ1ng.threadpool.sdk.domain.PoolDefinition;
import com.YJ1ng.threadpool.sdk.domain.QueueType;
import com.YJ1ng.threadpool.sdk.service.impl.container.ManagedShutdownAwareBlockingQueue;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.SynchronousQueue;

/** 集中创建业务工作队列，避免生命周期、快照和动态调参分别判断具体实现类。 */
final class WorkQueueFactory {

    private WorkQueueFactory() {
    }

    static BlockingQueue<Runnable> create(PoolDefinition definition,
                                          ResizableQueueImplementation implementation) {
        if (definition.queueCapacity == 0) {
            return new SynchronousQueue<Runnable>();
        }
        if (definition.queueType == QueueType.ARRAY) {
            return new ArrayBlockingQueue<Runnable>(definition.queueCapacity);
        }
        if (implementation == ResizableQueueImplementation.PERMIT) {
            return new PermitResizableBlockingQueue<Runnable>(definition.queueCapacity);
        }
        return new ResizableCapacityLinkedBlockingQueue<Runnable>(definition.queueCapacity);
    }

    static int capacity(BlockingQueue<?> queue) {
        queue = unwrap(queue);
        if (queue instanceof com.YJ1ng.threadpool.sdk.common.queue.CapacityAdjustableQueue) {
            return ((com.YJ1ng.threadpool.sdk.common.queue.CapacityAdjustableQueue) queue)
                    .getCapacity();
        }
        if (queue instanceof SynchronousQueue) {
            return 0;
        }
        return queue.size() + queue.remainingCapacity();
    }

    static boolean isResizable(BlockingQueue<?> queue) {
        queue = unwrap(queue);
        return queue instanceof com.YJ1ng.threadpool.sdk.common.queue.CapacityAdjustableQueue;
    }

    static String typeName(BlockingQueue<?> queue) {
        queue = unwrap(queue);
        if (queue instanceof SynchronousQueue) {
            return QueueTypeName.SYNCHRONOUS;
        }
        if (queue instanceof ArrayBlockingQueue) {
            return QueueTypeName.ARRAY;
        }
        if (isResizable(queue)) {
            return QueueTypeName.RESIZABLE;
        }
        return queue.getClass().getSimpleName();
    }

    @SuppressWarnings("unchecked")
    static <E> BlockingQueue<E> unwrap(BlockingQueue<E> queue) {
        if (queue instanceof ManagedShutdownAwareBlockingQueue) {
            return ((ManagedShutdownAwareBlockingQueue<E>) queue).getDelegate();
        }
        return queue;
    }

    static final class QueueTypeName {
        static final String SYNCHRONOUS = "SYNCHRONOUS";
        static final String ARRAY = "ARRAY";
        static final String RESIZABLE = "RESIZABLE";

        private QueueTypeName() {
        }
    }
}
