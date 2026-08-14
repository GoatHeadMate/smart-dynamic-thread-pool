# smart-dynamic-thread-pool

一个带诊断与受控自愈能力的**通用动态线程池组件**（Spring Boot 3 Starter）。它把「耗时后台任务」从 HTTP 请求线程安全地转移到多个**有界、命名、相互隔离**的业务线程池中执行，支持运行期动态调整、可靠停机、任务关系保护，并可选接入独立的 AgentScope 控制面进行故障诊断和有限恢复。

- 组坐标：`com.YJ1ng:smart-dynamic-thread-pool-starter`
- 技术栈：Spring Boot 3.2.x + Java 17 + Redisson 3.26（可选）+ AgentScope Java 2.0.1 `HarnessAgent`（自愈控制面，可选）

---

## 一、特性

| 能力 | 说明 |
|------|------|
| 命名隔离线程池 | 每个业务一个线程池，线程数与队列均有上限，互不影响 |
| 满载明确返回 `BUSY` | 不 `CallerRuns` 占用请求线程，不静默降级，不无限排队 |
| 任务防重 | 「单 JVM + 单池」范围内按业务 Key 去重，返回 `DUPLICATE` |
| 超时监控 | 独立超时调度器，排队时间计入超时，触发后请求中断 |
| 主动取消 | 按业务 Key 取消 / 按 `Submission` 取消，只发中断不强杀 |
| 结果发布隔离 | 独立完成执行器发布 Future 终态，用户回调不占用业务线程；Semaphore 有界背压 |
| MDC 传递 | 提交时快照、执行时应用、结束后清空，日志可关联调用链 |
| 可靠结果终态 | 结果发布被放弃时 Future 立即进入取消型异常终态，不留下永久等待者；自有调度器的 `Error` 会传播到线程边界 |
| 优雅停机 | Spring 异步停机回调只在资源真正收敛后执行；失败进入可重试的 `STOP_FAILED` |
| 巡检心跳 | 恢复巡检和超时哨兵互相监测，可报告 `STALLED`、`FAILED`、`STRANDED` 等状态 |
| 任务关系保护 | 可选父子任务作用域和有向 `Future.get/join` 等待保护，降低孤儿任务与线程饥饿死锁风险 |
| 容器停机感知 | 同时兼容 `jakarta` / `javax` Managed Concurrency 命名空间，支持 TongWeb 等应用服务器停机信号 |
| 动态调整 | 运行期改 core/max/queue，经 Redis 下发、启动时恢复历史配置 |
| 队列策略 | 默认 `RESIZABLE`；CPU 专用池可选固定容量 `ARRAY`，实验后端可选 `PERMIT` |
| AgentScope 自愈 | 业务 JVM 内 Probe 采集证据，独立 `HarnessAgent` 只读诊断，确定性策略签发有限恢复命令 |
| 可插拔 | 配置中心（`IRegistry`）、线程工厂（`ThreadFactoryProvider`）、上下文清理（`ThreadContextCleaner`）均可扩展 |

---

## 二、模块结构

```
smart-dynamic-thread-pool
├── smart-dynamic-thread-pool-starter   # 核心 SDK（自动装配）
├── smart-dynamic-thread-pool-benchmark # JMH 性能基准（非生产依赖）
├── smart-dynamic-thread-pool-healing-contract # Probe 与控制面的纯协议 JAR
├── smart-dynamic-thread-pool-healing-probe    # 随业务应用部署的 JVM 内采集与命令执行适配器
├── smart-dynamic-thread-pool-healing-agent    # 独立 AgentScope 2.0 HarnessAgent 控制服务（18081）
├── smart-dynamic-thread-pool-demo      # 使用示例（其他项目照着抄）
├── smart-dynamic-thread-pool-test      # 压测/验证应用
├── smart-dynamic-thread-pool-admin     # 管理台 REST（8089）
└── smart-dynamic-thread-pool-front     # 监控前端（静态 HTML）
```

详细的性能优化原则、验收门槛和回滚方案见
[`docs/thread-pool-performance-optimization-design.md`](docs/thread-pool-performance-optimization-design.md)。

