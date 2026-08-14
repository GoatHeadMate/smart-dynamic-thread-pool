package com.YJ1ng.threadpool.sdk.service.impl;

import com.YJ1ng.threadpool.sdk.common.queue.ResizableQueueImplementation;
import com.YJ1ng.threadpool.sdk.domain.PoolDefinition;
import com.YJ1ng.threadpool.sdk.domain.PoolSnapshot;
import com.YJ1ng.threadpool.sdk.domain.QueueType;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QueueTypeCompatibilityTest {

    @Test
    void oldConstructorDefaultsToResizableQueue() {
        PoolDefinition definition = new PoolDefinition("worker", 1, 1,
                2, 1L, 0L, false, "worker-");

        assertThat(definition.queueType).isEqualTo(QueueType.RESIZABLE);
    }

    @Test
    void arrayQueueIsFastPathButCannotResizeOnline() {
        DynamicThreadPoolManagerImpl manager = new DynamicThreadPoolManagerImpl(
                Collections.singletonList(new PoolDefinition("worker", 1, 1, 2,
                        QueueType.ARRAY, 1L, 0L, false, "array-")),
                2_000L, 1, 8, null, null, false);
        manager.start();
        try {
            PoolSnapshot snapshot = manager.getSnapshot("worker");
            assertThat(snapshot.getQueueType()).isEqualTo("ARRAY");
            assertThat(snapshot.isQueueResizable()).isFalse();

            manager.updatePoolConfig("worker", 1, 1, 2, null);
            assertThatThrownBy(() -> manager.updatePoolConfig("worker", 1, 1, 3, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("queue capacity cannot be changed");
        } finally {
            manager.stop();
        }
    }

    @Test
    void permitResizableQueueIsSelectedOnlyWhenExplicitlyRequested() {
        DynamicThreadPoolManagerImpl manager = new DynamicThreadPoolManagerImpl(
                Collections.singletonList(new PoolDefinition("worker", 1, 1, 2,
                        QueueType.RESIZABLE, 1L, 0L, false, "permit-")),
                2_000L, 1, 8, null, null, false,
                ResizableQueueImplementation.PERMIT);
        manager.start();
        try {
            PoolSnapshot snapshot = manager.getSnapshot("worker");
            assertThat(snapshot.getQueueType()).isEqualTo("RESIZABLE");
            assertThat(snapshot.isQueueResizable()).isTrue();
            manager.updatePoolConfig("worker", 1, 1, 3, null);
            assertThat(manager.getSnapshot("worker").getQueueCapacity()).isEqualTo(3);
        } finally {
            manager.stop();
        }
    }
}
