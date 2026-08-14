package com.YJ1ng.threadpool.sdk.domain;

/**
 * 业务线程池的工作队列实现选择。
 *
 * <p>{@link #RESIZABLE} 保留运行期调整队列容量的能力；{@link #ARRAY} 使用固定容量数组，
 * 适合超短 CPU 任务。队列容量为0时管理器始终使用同步移交队列。</p>
 */
public enum QueueType {
    RESIZABLE,
    ARRAY
}