starter 内部按功能分包：

```
com.YJ1ng.threadpool.sdk
├── common/   常量、工具、线程工厂、可调容量队列
├── config/   自动装配 DynamicThreadPoolAutoConfig + 配置属性
├── domain/   领域模型与公共 API 值对象（Submission/TaskOptions/PoolSnapshot/…）
├── service/  服务接口（顶层）
│   ├── impl/    实现 + 执行引擎
│   │   ├── container/  Jakarta/Javax 受管线程停机感知
│   │   ├── context/    父子任务作用域与等待方向上下文
│   │   ├── monitor/    巡检心跳
│   │   └── scheduler/  ScheduledFuture Error 传播
│   └── enums/   枚举
├── register/ 注册中心（IRegistry + Redis 实现）
├── trigger/  定时上报 + 变更监听器
└── spi/      扩展点（ThreadContextCleaner / ThreadFactoryProvider）
```

---

## 三、快速开始

```bash
# 1. 构建（会安装 starter 到本地 ~/.m2）
mvn clean install -DskipTests

# 2. 启动 Redis（可选；不启动则把 demo 的 dynamic.thread.pool.enabled 设为 false）
docker run -d --name redis -p 6379:6379 redis:7-alpine

# 3. 启动示例应用（端口 8095）
cd smart-dynamic-thread-pool-demo && mvn spring-boot:run

# 4.（可选）启动管理台（端口 8089）
cd ../smart-dynamic-thread-pool-admin && mvn spring-boot:run

# 5.（可选）浏览器打开监控页
open smart-dynamic-thread-pool-front/index.html
```

本仓库在 Windows 上使用 `E:\Softwares\apache-maven-3.9.16\bin\mvn.cmd` 完成全 Reactor
测试；如本机存在多个 Maven，请显式使用预期版本，避免被 IDE 或 `PATH` 中的旧版本覆盖。

示例接口：

```bash
# 提交一个订单处理任务（返回受理状态）
curl "http://localhost:8095/order/place?orderId=1001"
```

---

## 四、接入其他项目（三步）

### 第 1 步：引入依赖

```xml
<dependency>
    <groupId>com.YJ1ng</groupId>
    <artifactId>smart-dynamic-thread-pool-starter</artifactId>
    <version>1.0-SNAPSHOT</version>
</dependency>
```

> 目标项目需为 Spring Boot 3.x + Java 17+。团队使用请 `mvn deploy` 到私服。
> Redis 动态调整是可选适配器；若设置 `enabled=true`，还需在业务应用中显式引入
> `org.redisson:redisson`，或提供自己的 `IRegistry` Bean。

### 第 2 步：配置线程池

```yaml
spring:
  application:
    name: my-service            # 必填：动态调整时的应用分组标识

dynamic:
  thread:
    pool:
      enabled: true             # 是否启用动态调整层(Redis)；无 Redis 设为 false
      shutdown-await-millis: 60000
      timeout-scheduler-threads: 1
      completion-capacity: 0    # 0 = 按 max-size + queue-capacity 自动推导
      monitor-stall-millis: 30000
      task-relationship:
        parent-child-scope-enabled: false
        blocking-wait-protection-enabled: false
        allowed-wait-directions:
          - smart-coordinator->smart-worker
      redis:
        host: 127.0.0.1
        port: 6379
        password: yourpassword
      pools:
        order-worker:
          core-size: 4
          max-size: 8
          queue-capacity: 100
          queue-type: RESIZABLE              # RESIZABLE 可动态改容量；ARRAY 固定容量
          keep-alive-seconds: 60
          default-timeout-millis: 30000   # 0 = 不启用超时
          thread-name-prefix: order-
```

### 第 3 步：注入并使用

```java
@Resource
private DynamicThreadPoolManager threadPool;   // 接口，实现由组件自动装配

Submission<String> sub = threadPool.submit(
        "order-worker",
        TaskOptions.builder().taskKey("order-1001").timeoutMillis(5000).build(),
        () -> doBusiness());                    // 业务逻辑，可抛受检异常

if (sub.isAccepted()) {
    sub.getFuture().thenAccept(r -> log.info("结果: {}", r));
}
```

