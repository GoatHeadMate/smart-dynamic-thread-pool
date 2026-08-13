package com.YJ1ng.demo;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 动态线程池组件使用示例入口。
 *
 * <p>启动后访问 {@code GET /order/place?orderId=1001} 体验任务提交。</p>
 */
@SpringBootApplication
public class DemoApplication {

    public static void main(String[] args) {
        SpringApplication.run(DemoApplication.class, args);
    }
}
