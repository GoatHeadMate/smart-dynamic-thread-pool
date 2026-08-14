# 动态线程池性能优化详细设计

> 文档状态：详细设计（先基准验证，再分阶段实施）
>
> 适用项目：`smart-dynamic-thread-pool`
>
> 对比基线：`D:\Java文件\Dynamic Thread Pool`
>
> 基线环境：Java 17 生产语义；当前同机参考测试使用 Java 21.0.2、Windows 11、8 个逻辑处理器
>
> 构建工具：`E:\Softwares\apache-maven-3.9.16`
>
> 最后更新：2026-08-14

## 1. 摘要

本设计的目标不是追求脱离业务语义的最高跑分，而是在保留以下能力的前提下，消除当前版本在超短 CPU 任务上的性能差距：

1. 任务状态机以及 `execute()` 异常后的 ACCEPTED/REJECTED 语义判定。
2. `TaskResultFuture` 的结果写权限隔离和完成回调隔离。
3. `ErrorPropagatingFutureTask` 对 JVM 级错误的传播。
4. 任务防重、超时、取消、MDC 和线程上下文清理。
5. 优雅停机、执行器恢复和 Agent 自愈诊断需要的任务证据。
6. 运行期 core/max/queue 动态调整。

优化采用四层方案：

- 第一层：建立可重复、可比较、可回归的 JMH/JFR 基准，不再依赖一次性循环测试做结论。
- 第二层：减少默认任务路径中可以证明无语义影响的对象分配和重复适配。
- 第三层：把工作队列策略按池分为 `RESIZABLE` 和 `ARRAY`，让动态能力与超短 CPU 性能可以显式选择。
- 第四层：实验性引入基于容量许可的可伸缩队列；只有通过并发正确性和性能门槛后才替换当前实现。

推荐结论：首期不直接重写全部队列，也不删除结果发布隔离。先落地基准模块、默认元数据复用和队列类型配置；实验性队列在数据证明有效前不设为默认值。

## 2. 问题定义

### 2.1 用户目标

用户要求“当前线程池性能不要比原项目下降”。该目标需要拆分为四个可测维度：

| 维度 | 说明 | 不能用什么代替 |
|---|---|---|
| 提交性能 | `submit()` 调用吞吐和 p50/p95/p99 延迟 | 不能只看任务完成吞吐 |
| 执行性能 | 工作线程从队列取任务、执行、收敛结果的吞吐 | 不能只看入队速度 |
| 尾延迟 | 高并发、高队列水位、慢回调下的 p99/p999 | 不能只看平均值 |
| 资源效率 | 每任务分配、GC、锁竞争、线程和堆占用 | 不能只看 ops/s |

### 2.2 错误前提修正

“性能不要下降”不能解释为每个微基准都必须绝对更快：

- 当前项目比原项目增加了运行任务证据、自愈提示、动态队列容量和更大的结果发布容量，功能并不完全等价。
- `ArrayBlockingQueue` 和链式可伸缩队列具有不同的内存、锁和动态能力，不存在所有负载下都占优的实现。
- 毫秒级 I/O 任务主要受业务耗时和下游容量控制；几十微秒以内的 CPU 任务才会放大线程池固定开销。
- 更高的接纳吞吐可能更快地压垮下游。接纳能力、业务吞吐和系统稳定性必须分别衡量。

因此，本设计采用“同语义不回退、典型负载不回退、特殊能力显式付费”的验收原则。

## 3. 当前基线与证据等级

### 3.1 同机参考测试结果

参考测试统一使用 8 个工作线程、队列容量 10000、结果发布容量 64、512 MB 堆。为减少 JIT 干扰，结论使用预热后多轮结果的中位趋势。

| 场景 | 当前版本 | 原项目 | 当前版本相对结果 |
|---|---:|---:|---:|
| 单提交者提交吞吐 | 约 135 万次/秒 | 约 40.7 万次/秒 | 约 3.3 倍 |
| 4 提交者提交吞吐 | 约 92.8 万次/秒 | 约 37.1 万次/秒 | 约 2.5 倍 |
| 4 提交者提交 p99 | 约 4.6 微秒 | 约 51.4 微秒 | 降低约 91% |
| 极短门控任务端到端吞吐 | 约 38.5 万次/秒 | 约 21.2 万次/秒 | 约 1.8 倍 |
| 30000 次循环 CPU 任务 | 约 7.26 万次/秒 | 约 8.54 万次/秒 | 低约 15% |
| 100000 次循环 CPU 任务 | 约 3.71 万次/秒 | 约 3.91 万次/秒 | 低约 5% |
| 毫秒级阻塞任务 | 约 514 次/秒 | 约 513 次/秒 | 基本一致 |
| 8000 个阻塞任务突发 | 接收 8000 | 接收 64 | 当前容量更高 |

这些数据只能作为定位线索，不作为最终发布门禁，原因如下：

- 测试不是 JMH，仍可能受 JVM 编译、Windows 调度、GC 和电源策略影响。
- 两者工作队列实现不同。
- 8000 个任务测试比较的是默认容量策略，不是同容量吞吐。
- AgentScope 和 Healing Probe 默认关闭，未计入上述核心数据面测试。

### 3.2 已证实事实