---

## 五、配置说明

前缀 `dynamic.thread.pool`。

### 全局

| 配置项 | 类型 | 默认 | 说明 |
|--------|------|------|------|
| `enabled` | boolean | `false` | 是否启用动态调整层(Redis)；显式设为 `true` 才连接 Redis |
| `shutdown-await-millis` | long | `60000` | 停机等待线程池结束的总时间(ms) |
| `timeout-scheduler-threads` | int | `1` | 超时检查调度线程数，范围 1~16 |
| `completion-capacity` | int | `0` | 结果发布许可总容量；`0` 按所有池的 `max-size + queue-capacity` 自动推导，硬上限 65536 |
| `monitor-stall-millis` | long | `30000` | 恢复巡检或超时哨兵一轮执行超过该时间后报告 `STALLED`，必须大于 0 |
| `performance.resizable-queue-implementation` | string | `LOCKED` | 可伸缩队列后端；`LOCKED` 为默认稳定实现，`PERMIT` 仅用于实验 |
| `require-managed-thread-factory` | boolean | `false` | 是否强制要求容器受管线程工厂；TongWeb 可设为 `true` |
| `require-managed-scheduled-executor` | boolean | `false` | 是否强制要求容器受管调度器；TongWeb 可设为 `true` |
| `managed-thread-factory-jndi` | string | `java:comp/DefaultManagedThreadFactory` | 受管线程工厂 JNDI 名称 |
| `managed-scheduled-executor-jndi` | string | `java:comp/DefaultManagedScheduledExecutorService` | 恢复巡检调度器 JNDI 名称 |

### 任务关系（`dynamic.thread.pool.task-relationship.*`）

| 配置项 | 默认 | 说明 |
|--------|------|------|
| `parent-child-scope-enabled` | `false` | 启用后，任务内提交的直接子任务加入父任务作用域；父任务结束或取消时取消仍在运行的子任务 |
| `blocking-wait-protection-enabled` | `false` | 拦截任务线程和完成线程中的不安全 `Future.get/join`；派生的 `CompletableFuture` 阶段继承同一等待域 |
| `allowed-wait-directions` | `smart-coordinator->smart-worker` | 允许的同代线程池阻塞等待方向，格式为 `源池->目标池`；未列出的方向会抛出 `IllegalStateException` |

两项任务关系能力默认关闭，以保持原有非结构化任务语义和默认提交热路径。建议只允许从上游协调池等待下游
工作池，不要配置反向边；同池等待也默认禁止，因为在线程数耗尽时容易形成饥饿死锁。

`completion-capacity=0` 会让结果发布容量与已配置业务池的最大在途容量一致，避免旧版固定 64
许可提前返回 `BUSY`。较大的容量会允许更多 `TaskHandle` 和 Future 同时留在内存中；如果业务更重视
严格背压而不是突发接纳，可显式设置较小正数，但不能小于线程池数量。

### redis（`dynamic.thread.pool.redis.*`）

| 配置项 | 默认 | 说明 |
|--------|------|------|
| `host` / `port` | `localhost` / `6379` | Redis 地址 |
| `password` | 空 | 密码 |
| `pool-size` / `min-idle-size` | `64` / `10` | 连接池大小/最小空闲 |
| `idle-timeout` / `connect-timeout` | `10000` / `10000` | 空闲/连接超时(ms) |
| `retry-attempts` / `retry-interval` | `3` / `1000` | 重试次数/间隔 |
| `ping-interval` / `keep-alive` | `0` / `true` | 心跳间隔/长连接 |

### 线程池（`dynamic.thread.pool.pools.<name>.*`）

