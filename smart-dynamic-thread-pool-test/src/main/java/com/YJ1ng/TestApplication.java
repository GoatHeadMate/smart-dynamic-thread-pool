package com.YJ1ng;

import com.YJ1ng.threadpool.sdk.domain.Submission;
import com.YJ1ng.threadpool.sdk.service.DynamicThreadPoolManager;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.util.Random;
import java.util.concurrent.TimeUnit;

/**
 * 动态线程池示例应用：演示通过 {@link DynamicThreadPoolManager} 提交任务。
 *
 * <p>线程池由 {@code dynamic.thread.pool.pools.*} 配置驱动（见 application-dev.yaml），
 * 运行期可通过管理台（admin + front）动态调整 core / max / queue。</p>
 */
@SpringBootApplication
public class TestApplication {

    public static void main(String[] args) {
        SpringApplication.run(TestApplication.class, args);
    }

    @Bean
    public ApplicationRunner applicationRunner(final DynamicThreadPoolManager manager) {
        return args -> {
            Random random = new Random();
            int taskId = 0;
            while (true) {
                final int current = taskId++;
                final int sleepSeconds = random.nextInt(5) + 1;
                // 业务 Key 相同则单 JVM 防重；这里用递增 Key 演示正常提交。
                Submission<Void> submission = manager.submit("report-worker", "task-" + current,
                        () -> {
                            try {
                                TimeUnit.SECONDS.sleep(sleepSeconds);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                            System.out.println("report task " + current + " executed for " + sleepSeconds + "s");
                        });
                if (!submission.isAccepted()) {
                    System.out.println("report task " + current + " rejected: "
                            + submission.getStatus() + " - " + submission.getMessage());
                }
                Thread.sleep(random.nextInt(500) + 50);
            }
        };
    }
}
