package com.YJ1ng.threadpool.sdk.domain;

/** 池级准入模式，只影响新提交，不强制终止已运行任务。 */
public enum AdmissionMode {
    NORMAL,
    SHED_LOW_PRIORITY,
    PAUSED
}