| 配置项 | 默认 | 说明 |
|--------|------|------|
| `core-size` | `2` | 常驻核心线程数，启动时预创建，范围 1~256 |
| `max-size` | `4` | 最大线程数，≥ core-size，≤256 |
| `queue-capacity` | `20` | 队列容量，0~10000；`0` = SynchronousQueue（不排队） |
| `keep-alive-seconds` | `60` | 超核心线程空闲存活时间 |
| `default-timeout-millis` | `0` | 默认任务超时(ms)，`0` 不启用，排队时间计入 |
| `allow-core-thread-timeout` | `false` | 是否允许核心线程超时回收 |
| `thread-name-prefix` | 空 | 线程名前缀，便于定位 |

兼容原项目时也可以继续使用配置前缀 `smart.thread-pool.*`。若两个前缀同时存在，
`dynamic.thread.pool.*` 优先。Tomcat 默认使用 Starter 自有线程；支持 Jakarta Concurrency
的应用服务器可通过标准 JNDI `java:comp/DefaultManagedThreadFactory` 与
`java:comp/DefaultManagedScheduledExecutorService` 提供受管资源，或实现
`ThreadFactoryProvider`。如需强制使用受管资源，可设置
`dynamic.thread.pool.require-managed-thread-factory=true` 和
`dynamic.thread.pool.require-managed-scheduled-executor=true`。

> TongWeb 的具体版本、部署模式和许可证功能决定其是否暴露上述 Jakarta Concurrency 资源；
> 本项目未捆绑 TongWeb 运行时，也无法在没有 TongWeb 安装包的环境中替代真实部署验证。
> 如果目标 TongWeb 版本没有这些标准 JNDI 对象，应关闭 `require-managed-*` 并提供项目自己的
> `ThreadFactoryProvider`，或使用其实际 JNDI 名称；否则建议让应用启动直接失败，避免误以为线程
> 已由容器托管。

> 约束：全部池 `core-size` 之和 ≤ 64；结果发布全局许可上限 65536（即全局在途结果上限）。

`queue-type` 是启动期配置：

- `RESIZABLE`：默认值，兼容运行期修改队列容量；后端由 `performance.resizable-queue-implementation` 选择。
- `ARRAY`：使用 JDK `ArrayBlockingQueue`，容量固定；运行期只能调整 core/max/timeout，修改队列容量会明确失败。
- `queue-capacity: 0`：仍使用 `SynchronousQueue`，不排队。

`PERMIT` 后端通过容量许可账本实现在线扩缩容，默认不启用；发生异常或性能不达标时，将配置退回
`LOCKED` 并滚动重启即可回滚。

### 可靠性状态语义

- 结果发布被停机、完成线程池拒绝或上下文清理失败放弃时，返回的 Future 会立即进入取消型异常终态；
  `isDone()` 与 `isCancelled()` 均为 `true`，`get/join` 的原因是 `ResultPublicationAbandonedException`，
  不会留下永久等待的 Future。
- 自有调度器不会吞掉周期任务抛出的 `Error`：对应 `ScheduledFuture` 结束，`Error` 继续到线程边界，
  调度器会补建工作线程。容器注入的受管调度器如何替换线程仍由容器实现负责。
- Spring 的 `stop(Runnable)` 只发起异步收敛，回调仅在全部自有资源、在途提交、任务和结果许可都完成
  收敛后执行。超时或异常时状态为 `STOP_FAILED`，保留回调并允许后续 `stop` 重试；不能把它当作
  已停机成功。
- `CompletionSnapshot.recoveryMonitorState` 可报告 `RUNNING`、`STALLED`、`FAILED`、`CANCELLED`、
  `STRANDED` 或 `UNAVAILABLE`。检测到不健康状态后新提交会快速返回 `BUSY`，避免继续扩大故障面。
- 检测到 `jakarta.enterprise.concurrent.ManagedExecutors` 或 `javax.enterprise.concurrent.ManagedExecutors`
  时，空闲工作线程会周期检查容器停机标志；TongWeb 触发受管线程停机后，管理器关闭接纳并异步收敛。

---

## 六、使用示例

### 1. 无返回值提交

```java
Submission<Void> sub = threadPool.submit("order-worker", "order-1001", () -> saveOrder());
```

### 2. 有返回值 + 超时

