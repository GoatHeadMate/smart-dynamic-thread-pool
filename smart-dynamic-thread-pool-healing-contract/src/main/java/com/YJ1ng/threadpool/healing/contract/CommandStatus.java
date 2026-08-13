package com.YJ1ng.threadpool.healing.contract;

public enum CommandStatus {
    APPLIED,
    NOOP,
    REJECTED,
    STALE,
    FAILED,
    EXPIRED
}
