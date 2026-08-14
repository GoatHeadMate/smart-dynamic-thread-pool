package com.YJ1ng.threadpool.sdk.service.impl.context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 轻量的直接子任务作用域；关闭后永久拒绝新子任务。 */
public final class ChildTaskScope {

    /** 可被父任务收敛的最小子任务契约。 */
    public interface ChildTask {
        void cancelFromParent(boolean mayInterruptIfRunning);
    }

    private final Object monitor = new Object();
    private final List<ChildTask> children = new ArrayList<ChildTask>();
    private boolean closed;

    public boolean register(ChildTask child) {
        synchronized (monitor) {
            if (closed) {
                return false;
            }
            children.add(child);
            return true;
        }
    }

    public void unregister(ChildTask child) {
        synchronized (monitor) {
            children.remove(child);
        }
    }

    public List<ChildTask> closeAndSnapshot() {
        synchronized (monitor) {
            if (closed) {
                return Collections.emptyList();
            }
            closed = true;
            List<ChildTask> snapshot = new ArrayList<ChildTask>(children);
            children.clear();
            return snapshot;
        }
    }
}