| 事实 | 当前代码依据 | 性能含义 |
|---|---|---|
| 当前提交门禁不在 RUNNING 稳态进入生命周期锁 | `DynamicThreadPoolManagerImpl.beginSubmission()` | 降低并发提交锁竞争 |
| 原项目提交前后进入代次级 `synchronized` | 原项目 `SmartThreadPoolUtil.beginSubmission/endSubmission` | 并发提交 p99 容易被放大 |
| 当前匿名任务使用原子序号 | `TaskIdentity.anonymous()` | 避免 UUID 字符串和随机数成本 |
| 当前工作队列在 `offer()` 外层再次加锁 | `ResizableCapacityLinkedBlockingQueue` | 生产者需要容量锁和 LBQ 内部锁 |
| 原项目工作队列是 `ArrayBlockingQueue` | 原项目 `createPool()` | 固定数组、不能在线修改容量 |
| 当前每任务创建 `TaskRecoveryHints` | `TaskSubmitter` | 默认任务也承担一个额外对象 |
| 当前 `Runnable` 提交会先构造 `TaskOptions` 和 `Callable` 适配器 | `TaskSubmitter.submit(... Runnable)` | 高频 Runnable 路径存在可消除分配 |
| 当前结果发布容量默认按 max+queue 推导，硬上限 65536 | `PoolFactory.computeCompletionCapacity()` | 提高突发接纳，也提高最坏在途内存 |
| Healing Probe 默认关闭；开启后默认每 5 秒独立采样 | `HealingProbeProperties`、`HealingProbeService` | 不在普通任务提交热路径 |
| HarnessAgent 仅在事件诊断时调用 | `AgentScopeHealingPlanAgent.invokeHarness()` | 不应为了任务吞吐修改 Agent 代码 |

### 3.3 尚未证实的推测

以下内容必须通过消融基准和 JFR 证明，不能直接当作根因：

1. 超短 CPU 任务差距主要来自可伸缩队列的双重同步。
2. `TaskRecoveryHints`、取消 lambda 和 Runnable 适配器是主要分配来源。
3. 当前完成执行器线程数量限制了超短任务结果收敛。
4. 链式队列节点分配导致可见 GC 压力。

其中第 3 项风险较高。增加完成线程可能改变同步回调的并发程度、顺序体验和资源隔离，不能只因为跑分提高就调整。

## 4. 优化目标与非目标

### 4.1 目标

1. 保留当前版本相对原项目的提交吞吐和并发 p99 优势。
2. `ARRAY` 队列模式下，使超短 CPU 任务达到原项目吞吐的 97% 以上。
3. 默认 `RESIZABLE` 模式下，使 100000 次循环 CPU 任务达到原项目吞吐的 95% 以上，且不低于优化前当前版本。
4. 毫秒级阻塞任务吞吐相对优化前下降不超过 1%。
5. 默认任务路径减少可证实的对象分配和锁等待。
6. Probe 关闭时不增加任何调度线程；开启后的正常采样 CPU 目标仍低于 1%。
7. 所有性能优化均具备配置回退或版本回退路径。

### 4.2 非目标

- 不把原生 `ThreadPoolExecutor` 吞吐作为功能等价目标。
- 不移除任务状态机、超时、MDC、上下文清理和结果发布隔离。
- 不引入对象池复用 `TaskHandle`、Future 或 Runnable；对象池会引入 ABA、残留引用和清理风险。
- 不在运行期替换一个非空执行器的队列实现。
- 不让 AgentScope 参与每次提交、调度或扩缩容决策。
- 首期不优化 Java 8 兼容；实现和验证以 Java 17 语义为准。

## 5. 不可破坏的正确性约束

性能提交必须同时满足以下约束：

### 5.1 提交语义

- 只有业务代码确定未开始时，`execute()` 失败才能回滚为拒绝。
- 如果任务已经开始，必须保持 ACCEPTED，不能因为提交线程收到异常而重复执行业务。
- 同池同业务 Key 并发提交最多一个完整句柄进入执行器。
- 停机切换后不得有未登记提交穿过关闭屏障。

### 5.2 结果语义

- 调用方不能通过 `complete`、`completeExceptionally`、`obtrudeValue` 或 `obtrudeException` 伪造根结果。
- 完成前注册的非异步回调不能默认占用业务工作线程。
- 许可必须在句柄对其他线程可见之前取得，并且最多归还一次。
- 致命错误必须在资源收敛后传播到线程边界。

### 5.3 队列语义

- 未发生缩容时，成功入队的任务数不得超过配置容量。
- 缩容到小于当前队列长度时，不删除已有任务；在长度降到新容量以下前拒绝或阻塞新任务。
- `offer`、`put`、定时 `offer`、`take`、`poll`、`remove`、`drainTo`、`clear` 和 `purge` 都必须保持容量账本一致。
- 任务不能丢失、重复出队或因容量调整永久失去唤醒。

### 5.4 动态调参语义

- `RESIZABLE` 队列允许在线修改容量。
- `ARRAY` 队列只允许在线调整 core/max/timeout；修改队列容量必须明确返回不支持。
- 队列类型是启动期配置，不能在线切换。
- 自愈策略不得向固定队列发出队列容量调整动作。

## 6. 总体优化架构

```mermaid
flowchart LR
    API["提交 API"] --> GATE["无锁稳态提交门禁"]
    GATE --> META["默认元数据复用"]
    META --> PERMIT["结果发布许可"]
    PERMIT --> TRACK["状态机与任务追踪"]
    TRACK --> QF["WorkQueueFactory"]
    QF --> SQ["SYNCHRONOUS\nqueue-capacity=0"]
    QF --> RQ["RESIZABLE\n默认动态模式"]
    QF --> AQ["ARRAY\n超短 CPU 模式"]
    SQ --> EXEC["ThreadPoolExecutor"]
    RQ --> EXEC
    AQ --> EXEC
    EXEC --> PUB["隔离的结果发布器"]

    BENCH["JMH/JFR/JCStress"] --> GATE
    BENCH --> META
    BENCH --> RQ
    BENCH --> AQ
    BENCH --> PUB
```

