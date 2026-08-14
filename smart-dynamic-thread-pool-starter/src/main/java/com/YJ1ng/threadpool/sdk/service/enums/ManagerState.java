package com.YJ1ng.threadpool.sdk.service.enums;

/** 管理器生命周期状态。 */
public enum ManagerState {
    NEW,
    RUNNING,
    SHUTTING_DOWN,
    /** 停止尝试已结束，但仍有执行器、任务或结果许可未收敛。 */
    STOP_FAILED,
    TERMINATED
}