```java
Submission<String> sub = threadPool.submit("order-worker",
        TaskOptions.builder().taskKey("order-1001").taskName("queryOrder")
                             .timeoutMillis(8000).build(),
        () -> queryOrder());
```

### 3. 处理拒绝

```java
if (!sub.isAccepted()) {
    switch (sub.getStatus()) {
        case DUPLICATE -> log.warn("同 Key 任务已在执行");
        case BUSY      -> log.warn("线程池/结果发布容量已满");
        case SHUTDOWN  -> log.warn("应用正在停机");
    }
}
```

### 4. 结果回调（异步）

```java
sub.getFuture()
   .thenAccept(r -> log.info("成功: {}", r))
   .exceptionally(e -> { log.error("失败/超时/取消", e); return null; });
```

### 5. 取消 / 查询

```java
boolean running = threadPool.isRunning("order-worker", "order-1001");
threadPool.cancel("order-worker", "order-1001", true);   // true=允许中断运行中的线程
// 或 sub.cancel(true)：隔离到完成线程发布，避免阻塞调用线程
```

### 6. 指标快照

```java
PoolSnapshot s = threadPool.getSnapshot("order-worker");
s.getCorePoolSize(); s.getActiveCount(); s.getQueueSize();
s.getAcceptedTaskCount(); s.getRejectedTaskCount(); s.getTimedOutTaskCount();

List<PoolSnapshot> all = threadPool.getAllSnapshots();
```

### 7. 运行期动态调整

```java
// core/max/queue（queue 传 0 表示不变，timeout 传 null 表示不变）
threadPool.updatePoolConfig("order-worker", 10, 20, 200, null);

// 或通过管理台/前端可视化调整，经 Redis 下发
```

---

## 七、公共 API 一览

| 类型 | 包 | 说明 |
|------|-----|------|
| `DynamicThreadPoolManager` | `sdk.service` | 核心管理器**接口**（注入使用） |
| `Submission<T>` | `sdk.domain` | 提交结果（`isAccepted`/`getStatus`/`cancel`/`getFuture`） |
| `TaskOptions` | `sdk.domain` | 单任务配置（Builder：`taskName`/`taskKey`/`timeoutMillis`） |
| `SubmitStatus` | `sdk.domain` | `ACCEPTED`/`DUPLICATE`/`BUSY`/`SHUTDOWN` |
| `PoolSnapshot` / `CompletionSnapshot` | `sdk.domain` | 运行指标快照 |
| `TaskRelationshipPolicy` | `sdk.domain` | 父子任务作用域和阻塞等待方向策略 |
| `ResultPublicationAbandonedException` | `sdk.domain` | 结果发布被放弃时 Future 使用的取消型终态异常 |
| `DynamicThreadPoolDiagnostics` | `sdk.service` | 自愈 Probe 使用的任务、线程栈、死锁与池状态只读接口 |
| `DynamicThreadPoolRecoveryControl` | `sdk.service` | 只接受固定 `RecoveryAction` 白名单的本地恢复接口 |
| `IDynamicThreadPoolService` | `sdk.service` | 查询/调整服务接口 |

---

## 八、SPI 扩展点

### ThreadContextCleaner —— 清理项目自己的 ThreadLocal

组件只自动传播 MDC，不会反射清空所有 ThreadLocal。项目自己持有的上下文（租户、数据权限等）实现本接口清理，注册为 Spring Bean 即自动发现：

```java
@Component
public class TenantContextCleaner implements ThreadContextCleaner {
    @Override
    public void clear() { TenantContext.clear(); }   // 幂等、快速、不阻塞
}
```

### ThreadFactoryProvider —— 提供容器受管线程工厂

默认使用普通命名线程。运行在应用服务器（TongWeb/WebLogic 等）需要容器统一管理线程时：

```java
@Component
public class ManagedThreadFactoryProvider implements ThreadFactoryProvider {
    @Override
    public ThreadFactory getThreadFactory() { return myManagedFactory; }
}
```

### IRegistry —— 自定义配置中心