核心选择不是全局替换一种队列，而是按线程池负载类型选择：

| 模式 | 适用负载 | 优点 | 代价 |
|---|---|---|---|
| `RESIZABLE` | 通用业务池、需要在线调参、自愈扩缩容 | 支持在线容量调整 | 链式节点和额外容量账本 |
| `ARRAY` | 大量超短 CPU 任务、容量固定 | 预分配数组、内存局部性好 | 不能在线修改队列容量 |
| `SYNCHRONOUS` | 不允许排队、直接扩线程或拒绝 | 无队列积压 | 对瞬时抖动敏感 |

## 7. Maven 模块与软件包设计

### 7.1 新增基准模块

新增只用于测试和性能发布门禁的模块：

```text
smart-dynamic-thread-pool-benchmark
├── pom.xml
├── src/main/java/com/YJ1ng/threadpool/benchmark
│   ├── SubmitPathBenchmark.java
│   ├── ExecutionPathBenchmark.java
│   ├── CompletionPathBenchmark.java
│   ├── QueueContentionBenchmark.java
│   ├── ProbeOverheadBenchmark.java
│   └── support
│       ├── BenchmarkPoolFactory.java
│       ├── OriginalPoolAdapter.java
│       ├── CurrentPoolAdapter.java
│       └── ResultWriter.java
└── src/main/resources
    └── logback-benchmark.xml
```

要求：

- 依赖 `smart-dynamic-thread-pool-starter`，不被任何生产模块依赖。
- JMH 作为提议的固定工具版本使用，不宣称所选版本是外部最新版本。
- 原项目基线只作为不可变测试夹具，不进入生产包；记录原始文件 SHA-256，防止基线漂移。
- 基准结果输出 JSON/CSV，不把控制台截图作为唯一证据。
- 默认 Maven `test/package` 只编译基准，不自动运行长时间测试；长时间运行通过 benchmark 模块 README 中的 `java -jar` 命令显式执行。

### 7.2 Starter 新增或调整的软件包

```text
com.YJ1ng.threadpool.sdk
├── domain
│   ├── QueueType.java                       新增
│   ├── PoolDefinition.java                  增加 queueType，保留旧构造器
│   ├── PoolSnapshot.java                    增加 queueType/queueResizable
│   ├── TaskOptions.java                     增加内部默认实例复用入口
│   └── TaskRecoveryHints.java               增加 CONSERVATIVE 单例
├── common
│   ├── ResizableCapacityLinkedBlockingQueue.java  兼容保留
│   └── queue
│       ├── CapacityAdjustableQueue.java      新增接口
│       └── PermitResizableBlockingQueue.java 实验性实现
└── service.impl
    ├── WorkQueueFactory.java                 新增，集中选择队列
    ├── PoolFactory.java                      委托 WorkQueueFactory
    ├── PoolQuerySupport.java                 面向接口调整容量
    ├── TaskSubmitter.java                    默认元数据与 Runnable 快路径
    └── TaskHandle.java                       保持状态机，不做激进合并
```

### 7.3 并发验证包

普通单元测试放入 Starter：

```text
smart-dynamic-thread-pool-starter/src/test/java/com/YJ1ng/threadpool/sdk
├── common/queue
│   ├── PermitResizableBlockingQueueTest.java
│   └── QueueCapacityResizeRaceTest.java
└── service/impl
    ├── QueueTypeCompatibilityTest.java
    ├── SubmissionShutdownRaceTest.java
    └── PerformanceSemanticRegressionTest.java
```

JCStress 测试建议放在独立 profile 或独立测试模块，避免普通单元测试被长时间并发测试拖慢。

## 8. 优化一：建立可信性能基线

### 8.1 为什么必须先做

当前参考数据能够说明“有优化空间”，但不能回答以下问题：

- CPU 差距来自工作队列、任务元数据、MDC 还是结果发布？
- 差距在 Linux/TongWeb、生产 JDK、不同核数下是否仍存在？
- 吞吐提升是否伴随更差的 p99、更多分配或更多慢回调并发？
- 大结果容量是否只提高接纳，还是造成更严重的 GC 和尾延迟？

因此，任何生产代码改动前先建立可重复基线。

### 8.2 JMH 测试矩阵

| 变量 | 测试值 |
|---|---|
| 提交线程数 | 1、4、16 |
| 工作线程数 | 1、8、32 |
| 队列水位 | 0%、50%、90%、满载 |
| 工作队列 | 原项目 ARRAY、当前 RESIZABLE、新 ARRAY、实验 PERMIT_RESIZABLE |
| 任务类型 | no-op 门控、30000 CPU、100000 CPU、1 ms 阻塞、10 ms 阻塞 |
| 业务 Key | 无 Key、有唯一 Key、冲突 Key |
| 超时 | 关闭、开启但不触发、触发 |
| MDC | 空、3 个键、10 个键 |
| 自愈提示 | 默认保守提示、完整提示 |
| 完成回调 | 无回调、轻回调、慢回调 |
| 结果容量 | 64、max+queue、显式小容量 |
| Probe | 关闭、5 秒采样、100 毫秒压力采样 |

### 8.3 推荐 JMH 参数

首版建议：

