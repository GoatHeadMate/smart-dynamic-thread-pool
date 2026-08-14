package com.YJ1ng.threadpool.benchmark;

import com.YJ1ng.threadpool.sdk.common.ResizableCapacityLinkedBlockingQueue;
import com.YJ1ng.threadpool.sdk.common.queue.PermitResizableBlockingQueue;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Group;
import org.openjdk.jmh.annotations.GroupThreads;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** 直接测量三种队列的生产者/消费者竞争，不包含任务状态机和 Future 成本。 */
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 10, time = 2)
@Fork(3)
@State(Scope.Group)
public class QueueContentionBenchmark {

    @Param({"ARRAY", "LOCKED", "PERMIT"})
    public String implementation;

    private BlockingQueue<Integer> queue;
    private final AtomicLong sequence = new AtomicLong();

    @Setup(Level.Trial)
    public void setup() {
        switch (implementation) {
            case "ARRAY":
                queue = new ArrayBlockingQueue<Integer>(1_024);
                break;
            case "LOCKED":
                queue = new ResizableCapacityLinkedBlockingQueue<Integer>(1_024);
                break;
            case "PERMIT":
                queue = new PermitResizableBlockingQueue<Integer>(1_024);
                break;
            default:
                throw new IllegalArgumentException("unknown implementation: " + implementation);
        }
    }

    @Benchmark
    @Group("queue")
    @GroupThreads(4)
    public void producer() throws InterruptedException {
        queue.put((int) sequence.incrementAndGet());
    }

    @Benchmark
    @Group("queue")
    @GroupThreads(4)
    public void consumer() throws InterruptedException {
        queue.take();
    }

    @TearDown(Level.Iteration)
    public void clear() {
        queue.clear();
    }
}
