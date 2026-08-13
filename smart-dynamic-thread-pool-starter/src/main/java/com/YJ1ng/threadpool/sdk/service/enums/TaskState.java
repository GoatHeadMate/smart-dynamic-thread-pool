package com.YJ1ng.threadpool.sdk.service.enums;

/** 任务从排队到结束的单向状态，用于协调启动、取消和 Key 释放。 */
public enum TaskState {
    QUEUED,
    RUNNING,
    CANCELLED,
    FINISHED
}
