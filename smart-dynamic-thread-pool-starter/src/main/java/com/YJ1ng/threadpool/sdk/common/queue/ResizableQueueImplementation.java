package com.YJ1ng.threadpool.sdk.common.queue;

/** 可伸缩队列的内部后端选择；LOCKED 保持当前实现，PERMIT 为实验实现。 */
public enum ResizableQueueImplementation {
    LOCKED,
    PERMIT;

    public static ResizableQueueImplementation parse(String value) {
        if (value == null || value.trim().isEmpty()) {
            return LOCKED;
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException(
                    "resizableQueueImplementation must be LOCKED or PERMIT: " + value, failure);
        }
    }
}
