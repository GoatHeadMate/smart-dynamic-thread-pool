package com.YJ1ng.demo.spi;

import com.YJ1ng.demo.context.TenantContext;
import com.YJ1ng.threadpool.sdk.spi.ThreadContextCleaner;
import org.springframework.stereotype.Component;

/**
 * 示例：实现 {@link ThreadContextCleaner} 清理业务 ThreadLocal。
 *
 * <p>注册为 Spring Bean 后会被组件自动发现，在业务任务执行前后调用，避免复用线程串上下文。</p>
 */
@Component
public class TenantContextCleaner implements ThreadContextCleaner {

    @Override
    public void clear() {
        TenantContext.clear();
    }
}