默认 Redis。实现本接口即可换成 Nacos/ZooKeeper 等（`reportThreadPool` / `reportThreadPoolConfigParameter` / `readThreadPoolConfigParameter`）。

---

## 九、动态调整原理

```
                         ┌──────────────┐
                         │   管理台/前端  │
                         └──────┬───────┘
                                │ 修改 core/max/queue
                                ▼
                         ┌──────────────┐  publish  ┌──────────────────┐
                         │  Redis Topic  │────────▶│ ThreadPoolConfig  │
                         └──────────────┘          │ AdjustListener    │
                                ▲                  └────────┬─────────┘
                                │                           │ updatePoolConfig
                         每20s上报│                           ▼
                    ┌───────────┴───────┐        ┌────────────────────────┐
                    │ ThreadPoolDataReport │◀────│ DynamicThreadPoolManager│
                    │ Job                  │      │ (setCorePoolSize/      │
                    └─────────────────────┘      │  setMax/ setCapacity)  │
                                                 └────────────────────────┘
```

1. 业务应用启动 → 创建线程池 → 从 Redis 恢复历史配置 → 每 20s 上报状态。
2. 管理台/前端改配置 → 发布到 `DYNAMIC_THREAD_POOL_REDIS_TOPIC_<appName>`。
3. 应用监听器收到消息 → 调 `updatePoolConfig` 生效 → 回写最新数据。

---

## 十、语义与注意事项

| 注意点 | 说明 |
|--------|------|
| 任务要响应中断 | 超时/取消只发 `interrupt()`，不强杀；忽略中断的任务会继续跑 |
| 结果发布被放弃 | 强制停机时不会在关闭线程执行用户回调；Future 已经是取消型异常终态，无需再次调用 `cancel()` 才能收敛 |
| 外部客户端自带超时 | HTTP/HBase/SFTP 底层连接要配自己的 connect/read 超时 |
| 防重范围 | 「单 JVM + 单池」，非跨节点分布式锁 |
| 别阻塞请求线程 | 不要在请求线程里 `future.get()/join()` 等待 |
| 满载返回 `BUSY` | 不 `CallerRuns`，不无限排队 |
| Redis 可选 | `enabled=false` 时仍具备防重/超时/结果隔离/优雅停机，仅无远程动态调整 |
| 自愈不是任意执行 | HarnessAgent 只能生成结构化候选计划；不能执行 Shell、文件操作、任意 HTTP 或实例重启 |

---

## 十一、容器接入说明

Tomcat 场景不需要额外线程池配置：保持 `require-managed-thread-factory=false` 和
`require-managed-scheduled-executor=false`，组件会使用自己的本地执行器，并在 Spring
销毁阶段关闭。TongWeb 场景建议优先通过 `ThreadFactoryProvider` 注入厂商提供的
`ThreadFactory` 和 `ScheduledExecutorService`；如果通过 JNDI 注入，组件只会关闭自己创建的
本地资源，不会关闭被识别为容器管理的资源。

至少应在目标 TongWeb 版本上验证：应用部署、任务提交、超时/取消、动态调整、重新部署后线程
和类加载器是否全部释放。仅仅能够编译或在 Tomcat 启动，不能证明 TongWeb 的厂商线程管理策略
和 JNDI 映射一定一致。

## 十二、端到端验证

```bash
# 启动示例应用 + 管理台 + Redis 后：
curl "http://localhost:8089/api/v1/dynamic/thread/pool/query_thread_pool_list"
curl -X POST "http://localhost:8089/api/v1/dynamic/thread/pool/update_thread_pool_config" \
     -H "Content-Type: application/json" \
     -d '{"appName":"smart-dynamic-thread-pool-demo","threadPoolName":"order-worker","corePoolSize":10,"maximumPoolSize":20,"queueCapacity":200}'
```

修改后示例应用日志会打印 `dynamic thread pool adjust: pool=order-worker, core=10, max=20, queue=200`，再次查询列表可见新配置已生效。

## 十三、AgentScope 自动诊断与受控自愈

自愈链路已经实现，不再是规划中的功能。三个模块的部署形态不同：