```text
forks = 3
warmupIterations = 5
measurementIterations = 10
warmupTime = 1s
measurementTime = 2s
mode = Throughput + SampleTime
timeUnit = MICROSECONDS
```

高抖动场景增加 fork 或测量时间，不通过人为删除不利数据得到结论。

### 8.4 JFR 与分配分析

每个主要场景至少采集：

- CPU 火焰图或方法采样。
- `jdk.ObjectAllocationInNewTLAB` 和 `jdk.ObjectAllocationOutsideTLAB`。
- `jdk.JavaMonitorEnter`、`jdk.ThreadPark`。
- GC pause、allocation rate、live set。
- 线程池工作线程和完成线程的 CPU 时间。

JMH 同时启用 `-prof gc`。Windows 上不把只适用于 Linux 的 perf 事件作为强制门禁；Linux 生产环境补充 perf/async-profiler。

### 8.5 基线保存

```text
docs/performance/
├── baselines/
│   ├── <date>-<git-commit>-jdk17-windows.json
│   └── <date>-<git-commit>-jdk17-linux.json
├── comparisons/
│   └── <candidate-commit>-vs-<baseline-commit>.md
└── README.md
```

每份结果必须记录：

- 当前 Git commit 和工作区是否干净。
- JDK vendor/version、Maven、OS、CPU、内存。
- JVM 参数、队列配置、完成容量和 Probe 状态。
- 原项目夹具哈希。
- 每个 fork 的原始数据，不只保留平均值。

### 8.6 固定命令

所有 Maven 命令必须使用用户指定版本：

```bash
/e/Softwares/apache-maven-3.9.16/bin/mvn.cmd \
  -pl smart-dynamic-thread-pool-benchmark -am clean verify
```

运行基准示例：

```bash
java -jar smart-dynamic-thread-pool-benchmark/target/benchmarks.jar \
  -f 3 -wi 5 -i 10 -rf json -rff target/jmh-result.json
```

## 9. 优化二：低风险对象分配优化

### 9.1 复用默认 `TaskRecoveryHints`

当前每次提交都会创建一个 `TaskRecoveryHints` record，即使全部字段都是默认值。

需要区分两种现有语义：`TaskHandle` 收到 null hints 时使用 `taskType="unknown"` 的保守提示；普通 `TaskOptions` 没有填写 taskType 时，当前快照中的 taskType 是 null。优化不能把二者静默合并。

设计：

```java
public record TaskRecoveryHints(...) {
    public static final TaskRecoveryHints CONSERVATIVE =
            new TaskRecoveryHints("unknown", null, TaskPriority.NORMAL,
                    false, false, false);
    public static final TaskRecoveryHints DEFAULT_OPTIONS =
            new TaskRecoveryHints(null, null, TaskPriority.NORMAL,
                    false, false, false);

    public static TaskRecoveryHints conservative() {
        return CONSERVATIVE;
    }
}
```

`TaskHandle` 的 null fallback 使用 `CONSERVATIVE`；`TaskSubmitter` 增加工厂判断：只有 taskType、downstream、非 NORMAL 优先级或任一安全标记非默认时才创建新对象，否则引用 `DEFAULT_OPTIONS`。

正确性依据：record 不可变，单例不存在任务间状态污染；两个单例分别保留当前 unknown/null 的诊断差异。

### 9.2 复用空 `TaskOptions`

增加不可变默认实例：

```java
private static final TaskOptions DEFAULT = new TaskOptions(new Builder());

public static TaskOptions defaults() {
    return DEFAULT;
}
```

当 Callable API 的 options 为 null 时直接复用，不再创建 Builder 和 TaskOptions。

注意：不能复用包含业务 Key、任务名称或超时覆盖值的实例。

### 9.3 Runnable 专用提交路径

当前 Runnable API 的路径为：

```text
Runnable -> TaskOptions.Builder -> TaskOptions -> Callable 适配器 -> 通用提交
```

改为内部不可变字段视图：

```text
Runnable -> submitNormalized(taskName, taskKey, DEFAULT_HINTS, runnableAdapter)
Callable + TaskOptions -> normalize -> submitNormalized(...)
```

`submitNormalized` 只接收已经归一化的值，不暴露为公共 API。这样可以消除 Runnable 路径中的 Builder 和 TaskOptions，但仍会保留执行 Runnable 所需的适配器，除非后续通过统一内部任务接口继续优化。

### 9.4 取消 lambda 的处理

当前 `Submission` 和 `TaskResultFuture` 都持有取消链路，Accepted Submission 还会创建捕获 `TaskHandle` 的取消 lambda。

该项只列为 P2 候选，不在首期修改。原因：

- 去掉 lambda 需要改变 `Submission` 与 `TaskResultFuture` 的包间取消接口。
- 取消隔离语义比一次小对象分配更重要。
- 必须先用 JFR 证明它是可见分配热点。

如果确认为热点，应增加窄接口 `IsolatedTaskCancellation`，由 `TaskResultFuture` 实现，`Submission.cancel()` 通过接口调用；不能退回直接 `CompletableFuture.cancel()`。

### 9.5 明确不做的分配优化

- 不复用 `TaskHandle`。
- 不复用 `CompletableFuture`。
- 不缓存携带业务 Key 的 `TaskIdentity`。
- 不跨任务复用 `CompletionRunnable`。
- 不为了避免 MDC Map 分配而共享可变 MDC。

## 10. 优化三：队列类型按池配置

### 10.1 新增枚举

```java
public enum QueueType {
    RESIZABLE,
    ARRAY
}
```

