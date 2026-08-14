package com.YJ1ng.threadpool.sdk.domain;

import java.util.concurrent.CancellationException;

/**
 * 结果发布基础设施已无法安全发布原任务终态。
 *
 * <p>该异常以取消终态完成根 Future，保证无超时等待者也会被唤醒。
 * {@code abandoned} 表示未发布原结果，不表示业务代码一定没有执行。</p>
 */
public final class ResultPublicationAbandonedException extends CancellationException {

    private static final long serialVersionUID = 1L;

    public ResultPublicationAbandonedException(String message, Throwable cause) {
        super(message);
        if (cause != null) {
            initCause(cause);
        }
    }
}
