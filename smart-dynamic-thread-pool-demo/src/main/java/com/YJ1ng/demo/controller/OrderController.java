package com.YJ1ng.demo.controller;

import com.YJ1ng.demo.context.TenantContext;
import com.YJ1ng.threadpool.sdk.domain.Submission;
import com.YJ1ng.threadpool.sdk.domain.TaskOptions;
import com.YJ1ng.threadpool.sdk.service.DynamicThreadPoolManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/**
 * 订单接口示例：演示如何用 {@link DynamicThreadPoolManager} 提交耗时任务。
 */
@RestController
@RequestMapping("/order")
public class OrderController {

    private static final Logger log = LoggerFactory.getLogger(OrderController.class);

    private final DynamicThreadPoolManager threadPool;

    public OrderController(DynamicThreadPoolManager threadPool) {
        this.threadPool = threadPool;
    }

    /**
     * 提交一个订单处理任务（非阻塞，立即返回受理状态）。
     *
     * <p>同一个 orderId 重复提交会命中防重，返回 {@code DUPLICATE}。</p>
     */
    @GetMapping("/place")
    public Map<String, Object> place(@RequestParam String orderId) {
        // 注意：ThreadLocal（如 TenantContext）不会自动传播到 worker 线程，组件只自动传播 MDC。
        // 跨线程传上下文请用任务参数显式传递，或在任务内自行设置。

        Submission<String> submission = threadPool.submit(
                "order-worker",
                TaskOptions.builder()
                        .taskKey("order-" + orderId)   // 业务防重 Key（单 JVM + 单池）
                        .taskName("processOrder")
                        .timeoutMillis(8000)           // 覆盖池默认超时
                        .build(),
                () -> processOrder(orderId));          // 业务逻辑，可抛受检异常

        Map<String, Object> result = new HashMap<>();
        result.put("orderId", orderId);
        result.put("status", submission.getStatus().name());
        result.put("message", submission.getMessage());

        if (submission.isAccepted()) {
            // 结果回调在独立完成线程执行，不占用业务工作线程
            submission.getFuture()
                    .thenAccept(v -> log.info("订单 {} 处理完成: {}", orderId, v))
                    .exceptionally(e -> {
                        log.error("订单 {} 处理失败/超时", orderId, e);
                        return null;
                    });
        }
        return result;
    }

    private String processOrder(String orderId) throws InterruptedException {
        // 模拟业务代码在 worker 线程内设置 ThreadLocal；任务结束后由 TenantContextCleaner 清理，
        // 避免复用的 worker 线程把租户上下文串到下一个任务。
        TenantContext.set("tenant-" + orderId);
        String tenant = TenantContext.get();
        log.info("开始处理订单 {}，租户={}", orderId, tenant);
        Thread.sleep(3000);   // 模拟耗时业务
        return "order-" + orderId + " processed";
    }
}