`queue-capacity=0` 时始终使用 `SynchronousQueue`，`queue-type` 不参与选择。

### 10.2 配置示例

```yaml
dynamic:
  thread:
    pool:
      pools:
        io-worker:
          core-size: 16
          max-size: 32
          queue-capacity: 500
          queue-type: RESIZABLE
        cpu-worker:
          core-size: 8
          max-size: 8
          queue-capacity: 128
          queue-type: ARRAY
```

默认值保持 `RESIZABLE`，原因是现有系统已经承诺运行期队列容量调整。把默认值直接改为 `ARRAY` 会造成静默功能回退。

### 10.3 `PoolDefinition` 兼容

- 保留现有构造器，内部默认 `QueueType.RESIZABLE`。
- 新增带 `QueueType` 的构造器。
- null 统一归一化为 `RESIZABLE`。
- `PoolFactory.validate()` 校验未知配置并在启动阶段失败，不在首次提交时才报错。

### 10.4 `WorkQueueFactory`

```java
final class WorkQueueFactory {
    static BlockingQueue<Runnable> create(PoolDefinition definition) {
        if (definition.queueCapacity == 0) {
            return new SynchronousQueue<Runnable>();
        }
        if (definition.queueType == QueueType.ARRAY) {
            return new ArrayBlockingQueue<Runnable>(definition.queueCapacity);
        }
        return createResizable(definition.queueCapacity);
    }
}
```

`PoolFactory` 不再直接判断具体队列类。

### 10.5 动态修改规则

| 当前队列 | 请求 queueCapacity | 行为 |
|---|---:|---|
| RESIZABLE | 大于 0 且不同 | 在线调整 |
| RESIZABLE | 0 | 保持不变，兼容当前 API |
| ARRAY | 等于当前容量 | 视为幂等成功 |
| ARRAY | 大于 0 且不同 | 返回明确“不支持在线调整” |
| SYNCHRONOUS | 大于 0 | 不支持；不能在线换队列 |

禁止为了支持固定队列在线扩容而创建新执行器并搬运队列。搬运期间会引入任务顺序、取消、超时、重复执行和停机竞态，风险远高于收益。

### 10.6 快照与控制面兼容

`PoolSnapshot` 和注册中心实体增加：

```text
queueType: RESIZABLE | ARRAY | SYNCHRONOUS
queueResizable: true | false
```

兼容规则：

- 老节点未上报 `queueType` 时按 `RESIZABLE` 展示，但控制面执行前必须读取目标节点实时能力。
- Healing Agent 生成候选计划时只能把 `queueResizable=true` 的池作为队列调整目标。
- Probe 收到固定队列调整命令时返回确定性错误，不尝试降级执行。

## 11. 优化四：实验性许可型可伸缩队列

### 11.1 当前实现的开销模型

当前 `ResizableCapacityLinkedBlockingQueue.offer()`：

```text
capacityLock.lock
  -> size
  -> LinkedBlockingQueue.offer
       -> 内部 putLock
       -> 分配链表 Node
capacityLock.unlock
```

优点是容量检查与入队不会并发突破上限，逻辑简单。缺点是所有生产者先在外层容量锁串行化，然后再进入 LBQ 内部生产者锁。

### 11.2 候选实现

新增 `PermitResizableBlockingQueue<E>`：

```text
AbstractQueue<E>
  implements BlockingQueue<E>, CapacityAdjustableQueue

delegate = unbounded LinkedBlockingQueue<E>
capacityPermits = ResizableSemaphore
capacity = volatile int
resizeLock = ReentrantLock       // 仅冷路径 resize 使用
```

热路径不使用额外生产者互斥锁：

```java
boolean offer(E element) {
    if (!capacityPermits.tryAcquire()) {
        return false;
    }
    boolean enqueued = false;
    try {
        enqueued = delegate.offer(element);
        return enqueued;
    } finally {
        if (!enqueued) {
            capacityPermits.release();
        }
    }
}
```

出队后归还许可：

```java
E take() throws InterruptedException {
    E element = delegate.take();
    capacityPermits.release();
    return element;
}
```

### 11.3 扩容算法

```text
resizeLock.lock
delta = newCapacity - oldCapacity
capacity = newCapacity
capacityPermits.release(delta)
resizeLock.unlock
```

先发布容量字段、后增加许可，只会造成极短暂的保守拒绝，不会突破容量。

### 11.4 缩容算法

`ResizableSemaphore` 暴露受控的 `reducePermits`：

```text
resizeLock.lock
delta = oldCapacity - newCapacity
capacityPermits.reduce(delta)
capacity = newCapacity
resizeLock.unlock
```

Semaphore 允许可用许可为负数。当已有/已预留元素多于新容量时，后续出队释放先偿还负许可；在可用许可恢复为正数之前，新 `offer` 失败。已有任务不会被删除。

### 11.5 线性化点

| 操作 | 线性化点 |
|---|---|
| `offer` 成功 | 成功取得容量许可 |
| `offer` 失败 | `tryAcquire` 观察到无许可 |
| `take/poll` | delegate 成功移除元素 |
| 扩容 | 新许可被 release |
| 缩容 | 许可被 reduce |

缩容并发前已经取得许可的生产者可以在缩容后完成入队，其提交在线性化意义上发生在缩容之前，符合“已有任务不删除”的语义。

### 11.6 必须覆盖的 BlockingQueue 方法

不能只覆写 `offer` 和 `take`。以下所有移除路径都必须准确归还许可：