| 模块 | 形态 | 职责 |
|------|------|------|
| `healing-contract` | 普通 JAR | 定义事件、证据、计划、签名命令和结果协议；没有独立进程 |
| `healing-probe` | 业务 JVM 内 Starter | 读取本地线程池/任务/线程栈，检测事故，验签并执行有限本地动作 |
| `healing-agent` | 独立 Spring Boot 服务 | 使用 AgentScope Java 2.0.1 `HarnessAgent` 只读诊断，由确定性策略决定是否签发命令 |

控制面直接依赖 `agentscope-harness`，不使用 Spring AI；核心 Starter 和业务任务执行路径不依赖模型服务。

数据流如下：

```text
业务 JVM
  DynamicThreadPoolManager
          │ 本地只读诊断接口
          ▼
  Healing Probe ──EvidenceBundle──HTTP──▶ Healing Agent（18081）
          ▲                                  │
          │                                  ├─ HarnessAgent：只读工具、结构化 RecoveryPlan
          │                                  └─ PolicyEngine：白名单/阈值/版本/HMAC
          └────验签后的 RecoveryCommand───────┘
          │
          └─ DynamicThreadPoolRecoveryControl：幂等执行、配置版本校验、TTL 回滚
```

### 13.1 在业务应用中启用 Probe

加入依赖：

```xml
<dependency>
    <groupId>com.YJ1ng</groupId>
    <artifactId>smart-dynamic-thread-pool-healing-probe</artifactId>
    <version>1.0-SNAPSHOT</version>
</dependency>
```

最小配置：

```yaml
dynamic:
  thread:
    pool:
      healing:
        enabled: true
        application: ${spring.application.name}
        instance-id: ${HOSTNAME:local-instance}
        sample-interval: 5s
        max-tasks-per-pool: 100
        max-stack-depth: 64
        retained-incidents: 256
        command-signing-secret: ${HEALING_COMMAND_SIGNING_SECRET:}
        control-plane:
          enabled: true
          endpoint: http://healing-agent:18081
          request-timeout: 20s
          dispatch-cooldown: 60s
          auto-execute-commands: false
```

`healing.enabled` 默认是 `false`。`control-plane.enabled=false` 时 Probe 只做本地采样和事故检测，
不会向外发请求；`auto-execute-commands=false` 时即使控制面返回签名命令也不会自动执行。

### 13.2 启动独立 HarnessAgent 控制面

默认端口为 `18081`。不启用模型时，服务仍可启动并返回安全升级结果；启用 DashScope 模型需要设置
`DASHSCOPE_API_KEY`：

```bash
export DASHSCOPE_API_KEY=your-key
export HEALING_COMMAND_SIGNING_SECRET=replace-with-a-long-random-secret
export HEALING_AGENT_MODE=observe

mvn -pl smart-dynamic-thread-pool-healing-agent spring-boot:run \
  -Dspring-boot.run.arguments=--dynamic.thread.pool.healing.agent.enabled=true
```

自动模式要求 Agent 与 Probe 配置完全相同的 `HEALING_COMMAND_SIGNING_SECRET`。生产环境不要把密钥
写进仓库，也不要通过 URL 或日志传递。

| 模式 | 是否自动签发执行命令 | 用途 |
|------|----------------------|------|
| `OBSERVE` | 否 | 只诊断和记录，建议首先使用 |
| `ASSISTED` | 否 | 返回建议，由人工或外部审批系统决定 |
| `SAFE_AUTO` | 是 | 仅签发通过确定性白名单和证据校验的低风险动作 |
| `GUARDED_AUTO` | 是 | 当前同样经过签名与策略校验，为后续更严格审批流程预留 |

重要控制面配置：

