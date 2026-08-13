package com.YJ1ng.threadpool.sdk.service.enums;

/** 任务对外结果的唯一归属，防止成功、超时、取消和关闭重复处置同一资源。 */
public enum TaskOutcome {
    PENDING,
    SUCCESS,
    FAILURE,
    TIMED_OUT,
    CANCELLED,
    SHUTDOWN,
    REJECTED
}