- `poll()`
- `poll(timeout, unit)`
- `take()`
- `remove(Object)`
- `drainTo(Collection)`
- `drainTo(Collection, int)`
- `clear()`
- `removeIf()`
- `removeAll()`
- `retainAll()`
- `ThreadPoolExecutor.purge()` 可能触发的集合删除路径

`put()` 和定时 `offer()` 使用 Semaphore 的可中断等待，不再采用固定 1 ms `parkNanos` 轮询。

### 11.7 `drainTo` 异常安全

不能简单执行 `n = delegate.drainTo(target); release(n)`。如果目标集合在中途抛异常，队列可能已经移出部分元素但方法没有返回 n，造成许可泄漏。

正确实现应逐个 poll，并在每个元素离开队列后于 finally 中归还许可：

```java
while (transferred < maxElements) {
    E element = delegate.poll();
    if (element == null) {
        break;
    }
    try {
        target.add(element);
        transferred++;
    } finally {
        capacityPermits.release();
    }
}
```

### 11.8 Iterator 与批量删除

弱一致 Iterator 的 `remove()` 很容易在并发移除时重复归还许可。首版策略：

- Iterator 提供弱一致读取，但 `Iterator.remove()` 明确为不支持的可选操作。
- 队列自身覆写 `removeIf/removeAll/retainAll`，通过队列的 `remove(Object)` 路径完成许可归还。
- 必须验证目标 JDK 的 `ThreadPoolExecutor.purge()` 能通过覆写的批量删除工作。

如果这一策略与 JDK 或现有调用不兼容，实验实现不得进入默认路径。

### 11.9 为什么只是实验候选

许可型实现减少了生产者外层锁，但每次消费者出队会多一次 Semaphore CAS。它可能改善多生产者提交，也可能降低极短 CPU 任务的消费侧吞吐。因此必须通过以下消融比较决定：

```text
当前 LOCKED_RESIZABLE
候选 PERMIT_RESIZABLE
固定 ARRAY
原项目 ARRAY
```

只有候选实现同时满足正确性门禁，并在至少两个目标环境中优于当前实现，才设为默认 `RESIZABLE` 后端。否则保留当前实现，使用按池 `ARRAY` 解决特殊 CPU 负载。

## 12. 优化五：完成路径与状态机的保护性优化

### 12.1 保持完成线程隔离

禁止增加“没有回调时直接在业务线程 complete”的自适应快路径。`CompletableFuture` 没有可靠公开 API 判断未来是否会出现同步依赖阶段；直接完成会改变回调执行线程，破坏当前隔离承诺。

### 12.2 完成线程数量

当前完成执行器 core=2、max=4。调整前必须分别测试：

- 无回调。
- 大量轻回调。
- 慢回调。
- 回调嵌套提交。
- 停机与完成执行器拒绝。

只有结果发布队列成为 JFR 明确瓶颈且慢回调隔离仍满足资源上限时，才增加可配置项。默认线程数首期保持不变。

### 12.3 状态原子量不合并

`TaskHandle` 中 state、outcome、cleanup、workerFuture、timeoutFuture 和 completionPermit 各自解决不同竞态。首期不把它们合并成位字段，也不替换为普通 volatile。

如果 JFR 显示这些 CAS 是主要瓶颈，必须先写 JCStress 状态机模型，再评估合并；不能直接以“减少对象”为理由修改。

### 12.4 时间戳保留

submitted/start/finish/lastStateChange 是自愈证据链的一部分。不能为了超短任务跑分默认关闭。可以评估把同一次状态变更的 `System.nanoTime()` 结果复用，但不能降低时间语义。

## 13. 结果容量与内存优化

### 13.1 当前行为

`completion-capacity=0` 时，容量按所有池的 `maxSize + queueCapacity` 推导，硬上限 65536。该设计解决了原项目固定 64 导致大队列形同虚设的问题，但也扩大了最坏在途对象数。

### 13.2 风险

每个已接纳任务至少持有：

- `TaskHandle`
- `TaskIdentity`
- `TaskResultFuture`
- cancellation controller
- worker FutureTask/Runnable
- runningTasks 节点
- 工作队列节点（链式队列）
- 可选 MDC Map、timeout Future、回调依赖链

因此 65536 是保护性硬上限，不是推荐生产默认值。真实内存不能通过对象字段静态相加准确推导，必须用 JFR/JOL 或 live-set 压测测量。

### 13.3 优化方案

1. 保留自动推导，避免重新引入固定 64 的功能缺陷。
2. 启动日志和快照增加容量来源：`AUTO` 或 `EXPLICIT`。
3. 文档要求生产环境根据堆和下游能力显式设置 `completion-capacity`。
4. 基准增加 1000、10000、50000 个阻塞任务的 live-set 和 GC 测试。
5. 当自动容量达到硬上限时输出一次明确 warning，不在每次提交重复记录。
6. 不基于 `Runtime.maxMemory()` 自动拍脑袋修改容量；任务闭包和 MDC 大小不可预测。

## 14. Probe 与 HarnessAgent 性能边界

### 14.1 Probe

Probe 默认关闭。开启后应保持：

- 使用独立单线程调度器。
- 正常采样只读取池级快照和 JVM 轻量指标。
- 线程栈、运行任务详情只在事件证据阶段按限额采集。
- 不在业务提交、执行、完成路径同步上报 HTTP。
- 控制面不可用时不阻塞业务线程池。

增加基准：

