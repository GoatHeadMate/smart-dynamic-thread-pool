package com.YJ1ng.threadpool.healing.contract;

/** 任务在故障准入控制中的相对优先级。默认应为 NORMAL。 */
public enum TaskPriority {
    LOW,
    NORMAL,
    HIGH
}
