package com.YJ1ng.threadpool.healing.contract;

/** 池级准入模式；它只影响新提交，不会强制终止已运行任务。 */
public enum AdmissionMode {
    NORMAL,
    SHED_LOW_PRIORITY,
    PAUSED
}