| 场景 | 指标 |
|---|---|
| Probe 关闭 | 不创建 probe 调度线程，不产生采样分配 |
| 5 秒正常采样 | 业务吞吐差异、Probe CPU、单次采样耗时 |
| 100 ms 压力采样 | 极限开销，只用于找上限 |
| 100 个池 | 快照遍历成本和分配 |
| 10000 个运行任务 | 事件证据采集上限是否生效 |

### 14.2 HarnessAgent

HarnessAgent 只在事件到达控制面后运行，不进入核心线程池数据面。性能优化不得：

- 把模型调用放到业务 JVM 的工作线程池。
- 把每次快照都发送给模型。
- 为降低诊断延迟放宽工具、轮数或并发边界。

Agent 侧关注的是事件处理容量和隔离，不计入 `submit()` 微基准。

## 15. 正确性测试设计

### 15.1 队列单元测试

| 测试 | 预期 |
|---|---|
| 容量 N 并发 offer N+1 | 成功数不超过 N |
| 满队列后 take | 恢复一个可用容量 |
| put 被中断 | 不泄漏许可，不入队 |
| timed offer 超时 | 不泄漏许可 |
| 扩容 | 新增容量立即可用 |
| 缩容低于当前 size | 不删除已有元素，新 offer 失败 |
| size 降到新容量以下 | offer 恢复成功 |
| remove/clear/drainTo | 每个移出元素恰好归还一次 |
| drainTo 目标集合抛异常 | 已移出元素的许可仍归还 |
| purge 取消任务 | 队列和许可一致 |

### 15.2 并发压力测试

- 32 个生产者、32 个消费者、1 个随机 resize 线程。
- 连续扩容/缩容 10 万次。
- 每个任务携带唯一序号，最终校验无丢失、无重复。
- 注入中断、remove、purge、clear 和 drainTo。
- 超时后校验所有线程退出，没有永久 park。

### 15.3 JCStress 场景

1. offer 与 shrink 并发。
2. offer 与 clear 并发。
3. take 与 expand 并发。
4. put 中断与 shrink 并发。
5. `execute()` 入队与取消并发。
6. beginSubmission 与 shutdown 状态切换。
7. 任务开始与 execute 抛异常并发。
8. 结果发布、取消和完成许可归还并发。

### 15.4 兼容测试

- 未配置 `queue-type` 的旧 YAML 行为不变。
- 旧 `PoolDefinition` 构造器行为不变。
- 老注册中心数据缺少 queueType 时能读取。
- ARRAY 池修改 core/max 正常，修改 queue 明确失败。
- RESIZABLE 池所有现有动态调参和自愈恢复测试继续通过。

## 16. 性能验收门槛

### 16.1 比较规则

- 使用至少 3 个 JMH fork 的中位值。
- 比较同机器、同 JDK、同 JVM 参数、同电源计划结果。
- 首轮发布至少覆盖 Windows 开发环境和 Linux 生产等价环境。
- 差异小于 3% 且置信区间明显重叠时，结论写为“无显著差异”，不宣称提升。
- 吞吐、p99 和分配三项必须一起判断。

### 16.2 硬门槛

| 指标 | 门槛 |
|---|---|
| 单提交者吞吐 | 不低于优化前当前版本的 95% |
| 4/16 提交者吞吐 | 不低于优化前当前版本的 95% |
| 提交 p99 | 不高于优化前当前版本的 110% |
| ARRAY 短 CPU 端到端 | 不低于原项目同配置的 97% |
| RESIZABLE 100000 CPU 端到端 | 不低于原项目的 95%，且不低于优化前当前版本 |
| 1 ms/10 ms 阻塞任务 | 不低于优化前当前版本的 99% |
| 每任务分配 | 不得高于优化前；目标减少默认 hints/options 分配 |
| 满载拒绝 | 不得突破配置容量 |
| Probe 关闭 | 核心吞吐无可测回退 |
| Probe 5 秒采样 | 正常负载 CPU 目标小于 1% |

任何正确性测试失败都直接否决性能结果。

## 17. 分阶段实施计划

### 阶段 0：冻结基线

交付物：

- `smart-dynamic-thread-pool-benchmark` 模块。
- 原项目不可变 adapter/fixture 和哈希记录。
- 当前 commit 的 Windows、Linux 基线 JSON。
- JFR 热点报告。

退出条件：能够解释 CPU 差距主要消耗在哪些方法和对象上。

### 阶段 1：低风险分配优化

改动：

- `TaskRecoveryHints.CONSERVATIVE`。
- `TaskOptions.defaults()`。
- Runnable 内部归一化快路径。
- 空 MDC、空 cleaner 路径保持现有无额外集合分配。

退出条件：全量测试通过，默认任务 B/op 下降，吞吐/尾延迟不回退。

### 阶段 2：队列策略分层

改动：

- `QueueType`。
- `WorkQueueFactory`。
- PoolDefinition/Properties/Snapshot/Registry 兼容扩展。
- ARRAY 动态调参约束。
- Probe/Agent 能力识别。

退出条件：CPU 池使用 ARRAY 达到验收目标，RESIZABLE 行为完全兼容。

### 阶段 3：许可型可伸缩队列实验

改动：

- `CapacityAdjustableQueue`。
- `PermitResizableBlockingQueue`。
- 全部 BlockingQueue 方法和并发验证。
- 启动期后端选择开关。

退出条件：通过 JCStress 和压力测试，并在 Windows/Linux 两个环境都优于 LOCKED 实现。否则不切默认。

### 阶段 4：容量与 Probe 压测

改动：

- 容量来源和硬上限 warning。
- live-set/GC 基准。
- Probe 开关、采样频率和大规模池测试。