| 配置项（`dynamic.thread.pool.healing.agent.*`） | 默认 | 约束/说明 |
|-----------------------------------------------|------|-----------|
| `enabled` | `false` | 是否真正调用 AgentScope 模型；关闭时返回安全降级计划 |
| `mode` | `OBSERVE` | `OBSERVE` / `ASSISTED` / `SAFE_AUTO` / `GUARDED_AUTO` |
| `model` | `dashscope:qwen-plus` | AgentScope ModelRegistry 模型标识 |
| `max-iters` | `4` | HarnessAgent 最大迭代数，允许 1~4 |
| `timeout` | `15s` | 单次完整诊断调用总预算 |
| `model-timeout` / `tool-timeout` | `8s` / `1s` | 单次模型/工具调用预算；两者均不重试 |
| `max-concurrent-calls` | `4` | 控制面并发隔离上限，允许 1~32 |
| `max-model-calls` / `max-tool-calls` | `4` / `8` | 单次诊断调用预算，上限分别为 8/16 |
| `max-evidence-items` / `evidence-ttl` | `100` / `10m` | 内存证据仓库容量和过期时间 |
| `command-signing-secret` | 空 | 自动模式必填；必须与 Probe 使用相同密钥 |
| `command-expiration` | `30s` | 签名命令有效期 |
| `minimum-confidence` | `80` | 接受模型候选动作的最低置信度 |
| `max-automatic-recovery-attempts` | `3` | 同一事故自动恢复尝试上限 |

注意：`agent.enabled` 控制是否调用模型，`mode` 控制策略是否允许自动签发，两者不是同一个开关。
即使模型关闭，已知低风险事故仍可能由确定性 Runbook 形成候选动作；只有自动模式、签名密钥和全部
策略条件同时满足时才会生成可执行命令。

### 13.3 内部接口

两个进程使用相同路径前缀，但监听地址不同，必须通过网关或服务间身份认证隔离，不能直接暴露公网。

| 所属进程 | 方法与路径 | 说明 |
|----------|------------|------|
| Probe | `GET /internal/thread-pool-healing/snapshot` | 最近一次采样 |
| Probe | `POST /internal/thread-pool-healing/sample` | 立即采样 |
| Probe | `GET /internal/thread-pool-healing/incidents` | 当前保留的事故列表 |
| Probe | `GET /internal/thread-pool-healing/pools/{pool}/tasks` | 运行/排队任务的脱敏信息 |
| Probe | `GET /internal/thread-pool-healing/pools/{pool}/stacks` | 有界线程栈摘要 |
| Probe | `POST /internal/thread-pool-healing/commands` | 验签并执行本地恢复命令 |
| Agent | `POST /internal/thread-pool-healing/diagnose` | 只生成结构化诊断计划 |
| Agent | `POST /internal/thread-pool-healing/decide` | 诊断后执行确定性策略决策 |
| Agent | `GET /internal/thread-pool-healing/capabilities` | 查询诊断/执行边界 |
| Agent | `GET /internal/thread-pool-healing/decisions` | 查询内存中的策略决策记录 |

### 13.4 安全边界与当前限制

- HarnessAgent 仅保留 `get_current_incident_evidence` 和 `get_current_recovery_history` 两个只读工具；
  文件系统、Shell、Memory、Subagent、动态 Skill 和工作区能力全部禁用。
- 模型输出只是一份候选 `RecoveryPlan`。确定性策略负责动作白名单、置信度、尝试次数、参数上限、
  目标池和配置版本校验，并使用 HMAC 签名。
- Probe 再次校验签名、应用、实例和有效期；Starter 按 `commandId` 幂等，并拒绝过期配置版本。
- 本地仅支持工作线程恢复、安全任务取消/中断、接纳模式调整、临时扩缩容和恢复基线；Pod drain、
  实例重启等平台动作明确拒绝，必须由未来独立的外部执行器承担。
- 当前证据、事故和决策存储为进程内内存实现，控制面重启后不会保留；尚未实现生产级数据库、HA、
  指标导出、分布式事故合并和人工审批工作流。

进一步设计、源码依据与演进边界见：

- [智能线程池自动诊断与自愈系统详细设计](docs/agent-self-healing-design.md)
- [基于 AgentScope 2.0.1 源码的自愈架构重设计](docs/agentscope-source-grounded-healing-redesign.md)
- [线程池性能优化设计](docs/thread-pool-performance-optimization-design.md)
