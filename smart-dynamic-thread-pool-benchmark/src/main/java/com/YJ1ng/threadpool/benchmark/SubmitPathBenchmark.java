package com.YJ1ng.threadpool.benchmark;

import com.YJ1ng.threadpool.sdk.common.queue.ResizableQueueImplementation;
import com.YJ1ng.threadpool.sdk.domain.PoolDefinition;
import com.YJ1ng.threadpool.sdk.domain.QueueType;
import com.YJ1ng.threadpool.sdk.domain.Submission;
import com.YJ1ng.threadpool.sdk.service.impl.DynamicThreadPoolManagerImpl;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Threads;
import org.openjdk.jmh.annotations.Warmup;

import java.util.Collections;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 提交入口基准。每个调用保持有限数量的在途 Future，避免 benchmark 本身把堆填满。
 * 原项目基线通过独立 adapter/夹具运行，不能把两个实现打包进生产模块。
 */
@BenchmarkMode({Mode.Throughput, Mode.SampleTime})
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 10, time = 2)
@Fork(3)
@Threads(1)
@State(Scope.Benchmark)
public class SubmitPathBenchmark {

    @Param({"RESIZABLE", "ARRAY"})
    public String queueType;

    @Param({"LOCKED", "PERMIT"})
    public String resizableImplementation;

    private DynamicThreadPoolManagerImpl manager;
    private Semaphore inFlight;

    @Setup(Level.Trial)
    public void setup() {
        QueueType type = QueueType.valueOf(queueType);
        ResizableQueueImplementation implementation =
                ResizableQueueImplementation.parse(resizableImplementation);
        manager = new DynamicThreadPoolManagerImpl(
                Collections.singletonList(new PoolDefinition(
                        "benchmark", 8, 8, 10_000, type,
                        1L, 0L, false, "benchmark-")),
                5_000L, 1, 65_536, null, null, false, implementation);
        manager.start();
        inFlight = new Semaphore(512);
    }

    @Benchmark
    public boolean submitNoop() {
        inFlight.acquireUninterruptibly();
        Submission<Void> submission = manager.submit("benchmark", null, () -> {
            return null;
        });
        if (!submission.isAccepted()) {
            inFlight.release();
            return false;
        }
        submission.getFuture().whenComplete((value, failure) -> inFlight.release());
        return true;
    }

    @TearDown(Level.Trial)
    public void tearDown() {
        if (manager != null) {
            manager.stop();
        }
    }
}
