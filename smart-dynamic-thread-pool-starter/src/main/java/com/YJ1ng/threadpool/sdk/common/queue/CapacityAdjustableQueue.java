package com.YJ1ng.threadpool.sdk.common.queue;

/** 允许管理器在不替换执行器的前提下调整逻辑容量的队列能力。 */
public interface CapacityAdjustableQueue {

    /** 获取当前逻辑容量。 */
    int getCapacity();

    /**
     * 调整逻辑容量。
     *
     * @param newCapacity 必须大于0
     */
    boolean setCapacity(int newCapacity);
}
