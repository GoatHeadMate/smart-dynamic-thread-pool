package com.YJ1ng.threadpool.sdk.service.impl;

/**
 * 结果 Future 向任务管理器发起取消的最小内部契约。
 * 由管理器实现，桥接对外 {@link TaskResultFuture} 与任务生命周期状态机。
 */
interface CancellationController {

    /**
     * 请求取消底层任务。
     *
     * @param mayInterruptIfRunning 是否允许中断已经开始执行的工作线程
     * @param isolate               是否把取消终态的发布交给完成线程隔离执行（避免调用线程执行同步回调）
     * @return 取消已完成或已被接受
     */
    boolean cancel(boolean mayInterruptIfRunning, boolean isolate);

    /** 在唯一直接取消发布者的同步回调全部返回后归还结果发布容量。 */
    void finishCancellationPublication();
}