退出条件：给出生产 completion-capacity 和 sample-interval 建议区间。

### 阶段 5：灰度发布

1. 先灰度默认 RESIZABLE + 分配优化。
2. CPU 专用池单独启用 ARRAY。
3. 实验 PERMIT 后端只在非关键实例启用。
4. 比较拒绝率、队列等待、任务吞吐、GC、p99、下游错误率。
5. 至少跨过一个真实高峰周期后再扩大范围。

## 18. 配置与回滚设计

### 18.1 配置草案

```yaml
dynamic:
  thread:
    pool:
      completion-capacity: 4096
      performance:
        resizable-queue-implementation: LOCKED   # LOCKED | PERMIT
      pools:
        order-io:
          queue-type: RESIZABLE
          queue-capacity: 500
        pricing-cpu:
          queue-type: ARRAY
          queue-capacity: 128
```

`resizable-queue-implementation` 在实验期默认 `LOCKED`。只有完成门槛后，下一版本才考虑改为 `PERMIT`；保留 `LOCKED` 至少一个兼容版本用于回退。

### 18.2 回滚限制

- 队列类型和队列实现不能在运行期切换。
- 回滚 ARRAY/RESIZABLE/PERMIT 需要受控重启实例。
- 运行期 queue capacity 调整仍可在 RESIZABLE 内回滚。
- 不允许把非空旧队列中的 Runnable 搬运到新队列后继续服务。

### 18.3 快速回滚顺序

1. PERMIT 出现异常：配置退回 LOCKED，滚动重启。
2. ARRAY 不适合某业务：配置退回 RESIZABLE，滚动重启。
3. 容量导致内存压力：降低显式 completion-capacity，并同步调整业务 queue。
4. Probe 开销异常：关闭 healing.enabled；核心线程池继续运行。

## 19. 风险与替代方案

| 风险 | 影响 | 缓解 |
|---|---|---|
| 微基准优化但生产无收益 | 增加复杂度 | JFR 和真实负载回放共同决策 |
| ARRAY 丢失动态队列调整 | 自愈动作失败 | 按池显式选择并上报 queueResizable |
| 许可队列账本泄漏 | 永久拒绝或容量突破 | 覆盖全部移除路径、JCStress、保留 LOCKED 回退 |
| 更高提交吞吐压垮下游 | 错误率上升 | 有界队列、完成许可、准入模式和下游限流 |
| 自动容量过大 | 堆和尾延迟上升 | 显式生产容量、live-set 压测、硬上限告警 |
| 为性能删除隔离语义 | 回调占用业务线程或伪造结果 | 明确列为不可修改约束 |
| 基准环境漂移 | 结论不可比较 | 保存硬件/JDK/JVM/commit 原始元数据 |

替代方案：如果许可型队列没有稳定收益，最终方案保持当前可伸缩队列作为默认，并仅向超短 CPU 池提供 ARRAY。该方案复杂度更低，也能满足按负载选择性能模型的目标。

## 20. 代码审查清单

### 20.1 每个性能提交必须回答

1. 优化的是提交、执行、完成还是观测路径？
2. JFR 证据是什么？
3. 减少了多少 B/op、锁等待或 CPU 样本？
4. 改变了哪些 happens-before 或线性化点？
5. 哪个测试覆盖新的并发竞态？
6. 对取消、超时、停机和 JVM Error 有什么影响？
7. 如何回滚？

### 20.2 禁止合并条件

- 只有一次手写循环跑分，没有 JMH 原始数据。
- 只报告平均吞吐，不报告 p99 和分配。
- 删除状态机或清理逻辑后宣称“性能提升”。
- 队列只覆写 offer/take，遗漏其他集合删除方法。
- ARRAY 模式仍允许控制面下发 queue resize。
- 在 Probe 或 Agent 中加入业务热路径同步调用。
- 性能测试通过但任一竞态、停机或错误传播测试失败。

## 21. 建议的首批开发任务

按风险和收益排序：

1. 创建 JMH 基准模块并冻结当前/原项目基线。
2. 通过 JFR 确认短 CPU 场景的前三个热点。
3. 实现默认 `TaskRecoveryHints` 和空 `TaskOptions` 复用。
4. 实现 Runnable 内部提交快路径。
5. 增加 `QueueType`、`WorkQueueFactory` 和 ARRAY 模式。
6. 扩展 Snapshot、注册中心、Probe 和 Agent 的队列能力字段。
7. 验证 ARRAY 是否已经消除 CPU 差距。
8. 只有 ARRAY 不能满足通用动态池需求时，再实现 PERMIT 队列实验。
9. 最后进行 completion-capacity live-set 和 Probe 开销压测。

## 22. 最终验收定义

本性能优化完成必须同时满足：

- 所有现有功能和并发测试通过。
- Java 17 下状态机、结果隔离、Error 传播和停机语义没有变化。
- 当前提交性能优势保留。
- CPU 专用池可以通过 ARRAY 达到原项目性能水平。
- 默认 RESIZABLE 路径不低于优化前，并尽量收窄对原项目的 CPU 差距。
- I/O/阻塞任务无可见回退。
- Probe/HarnessAgent 仍与业务提交热路径解耦。
- 容量提升没有以不可控堆占用和尾延迟为代价。
- 基准数据、JFR、配置、回滚和灰度结果全部可审计。

达到上述条件后，才能对外表述为“在保留当前智能、自愈和安全语义的前提下，线程池性能相对原项目没有业务可见回退”；在此之前只能表述为阶段性优化结果。
