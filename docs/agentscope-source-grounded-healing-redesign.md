# AgentScope Java 源码审计与智能线程池自愈重设计

> 适用项目：`D:\Java文件\smart-dynamic-thread-pool`
> 源码基线：`D:\Java文件\agentscope-java`
> 文档目标：基于 AgentScope Java 真实源码，而不是仅依据示例或产品宣传，重新确定智能线程池自愈系统的 Agent 运行方式、安全边界、状态归属、部署形态和实施顺序。

## 1. 结论先行

本次源码审查得到的核心结论如下。

1. **“AgentScope 2.0 不再使用 ReActAgent，只使用 HarnessAgent”这个前提不成立。** `HarnessAgent` 的源码注释明确说明它包装了 `ReActAgent`，增加 Workspace、文件系统、沙箱、技能、子智能体、计划模式和 MCP 等编排能力；对于不需要这些能力的普通 ReAct 场景，源码反而建议直接使用 `ReActAgent`。
2. 本项目明确选择 `HarnessAgent` 作为唯一 AgentScope 运行时，以便统一生命周期并为未来接入 Workspace、Managed Agent 或 AgentScope Service 保留扩展路径；不再同时维护直接 `ReActAgent` 实现。
3. 线程池自愈当前只需要“有限只读证据工具 + 结构化诊断”，因此使用 Harness 不等于开启其全部能力。生产构建不能只依赖一组 `disableXxx()`，必须增加：显式内存状态库、权限规则、工具白名单裁剪、启动时工具集合断言、运行时中间件拦截和版本兼容测试。
4. 项目当前依赖 AgentScope `2.0.1` 正式版；本地源码主分支是 `2.0.3-SNAPSHOT`，提交为 `a425660b8482aff9bdd006aafa1a48fbb7672580`。两者不能混为同一基线。
5. 在 `2.0.1` 中，`disableSessionPersistence()` 已经是空操作；Harness 默认仍创建 `JsonFileAgentStateStore`，将状态写到 `~/.agentscope/state/<agentId>`。现有实现对“无持久化”的理解不正确。
6. `2.0.1` 的 Harness 即使关闭 Subagent，默认 MessageBus 仍可能注册 `wait_async_results`。当前 `2.0.3-SNAPSHOT` 还会无条件注册 `web_fetch` 和 `web_search`，且没有对应的 `disableWebTools()`。因此“只注册了两个只读工具”必须通过最终集合断言证明，不能靠构建参数推测。
7. AgentScope 的权限引擎适合作为第二道防线，但不是完整沙箱：非 `ToolBase` 工具会直接通过权限判断；结构化输出回退使用的 `generate_response` 又是每次调用临时注入的特殊工具。必须由自定义 `onActing`/`onModelCall` 中间件补充约束。
8. AgentScope 的默认模型调用超时是 5 分钟、最多 3 次尝试；工具默认超时也是 5 分钟。事故处理不能接受这些默认值，必须显式设置单次模型、工具和整个诊断调用的三级预算。
9. LLM 只能提出候选计划，不能获得恢复动作工具。确定性策略引擎、命令签名、探针验签、幂等执行、客观验证和回滚必须继续由项目自己的代码负责。
10. `contract` 不是微服务，`probe` 也不应改成远程微服务；前者是跨进程协议库，后者必须与被观察的 `ThreadPoolExecutor` 位于同一 JVM。独立微服务应该是控制面 `healing-agent/control-service`，以及未来可选的 Kubernetes 外部恢复执行器。
11. AgentScope Service 是通用 Agent 管理与 Session/Team 治理平台，不是线程池故障策略引擎。首版不应引入其完整 Gateway、Control Plane、Dataplane、Scheduler 和 PostgreSQL 拓扑。

因此，推荐最终形态不是“让大模型直接修线程池”，而是：

```text
确定性检测器 + 有界证据
        ↓
AgentScope 只读诊断器（可降级、无执行权）
        ↓
确定性策略与审批
        ↓
签名命令 + JVM 内受控执行器
        ↓
客观指标验证 + 自动回滚/升级
```

## 2. 审查基线与事实等级

### 2.1 版本基线

| 对象 | 已验证版本 | 提交/来源 | 用途 |
|---|---|---|---|
| 当前线程池项目依赖 | AgentScope `2.0.1` | 项目根 `pom.xml` | 当前可编译、可发布基线 |
| AgentScope `2.0.1` 源码 | tag `v2.0.1`，commit `51d10ecfddadc45fb2173ff161e40e7bcf48d0be` | 本地 Git tag | 核对当前依赖真实行为 |
| 用户提供的 AgentScope 源码 | `2.0.3-SNAPSHOT` | commit `a425660b8482aff9bdd006aafa1a48fbb7672580` | 识别未来升级变化，不作为当前发布依赖 |
| Java 基线 | Java 17 | 两个 AgentScope 基线的根 POM | 与当前项目方向一致 |

在正式升级前，不能把本地 `2.0.3-SNAPSHOT` 安装到 Maven 仓库后直接替换 `2.0.1`。Snapshot 中已经出现默认 Web 工具和 Transcript 等行为变化，必须先通过兼容性测试。

### 2.2 本文措辞

- **事实**：可以由本地源码、测试或当前项目代码直接证明。
- **工程判断**：依据事实作出的架构选择，可能存在其他可行方案。
- **未来选项**：当前不实施，仅给出触发条件。

## 3. AgentScope 2.0 源码架构理解

### 3.1 HarnessAgent 与 ReActAgent 的真实关系

`HarnessAgent` 不是替代 `ReActAgent` 的另一套推理循环。它是一个面向产品化编排的外层封装：

```mermaid
flowchart TD
    HA["HarnessAgent"] --> RA["ReActAgent"]
    HA --> WS["Workspace / Filesystem"]
    HA --> MEM["Memory / Transcript / Compaction"]
    HA --> SUB["Subagent / Team / Task"]
    HA --> SKILL["Skill / tools.json / MCP"]
    HA --> BUS["MessageBus / Async Tools"]
    RA --> MODEL["Model reasoning"]
    RA --> TK["Toolkit execution"]
    RA --> STATE["AgentStateStore"]
    RA --> MW["Middleware / Permission"]
```

源码注释还明确给出：如果只需要普通 ReAct，不需要上述 Harness 能力，应直接使用 `ReActAgent.builder()`。

项目选型：尽管直接使用 `ReActAgent` 的表面积更小，项目仍明确统一采用 `HarnessAgent`。这是为了保持一个运行时入口并保留后续平台化能力，而不是因为 AgentScope 2.0 强制使用 Harness。新增 `HealingDiagnosisRuntime` 端口用于隔离业务层与 AgentScope API，但其 AgentScope 实现只有 Harness；Harness 中当前不需要的能力全部关闭或在构建后裁剪。

### 3.2 调用生命周期

核心调用链可以概括为：

```text
AgentBase.call
  -> 按 RuntimeContext 计算串行化 key
  -> beforeAgentExecution：加载 (userId, sessionId) 状态
  -> onAgent middleware
  -> ReAct 循环
       -> onReasoning
       -> onModelCall
       -> 模型返回文本或工具调用
       -> onActing
       -> PermissionEngine
       -> Toolkit/结构化输出工具
  -> 保存 AgentState
  -> 释放同 Session 串行化 gate
```

对本项目最重要的语义有三点：

1. `RuntimeContext` 是单次调用元数据，字符串和类型化属性都是线程安全的，而且不会持久化。
2. `ReActAgent` 以 `(userId, sessionId)` 作为状态槽；同槽调用串行，不同槽调用可以并行。
3. 每次调用开始时，如果配置了 `AgentStateStore`，会重新从存储加载状态，调用结束后再保存。

### 3.3 并发语义及源码矛盾

Harness 顶层注释、`AgentBase.serializeOnKey()` 实现以及并发测试都证明：

- 相同 `(userId, sessionId)` 的调用 FIFO 串行；
- 不同 Session 并行；
- 完成、异常或取消都会释放 gate。

但 `ReActAgent` 和 `AgentBase` 文件顶部仍保留“Agent 实例不支持并发”的旧注释。这里存在源码文档不一致。

本设计不只相信注释，而要求在本项目内增加特征测试：

- 同 Session 两次诊断不并发；
- 不同 Session 可以并发；
- 超时取消后同 Session 的下一次调用不永久阻塞；
- 工具和 RuntimeContext 不发生跨 Session 污染。

在该测试通过前，不能仅凭“官方说 singleton 安全”放开无限并发。

### 3.4 RuntimeContext 应承担什么

`RuntimeContext` 适合承载调用级不可伪造信息：

```java
public record HealingCallContext(
        String requestId,
        String incidentId,
        String evidenceRef,
        long evidenceVersion,
        Instant deadline,
        boolean structuredOutputRequired) {
}
```

构建时通过类型化属性放入：

```java
RuntimeContext context = RuntimeContext.builder()
        .userId("thread-pool-healing")
        .sessionId(ephemeralSessionId)
        .put(HealingCallContext.class, healingCallContext)
        .build();
```

工具通过注入的 `RuntimeContext` 读取 `HealingCallContext`，而不是信任模型传入的 `incident_id`。这能从根源上消除模型读取其他事故数据的横向越权入口。

### 3.5 状态持久化

以下是已经核实的事实：

- `AgentStateStore` 按 `(userId, sessionId, key)` 保存状态；
- 支持 `get/save/delete/list`，部分实现支持版本和 CAS；
- Harness 未显式指定状态库时，默认创建 `JsonFileAgentStateStore`；
- 默认路径为 `~/.agentscope/state/<agentId>`；
- `disableSessionPersistence()` 从 2.0 起就是空操作；
- `clearContext()` 只清空模型可见对话，保留权限、计划和其他非对话状态；
- `clearStateCache()` 只清本地缓存，不删除持久化状态。

本项目的诊断输入每次都是完整证据，不需要模型对话记忆。推荐：

1. 显式使用 `InMemoryAgentStateStore`；
2. 每次诊断使用唯一 Session，而不是当前按事故稳定复用 Session；
3. 调用结束后同时执行 `stateStore.delete(userId, sessionId)` 和 `agent.clearStateCache(context)`；
4. 进程异常时依赖证据 TTL 和唯一 Session 避免复用脏状态；
5. 业务事故状态、审计和命令状态放到项目自己的数据库/Redis，不放 AgentScope 会话状态。

### 3.6 Harness 默认能力并非最小权限

`2.0.1` 与当前 Snapshot 的重要差异如下。

| 行为 | 2.0.1 | 当前 2.0.3-SNAPSHOT | 对本项目的影响 |
|---|---|---|---|
| 默认 AgentStateStore | JSON 文件 | JSON 文件 | 必须显式覆盖为内存 |
| `disableSessionPersistence()` | 空操作 | 空操作 | 不能作为无持久化保证 |
| 默认 MessageBus | Workspace 实现 | Workspace 实现 | 可能附加 `wait_async_results` |
| Transcript | 尚无当前这套默认 Transcript | 默认启用且独立于 Memory Hook | 升级时必须 `disableTranscript()` |
| Web 工具 | 未发现默认注册 | 无条件注册 `web_fetch`、`web_search` | 升级会扩大网络权限 |
| Web 工具禁用方法 | 无需 | 当前仍无 | 必须最终裁剪和断言 |
| `ToolsConfig.allow` | 严格删除未列出的工具 | Harness 平台工具可绕过 allow，deny 才能删除 | 不能跨版本只依赖 allow 语义 |
| Trace 日志 | 默认启用 | 默认启用 | 可能记录模型文本、工具参数和结果 |

即使关闭文件工具和 Shell，Harness 仍会构建默认 Workspace/Filesystem/MessageBus 对象。因此“工具不可见”和“底层完全不存在文件系统对象”是两回事。

### 3.7 工具过滤的限制

这里也存在版本变化：`2.0.1` 的 `ToolsConfig.allow` 会严格删除未列出的工具；当前 `2.0.3-SNAPSHOT` 改为让 Harness 平台工具绕过 allow 保留，只有显式 deny 才能删除。后一个行为由当前 Snapshot 的 `ToolFilter` 源码明确实现。由于安全语义已在小版本开发中变化，不能把 `ToolsConfig.allow` 当作跨版本稳定的唯一白名单机制。

因此 Harness 生产运行时必须执行三层控制：

1. 构建期 `ToolsConfig` 只允许项目只读工具，并 deny 已知环境工具；
2. 构建完成后遍历 `agent.getToolkit().getToolNames()`，删除所有非精确白名单工具；
3. 删除后断言集合与期望值完全相等，不相等则启动失败。

运行时仍由中间件检查每次模型看到和实际调用的工具名，防止后续动态变化。

### 3.8 权限引擎

AgentScope 权限判断优先级是：

```text
deny rule
  > ask rule
  > 工具自己的安全检查
  > allow rule
  > BYPASS
  > 默认 ASK（DONT_ASK 下转为 DENY）
```

无人值守诊断应采用：

- `PermissionMode.DONT_ASK`；
- 只为两个项目只读工具配置精确 ALLOW；
- 不使用 `BYPASS`；
- `stopOnReject(true)`；
- 运行时中间件作为额外 fail-closed 防线。

需要注意：权限代码对不是 `ToolBase` 的工具直接 ALLOW。结构化输出回退的 `generate_response` 不注册到共享 Toolkit，而是按调用临时执行，因此它也不会按普通工具规则处理。

### 3.9 结构化输出

AgentScope 有两条结构化输出路径：

1. 模型支持原生结构化输出时，通过 `response_format` 传 JSON Schema；
2. 不支持或原生路径失败时，临时注入 `generate_response` 工具。

`generate_response` 会经过 `onActing` 中间件。因此工具守卫的规则必须是：

```text
允许业务只读工具；
只有 HealingCallContext.structuredOutputRequired == true 时，允许 generate_response；
其他工具一律抛出安全异常并终止本次诊断。
```

启动时 Toolkit 白名单不应包含 `generate_response`，因为它本来就不属于共享 Toolkit。

### 3.10 Middleware

AgentScope 中间件提供五个切点：

- `onAgent`：完整调用；
- `onReasoning`：推理阶段；
- `onActing`：工具执行阶段；
- `onModelCall`：原始模型调用；
- `onSystemPrompt`：系统提示词变换。

order 越大越靠外执行；相同 order 保持注册顺序。

本项目应实现三类中间件：

| 中间件 | order | 责任 |
|---|---:|---|
| `HealingAuditMiddleware` | 2000 | 记录 requestId、耗时、调用次数、结果类型；不记录原始证据和模型全文 |
| `HealingInvocationGuardMiddleware` | 1900 | 校验类型化上下文、deadline、用户与 Session 格式、结构化输出标记 |
| `HealingBudgetAndToolGuardMiddleware` | 1800 | 限制模型次数、工具次数、消息字符数、Schema 集合；拦截非白名单工具 |

Harness 自带 `AgentTraceMiddleware` 默认会输出推理和工具信息；本项目继续关闭它，改用脱敏审计中间件。

### 3.11 超时与重试

AgentScope 默认配置不适合事故闭环：

- 模型：单次 5 分钟，最多 3 次尝试；
- 工具：单次 5 分钟，1 次尝试。

推荐预算：

| 层级 | 推荐值 | 说明 |
|---|---:|---|
| 单个证据工具 | 1 秒 | 工具只读本地/缓存，不应慢 |
| 单次模型请求 | 8 秒 | 超时后由确定性路径降级 |
| 模型最大尝试数 | 1 | `maxAttempts=1`；不要在事故风暴中自动放大请求 |
| ReAct 最大迭代 | 4 | 足够完成取证和结构化结果 |
| 整个诊断 | 15 秒 | 外层硬截止时间，取消后清理状态 |
| Bulkhead 排队 | 100～500 毫秒 | 满载时快速降级，不积压事故请求 |

这里 `maxRetries(1)` 在当前实现里实际会映射为 `maxAttempts=1`，命名容易误解。应同时显式配置 `ExecutionConfig`，并用测试确认最终行为。

### 3.12 DistributedStore 与 AgentScope Service

`DistributedStore` 同时承载 AgentStateStore、远程文件、沙箱快照、分布式执行保护、MessageBus、异步工具、任务仓库、Session Turn Gate 和 TeamClient。它适合有持续会话、远程 Workspace、子智能体和多副本 Session 漂移的 Agent 应用。

线程池事故诊断是自包含的短调用。把它的 LLM 会话状态放到 Redis 并不能解决真正的领域问题，反而会引入脏上下文和状态冲突。Redis 应优先用于：

- 事故指纹分布式租约；
- 决策请求幂等；
- 命令 Outbox 和 ACK；
- 冷却窗口；
- 恢复次数和状态机 CAS。

AgentScope Service 的源码定位是企业 Agent 控制面和 Managed Agents 平台。它管理 Agent、Session、Team、部署和运行时命令，不负责本项目的线程池故障证据语义、恢复策略和 JVM 内执行。

首版不引入 AgentScope Service。未来只有在满足以下任一条件时再评估：

- 需要统一治理大量不同框架的 Agent；
- 需要可恢复的人机审批 Session；
- 需要 Agent Team、托管 Workspace/Hands 或统一 Agent 控制台；
- 组织已经部署 Aistio/AgentScope Service，希望复用其运行治理能力。

即使引入，线程池策略引擎仍是唯一授权源，AgentScope Service 只能做运行治理或旁路观测。

## 4. 当前实现审计

### 4.1 已经做对的部分

当前代码具备以下正确基础：

- `contract`、`probe`、`agent` 已分为不同 Maven 模块；
- Probe 与业务线程池同 JVM，且使用独立探针线程采样；
- Agent 控制面是独立 Spring Boot/WebFlux 服务；
- Agent 只注册证据读取工具，没有直接注册恢复工具；
- 模型输出经过 `RecoveryPlan` 结构化解析和二次清洗；
- 确定性 `RecoveryPolicyEngine` 才能生成命令；
- 命令有目标实例、有效期、配置版本和 HMAC；
- Probe 再次验签，Starter 按 `commandId` 幂等执行；
- 临时准入和临时扩缩容具有 TTL/回滚雏形；
- 模型失败会回退到人工升级或确定性 Runbook。

这些边界应保留。

### 4.2 需要立即修正的偏差

| 编号 | 当前行为 | 风险 | 优先级 |
|---|---|---|---|
| G-01 | 调用 `disableSessionPersistence()`，但未显式设置状态库 | 实际仍向用户目录写 JSON 状态 | P0 |
| G-02 | 未检查 Harness 构建后的最终工具集合 | `wait_async_results` 已可能存在；升级后还可能出现 Web 工具 | P0 |
| G-03 | 没有 `PermissionContextState` 和安全中间件 | 只依赖工具注册和提示词，缺少运行时拒绝 | P0 |
| G-04 | 只设置外层 `.timeout(20s)`，未设置 AgentScope 内层模型/工具预算 | 默认重试和长请求可能在取消边界后继续占资源 | P0 |
| G-05 | Session 由 application/instance/incident 稳定生成 | 同一事故后续诊断继承旧对话，可能使用过期证据 | P0 |
| G-06 | 工具参数由模型传入 `incident_id` | 模型理论上可读取 Store 中其他事故 | P0 |
| G-07 | Prompt 直接拼接 `deterministicFindings()` | 不可信文本直接进入指令上下文，且无长度上限 | P0 |
| G-08 | `HealingEvidenceStore.evidence` 没有淘汰 | 即使模型关闭也会持续增长 | P0 |
| G-09 | Agent 测试只覆盖 disabled fallback，没有真正构建 Agent | 无法发现状态落盘、额外工具、权限和默认超时问题 | P0 |
| G-10 | Probe 默认控制面请求超时 5 秒，Agent 默认总超时 20 秒 | 正常 LLM 诊断可能先被 Probe 取消 | P0 |
| G-11 | `/decide` 同步返回命令，没有持久 Outbox/ACK | 超时、重启或网络断开时命令和结果状态不可靠 | P1 |
| G-12 | 执行结果只写日志，没有回传控制面验证 | 无法判断是否恢复、是否应回滚或升级 | P1 |
| G-13 | 冷却、恢复次数、决策审计都在内存 | 多副本重复执行，重启丢状态 | P1 |
| G-14 | 证据入口和内部诊断接口没有代码级服务身份校验 | 可被内部未授权方消耗模型、伪造证据 | P1 |
| G-15 | `lastDispatchNanos`、恢复次数和 Starter 命令结果 Map 无 TTL | 长期运行内存增长 | P1 |
| G-16 | HMAC 无 key id 和轮换协议 | 密钥轮换困难，共享密钥爆炸半径较大 | P1 |
| G-17 | 外部 drain/restart 被清洗丢弃，且没有外部执行器 | JVM 死锁、不可中断 I/O 等无法完成真正闭环 | P2 |

### 4.3 一个容易忽略的语义问题

现有 `recoveryAttempts` 在命令真正执行和验证成功前就递增；如果网络错误或命令验签失败，也可能消耗恢复次数。新的计数应拆为：

- `decisionAttempts`：进入决策的次数；
- `dispatchAttempts`：命令投递次数；
- `executionAttempts`：Probe 接受执行的次数；
- `effectiveRecoveries`：动作实际 APPLIED 的次数；
- `failedVerifications`：动作后指标未恢复的次数。

策略上限主要依据后两类，而不是一次请求是否发出。

## 5. 目标架构

### 5.1 部署拓扑

```mermaid
flowchart LR
    subgraph JVM["业务 JVM"]
        POOL["Dynamic Thread Pool"]
        PROBE["healing-probe starter"]
        EXEC["受控恢复执行器"]
        VERIFY["本地结果/指标采集"]
        PROBE --> POOL
        EXEC --> POOL
        VERIFY --> POOL
    end

    subgraph CP["healing-control-service"]
        ING["Evidence Ingress"]
        LEASE["Incident Lease / Dedupe"]
        RULE["Deterministic Triage"]
        AGENT["AgentScope Diagnosis Runtime"]
        POLICY["Policy Engine"]
        OUTBOX["Signed Command Outbox"]
        AUDIT["Audit / Verification State"]
        ING --> LEASE --> RULE
        RULE -->|ambiguous| AGENT
        RULE --> POLICY
        AGENT --> POLICY --> OUTBOX
        OUTBOX --> AUDIT
    end

    subgraph INFRA["基础设施"]
        REDIS["Redis: lease/cooldown/idempotency"]
        DB["PostgreSQL: incidents/audit/outbox"]
    end

    PROBE -->|提交有界证据| ING
    OUTBOX -->|拉取/长轮询命令| PROBE
    PROBE -->|执行回执和后续快照| AUDIT
    AUDIT -->|继续验证/回滚/升级| POLICY
    LEASE --> REDIS
    OUTBOX --> DB
    AUDIT --> DB
    EXEC -. 外部动作不在本 JVM .-> EXT["可选 Kubernetes Actuator"]
```

### 5.2 服务边界

| 组件 | 形态 | 原因 |
|---|---|---|
| `healing-contract` | 普通 JAR | 只包含协议、枚举、签名规范；没有独立生命周期 |
| `healing-probe` | 业务 JVM 内 Starter | 必须直接访问本地线程池、任务状态、线程栈和受控动作接口 |
| `healing-control-service` | 独立微服务 | 隔离模型依赖、策略、审计、持久化和事故风暴 |
| `healing-external-actuator` | 可选独立服务/平台适配器 | 处理 Pod drain/restart 等需要平台权限的动作 |
| AgentScope Service | 可选平台 | 统一 Agent 运行治理，不是本项目必须组件 |

把 Probe 改成远程微服务会失去对本 JVM `ThreadPoolExecutor` 和任务句柄的直接控制，最终仍需在 JVM 内放代理，所以没有收益。

### 5.3 控制闭环

```mermaid
sequenceDiagram
    participant P as Probe
    participant C as Control Service
    participant R as Rule Triage
    participant A as AgentScope
    participant E as Policy Engine
    participant X as Local Executor
    participant V as Verifier

    P->>C: Submit Evidence(requestId, evidenceVersion, hash)
    C-->>P: 202 Accepted(decisionId)
    C->>C: acquire incident lease + persist evidence
    C->>R: deterministic classification
    alt Known safe runbook
        R->>E: candidate + facts
    else Ambiguous and budget available
        R->>A: context-bound read-only diagnosis
        A-->>E: structured RecoveryPlan
    else Model unavailable/bulkhead full
        R->>E: fallback/escalation
    end
    E->>E: mode + whitelist + preconditions + limits
    E-->>P: signed command via outbox/poll
    P->>P: verify signature/target/expiry/version/idempotency
    P->>X: execute one bounded action
    X-->>C: command result ACK
    loop verification windows
        P->>V: new snapshots
        V->>C: objective recovery signals
    end
    C->>C: RECOVERED / ROLLBACK / ESCALATED
```

## 6. AgentScope 运行时重设计

### 6.1 先抽象端口

项目固定使用 Harness，但业务编排仍不应直接依赖 `HarnessAgent`：

```java
public interface HealingDiagnosisRuntime extends AutoCloseable {
    Mono<RecoveryPlan> diagnose(DiagnosisRequest request);
    RuntimeCapabilities capabilities();
}
```

实现结构：

```text
HealingDiagnosisRuntime
├── AgentScopeHarnessDiagnosisRuntime     # 唯一 AgentScope 生产实现
└── DeterministicDiagnosisRuntime         # 模型关闭或熔断时降级
```

不再新增 `AgentScopeReActDiagnosisRuntime`。确定性实现不是第二套 Agent，而是模型关闭、超时、限流或熔断时的无模型降级路径。该端口保证将来升级 Harness、替换模型或接入 AgentScope Service 时，不需要改写策略层和 Web 层。

### 6.2 HarnessAgent 唯一生产构建方式

以下是设计代码，目标是锁定 AgentScope `2.0.1` 可用 API，并把 Harness 收敛为无写权限、短生命周期的诊断器：

```java
Set<String> allowedTools = Set.of(
        "get_current_incident_evidence",
        "get_current_recovery_history");

Toolkit toolkit = new Toolkit(ToolkitConfig.builder()
        .parallel(false)
        .allowToolDeletion(true)
        .build());
toolkit.registerTool(new HealingReadTools(evidenceRepository));

InMemoryAgentStateStore stateStore = new InMemoryAgentStateStore();

PermissionContextState.Builder permissions = PermissionContextState.builder()
        .mode(PermissionMode.DONT_ASK);
for (String tool : allowedTools) {
    permissions.addAllowRule(tool,
            new PermissionRule(tool, null, PermissionBehavior.ALLOW,
                    "healing-static-policy"));
}

ExecutionConfig modelBudget = ExecutionConfig.builder()
        .timeout(Duration.ofSeconds(8))
        .maxAttempts(1)
        .build();
ExecutionConfig toolBudget = ExecutionConfig.builder()
        .timeout(Duration.ofSeconds(1))
        .maxAttempts(1)
        .build();

HarnessAgent agent = HarnessAgent.builder()
        .name("thread-pool-healing-diagnostician")
        .agentId("thread-pool-healing-diagnostician")
        .sysPrompt(SYSTEM_PROMPT)
        .model(model)
        .toolkit(toolkit)
        .stateStore(stateStore)             // 必须显式设置，禁止默认 JSON 状态库
        .permissionContext(permissions.build())
        .modelExecutionConfig(modelBudget)
        .toolExecutionConfig(toolBudget)
        .maxRetries(1)
        .maxIters(4)
        .stopOnReject(true)
        .middleware(auditMiddleware)
        .middleware(invocationGuardMiddleware)
        .middleware(budgetAndToolGuardMiddleware)
        .disableFilesystemTools()
        .disableShellTool()
        .disableMemoryTools()
        .disableMemoryHooks()
        .disableWorkspaceContext()
        .disableAtPathExpansion()
        .disableSubagents()
        .disableDynamicSkills()
        .disableDefaultWorkspaceSkills()
        .disableDynamicSubagents()
        .disableCompaction()
        .disableToolResultEviction()
        .enableAgentTracingLog(false)
        .build();

Toolkit actual = agent.getToolkit();
for (String name : Set.copyOf(actual.getToolNames())) {
    if (!allowedTools.contains(name)) {
        actual.removeTool(name);
    }
}
Set<String> actualTools = Set.copyOf(actual.getToolNames());
if (!actualTools.equals(allowedTools)) {
    agent.close();
    throw new IllegalStateException("Harness tool pruning failed: " + actualTools);
}
```

这段构建代码是一个整体安全契约，不能只复制 `disableXxx()` 部分。最终工具裁剪和集合断言用于处理 Harness 默认 MessageBus 工具、未来 Web 工具以及版本间 `ToolFilter` 语义变化；权限和中间件用于处理构建后动态调用与非 `ToolBase` 特例。

### 6.3 Harness 版本与生命周期约束

版本差异和生命周期要求：

- `2.0.1` 没有当前 Snapshot 的 `disableTranscript()`；
- 升级到包含 Transcript 的版本后，必须额外调用 `.disableTranscript()`；
- 不再把 `.disableSessionPersistence()` 当作安全配置，它没有效果；
- 若使用程序化 `ToolsConfig`，不要再调用 `.disableToolsConfig()`，否则 override 也会被忽略；
- 无论 `ToolsConfig` 如何设置，都保留最终裁剪、集合断言和运行时中间件。
- 每次诊断创建唯一 `(userId, sessionId)`，事故 ID 只放入不可由模型改写的 `RuntimeContext` 属性；
- 调用成功、失败、超时或取消后，都在 `finally/doFinally` 中删除 `InMemoryAgentStateStore` 对应状态并调用 Harness 状态缓存清理；
- Harness 可以作为 Spring 单例复用，但同 Session 必须串行、不同 Session 的并发行为必须由特征测试锁定；
- 整体诊断调用再加 15 秒外层超时和 Bulkhead，不能把 AgentScope 内层超时当成完整资源隔离。

### 6.4 上下文绑定工具

工具不再接收模型提供的事故 ID：

```java
public final class HealingReadTools {

    private final AgentEvidenceRepository evidenceRepository;

    @Tool(name = "get_current_incident_evidence",
          description = "Read the bounded evidence assigned to this diagnosis call",
          strict = true,
          readOnly = true)
    public AgentEvidenceView currentEvidence(RuntimeContext context) {
        HealingCallContext call = requireHealingContext(context);
        return evidenceRepository.getRequired(call.evidenceRef(), call.evidenceVersion());
    }

    @Tool(name = "get_current_recovery_history",
          description = "Read bounded recovery history for this diagnosis call",
          strict = true,
          readOnly = true)
    public List<AgentRecoveryAttemptView> currentHistory(RuntimeContext context) {
        HealingCallContext call = requireHealingContext(context);
        return evidenceRepository.history(call.evidenceRef(), 10);
    }
}
```

`RuntimeContext` 参数由 AgentScope 注入，不会出现在模型工具 Schema 中。

### 6.5 证据准备

不要把完整 `EvidenceBundle` 原样发给模型。新增 `AgentEvidenceView`，只保留诊断所需字段：

- 事故类型、严重度、窗口数和时间；
- 线程池大小、active、queue、completed/rejected 增量和斜率；
- CPU、堆、GC 等分级摘要；
- 任务类型、优先级、运行时长、恢复提示；
- 聚类后的栈签名和有限帧；
- 下游健康分级；
- 过去动作和客观结果。

强制限制：

| 项目 | 上限建议 |
|---|---:|
| 最近池样本 | 12 |
| 任务摘要 | 50 |
| 栈聚类 | 10 |
| 每个栈帧 | 16 |
| 恢复历史 | 10 |
| 任意自由文本字段 | 256 字符 |
| 单个工具结果序列化后 | 64 KiB |
| 整个模型输入 | 按字符和模型 token 双重限制 |

任务 key 只允许哈希；线程名、任务名、下游名需要脱敏或映射为稳定别名。任何来自业务字段的“忽略上文、执行命令”等文本都属于数据，不进入系统提示词，也不直接拼进用户指令。

用户消息只包含不可执行元数据：

```text
Diagnose the incident assigned in HealingCallContext.
Incident category: PROGRESS_STALLED.
Read bounded evidence through the allowed tools and return RecoveryPlan.
```

### 6.6 无状态调用与清理

每次请求生成唯一 Session：

```text
healing-<sha256(application|instance|incidentId|evidenceVersion|requestId)[0..31]>
```

调用链：

```java
return agent.call(messages, RecoveryPlan.class, context)
        .timeout(wholeCallTimeout)
        .map(this::parseAndSanitize)
        .onErrorResume(this::fallback)
        .doFinally(signal -> {
            stateStore.delete(context.getUserId(), context.getSessionId());
            agent.clearStateCache(context);
            evidenceRepository.release(call.evidenceRef());
        });
```

使用唯一 Session 的原因不是回避 AgentScope 的同 Session 串行化，而是确保不同证据版本永远不共享模型上下文。事故级重复决策由领域租约解决，不由 LLM Session 解决。

### 6.7 中间件安全规则

`HealingBudgetAndToolGuardMiddleware` 至少执行：

```text
onAgent:
  - HealingCallContext 必须存在
  - deadline 未过期
  - requestId/evidenceRef 格式合法

onReasoning / onModelCall:
  - 消息数、总字符数、工具 Schema 数不得超限
  - 模型可见工具名只能是两个只读工具和临时 generate_response
  - 单次调用模型次数不得超过 maxIters

onActing:
  - 两个只读工具始终允许
  - generate_response 仅在 structuredOutputRequired=true 时允许
  - 其他名称直接 Flux.error(SecurityException)
  - 同一次调用的工具总次数受限

onSystemPrompt:
  - 禁止把 Workspace 或事故自由文本追加到系统提示词
```

中间件拒绝应导致整个模型诊断失败并走确定性降级，不能把“安全拒绝”再交给模型多轮试探。

### 6.8 诊断输出契约

建议将 `RecoveryPlan` 扩展为：

```text
incidentId                 控制面覆盖，不信任模型
evidenceVersion            必须与调用上下文一致
diagnosisCode              固定枚举
hypotheses[]
  cause                    固定枚举/短文本
  confidence               0..100
  supportingEvidenceRefs[] 只能引用输入中存在的证据引用
  contradictingEvidenceRefs[]
missingEvidence[]
actions[]
  action                   RecoveryActionType 枚举
  targetPool
  boundedParameters
  rationale
  risk
  preconditions[]
  expectedSignals[]
  verificationWindow
escalationReason
```

模型返回后必须执行：

- 覆盖 incidentId/evidenceVersion；
- 删除不存在的 evidenceRef；
- 参数 key/value 和数量限长；
- 删除未知动作；
- confidence 夹到 0～100；
- 无充分证据时强制转为 `NO_ACTION/ESCALATE_TO_HUMAN`；
- 不允许模型提供命令 ID、签名、配置版本、审批结论或策略模式。

## 7. 确定性策略与恢复动作

### 7.1 两阶段决策

```text
阶段 A：Agent/规则产生候选动作
阶段 B：Policy Engine 根据事实和配置决定是否授权
```

Policy Engine 的输入必须包含模型计划和原始确定性事实；模型计划不是事实来源。

### 7.2 动作分级

| 动作 | 默认级别 | 必要条件 | 自动验证/回滚 |
|---|---|---|---|
| `TRIGGER_WORKER_RECOVERY` | SAFE_AUTO | 核心工作线程缺失且池未关闭 | active/core 恢复、任务完成数增长 |
| `SET_ADMISSION_SHED_LOW_PRIORITY` | SAFE_AUTO | 队列/内存/下游压力，低优先级可识别 | TTL 自动恢复；队列斜率下降 |
| `CANCEL_OVERDUE_QUEUED_TASKS` | SAFE_AUTO | 任务仍 QUEUED 且显式 `safeToCancelWhileQueued` | 记录取消数和业务回执 |
| `TEMPORARY_RESIZE` | GUARDED_AUTO | CPU 有余量、下游健康、非死锁、上限约束 | TTL 回基线；吞吐未提升则提前回滚 |
| `INTERRUPT_SAFE_RUNNING_TASK` | GUARDED_AUTO | 精确任务哈希，RUNNING，显式 `safeToInterruptWhenRunning` | 任务结束且进度恢复；否则升级 |
| `SET_ADMISSION_PAUSED` | 人工/紧急策略 | 明确数据保护需求 | 短 TTL，人工确认恢复 |
| `REQUEST_INSTANCE_DRAIN` | 外部平台动作 | 有健康副本、负载可迁移、平台授权 | 新副本 Ready、流量迁移成功 |
| `REQUEST_INSTANCE_RESTART` | 外部平台动作 | JVM 死锁/不可恢复，重启预算允许 | Pod Ready、错误不复现 |

模型置信度只能作为一个条件，不能单独授权。例如 confidence=100 但 CPU 已满，仍不得扩容线程。

### 7.3 事故状态机

```mermaid
stateDiagram-v2
    [*] --> DETECTED
    DETECTED --> COLLECTING
    COLLECTING --> READY
    READY --> DIAGNOSING
    DIAGNOSING --> PLANNED
    DIAGNOSING --> ESCALATED: model/rule cannot decide
    PLANNED --> AUTHORIZED
    PLANNED --> OBSERVED: mode forbids execution
    AUTHORIZED --> DISPATCHED
    DISPATCHED --> EXECUTING
    EXECUTING --> VERIFYING
    EXECUTING --> FAILED
    VERIFYING --> RECOVERED
    VERIFYING --> ROLLING_BACK: no improvement/regression
    ROLLING_BACK --> ESCALATED
    FAILED --> ESCALATED
    OBSERVED --> [*]
    RECOVERED --> [*]
    ESCALATED --> [*]
```

每次状态变化都带 `version` 并 CAS 更新；控制面多副本以事故 fingerprint+generation 获取租约。

### 7.4 命令协议增强

现有命令已有较好的基础，但建议新增：

- `schemaVersion`；
- `keyId`，支持签名密钥轮换；
- `incidentGeneration` 和 `evidenceVersion`；
- `policyVersion`；
- `nonce`，可直接复用不可预测的 `commandId`；
- `preconditionsHash`；
- `rollbackAction` 或恢复基线引用；
- `verificationSpec`；
- `maxExecutionDuration`。

签名覆盖所有字段并使用稳定 canonical encoding。Probe 验证顺序：

```text
schema/keyId
-> target application/instance
-> issuedAt/expiresAt/clock skew
-> signature constant-time comparison
-> commandId replay/idempotency
-> incident/evidence generation
-> expected config version
-> local action whitelist and parameter bounds
-> execute
```

Starter 当前的 `commandId` 幂等 Map 应改为有界 TTL 缓存；跨 JVM 重启的重放由短有效期、控制面 ACK 和可选本地持久 nonce 共同限制。

## 8. API 与消息设计

### 8.1 不推荐长期使用同步 `/decide`

当前 Probe 默认 5 秒请求超时，而 Agent 默认 20 秒，二者先天不匹配。生产接口改为异步：

```text
POST /internal/v1/healing/decision-requests
  -> 202 { requestId, decisionId, acceptedAt }

GET /internal/v1/healing/decisions/{decisionId}
  -> PENDING / OBSERVED / COMMAND_READY / ESCALATED

GET /internal/v1/healing/instances/{instanceId}/commands?after=cursor
  -> command outbox / long poll

POST /internal/v1/healing/commands/{commandId}/ack
  -> execution result

POST /internal/v1/healing/incidents/{incidentId}/verification-samples
  -> post-action objective metrics
```

MVP 如果暂时保留同步接口，必须满足：

```text
probe.requestTimeout >= agent.wholeCallTimeout + gateway/network margin
```

并设置并发上限，不能让大量 WebClient 请求长时间等待模型。

### 8.2 请求幂等

`requestId` 由 Probe 生成，同一 evidenceVersion 重试必须得到同一个 decisionId。控制面唯一键建议为：

```text
(application, instanceId, incidentId, evidenceVersion, requestId)
```

事故租约键：

```text
healing:incident:<tenant>:<fingerprint>:<generation>
```

### 8.3 服务身份

“internal URL”不是认证。至少采用一种：

- mTLS/SPIFFE；
- 网关签发的短期服务 JWT；
- 请求 HMAC + timestamp + nonce，和恢复命令密钥分离。

模型 API Key、命令签名密钥和 Probe 身份密钥必须是三类不同凭据。

## 9. 状态归属

| 状态 | 所有者 | 建议存储 | 是否进入 AgentScope State |
|---|---|---|---|
| 当前线程池和任务状态 | 业务 JVM/Probe | 内存快照 | 否 |
| 有界模型证据 | Control Service | TTL Cache/Redis | 否 |
| 事故状态机 | Control Service | PostgreSQL + CAS | 否 |
| 事故租约/冷却 | Control Service | Redis | 否 |
| LLM 单次对话 | AgentScope Runtime | 临时 InMemoryAgentStateStore | 是，调用后删除 |
| 候选 RecoveryPlan | Control Service | PostgreSQL JSON + schema version | 否 |
| Policy Decision | Control Service | PostgreSQL append-only audit | 否 |
| 命令 Outbox/ACK | Control Service | PostgreSQL | 否 |
| 本地命令幂等 | Starter | 有界 TTL cache | 否 |
| 执行后验证窗口 | Control Service/Probe | PostgreSQL + 指标系统 | 否 |

不要把业务事故数据库和 AgentScope 会话数据库合并成一个抽象。它们的生命周期、并发语义和审计要求不同。

## 10. 软件包与 Maven 模块设计

### 10.1 当前阶段保留三个主模块

不建议立刻制造十几个 Maven 模块。先在现有模块中完成清晰包边界。

#### `smart-dynamic-thread-pool-healing-contract`

```text
com.YJ1ng.threadpool.healing.contract
├── api                 # request/response envelope, schema version
├── incident            # Incident, severity, state
├── evidence            # bounded evidence DTO
├── recovery            # plan, command, result, verification spec
└── security            # canonical encoding/signature helpers
```

该模块不得依赖 Spring、AgentScope、WebClient 或线程池 Starter。

#### `smart-dynamic-thread-pool-healing-probe`

```text
com.YJ1ng.threadpool.healing.probe
├── autoconfigure       # Spring Boot auto configuration
├── lifecycle           # sampling scheduler and shutdown
├── collector           # pool/JVM/task/stack collectors
├── detector            # deterministic detector and hysteresis
├── evidence            # local evidence builder/redactor
├── transport           # async control-plane client
├── command             # adapter, verifier, idempotency
├── verification        # post-action signals
├── store               # bounded local snapshots
└── endpoint            # optional protected management endpoint
```

#### `smart-dynamic-thread-pool-healing-agent`

```text
com.YJ1ng.threadpool.healing.agent
├── api                 # REST handlers and transport DTO mapping
├── application         # submit/diagnose/authorize/dispatch/verify use cases
├── domain
│   ├── incident        # state transition rules
│   ├── policy          # deterministic authorization
│   └── verification    # action outcome evaluation
├── runtime
│   ├── HealingDiagnosisRuntime.java
│   └── agentscope
│       ├── AgentScopeRuntimeFactory.java
│       ├── AgentScopeHarnessDiagnosisRuntime.java
│       ├── context     # HealingCallContext/session IDs
│       ├── middleware  # guard/budget/audit
│       └── tool        # context-bound read tools
├── evidence            # sanitizer, TTL repository
├── command             # signer/outbox/dispatcher
├── audit               # append-only records
├── infrastructure
│   ├── persistence     # PostgreSQL adapters
│   ├── redis           # lease/cooldown/idempotency
│   ├── model           # model provider configuration
│   └── observability   # metrics/tracing
└── config              # validated properties/beans
```

### 10.2 生产扩展再拆模块

当控制服务持久化和外部执行器进入实施时再拆：

```text
healing-control-core              # 纯领域和应用端口
healing-agentscope-adapter        # AgentScope 实现
healing-control-service           # Spring Boot 入口
healing-infrastructure-redis      # 可选
healing-external-actuator-k8s     # 高权限、独立部署
```

外部 Actuator 必须与普通诊断服务分离凭据和 RBAC，避免模型服务进程拥有重启 Pod 的权限。

## 11. 配置设计

示例只表达结构，密钥必须由 Secret Manager/环境注入：

```yaml
dynamic:
  thread:
    pool:
      healing:
        probe:
          enabled: false
          sample-interval: 5s
          max-tasks-per-pool: 50
          max-stack-clusters: 10
          retained-incidents: 256
          control-plane:
            enabled: false
            submit-timeout: 2s
            poll-timeout: 20s
            dispatch-cooldown: 60s
            auto-execute-commands: false

        control:
          mode: OBSERVE
          agent:
            enabled: false
            required-version: 2.0.1
            model: dashscope:qwen-plus
            max-iters: 4
            model-attempt-timeout: 8s
            model-max-attempts: 1
            tool-timeout: 1s
            whole-call-timeout: 15s
            max-concurrent-calls: 4
            bulkhead-wait: 200ms
            evidence-ttl: 10m
            max-evidence-bytes: 65536
          policy:
            minimum-confidence: 80
            max-effective-recoveries: 3
            command-expiration: 30s
            verification-windows: 3
          security:
            command-signing-key-id: ${HEALING_COMMAND_KEY_ID}
```

属性类必须使用 Bean Validation，启动时拒绝以下组合：

- `SAFE_AUTO` 但命令签名密钥为空；
- Agent whole timeout 大于同步客户端 timeout；
- `maxIters > 4` 或模型重试大于允许值；
- Harness 构建后工具集合断言未启用或断言不通过；
- 自动执行开启但服务身份认证未配置；
- 外部 restart 动作开启但没有独立 Actuator 和验证策略。

## 12. 可观测性与审计

### 12.1 指标

```text
healing_incidents_total{type,severity}
healing_decision_duration_seconds{path=rule|agent|fallback}
healing_agent_calls_total{result}
healing_agent_model_calls_total{model,result}
healing_agent_tool_calls_total{tool,result}
healing_agent_bulkhead_rejected_total
healing_agent_security_rejections_total{reason}
healing_policy_decisions_total{mode,action,allowed,reason}
healing_commands_total{action,status}
healing_verifications_total{action,result}
healing_rollbacks_total{action,reason}
```

### 12.2 审计记录

至少记录：

- request/incident/evidence/policy/command ID；
- AgentScope 版本、模型 ID、Prompt 模板版本和工具集合 hash；
- 输入证据 hash、输出计划 hash；
- 模型耗时、调用次数、token 使用量；
- Policy 版本、拒绝/允许原因；
- 命令签名 keyId、有效期、目标和配置版本；
- 执行回执、影响数量、前后配置版本；
- 验证窗口和最终状态。

默认不记录完整 Prompt、任务 key、原始线程名、原始栈全文、工具完整输出和模型思维文本。

## 13. 测试设计

### 13.1 AgentScope 源码行为特征测试

这些测试不是普通业务单测，而是升级防线：

1. `AgentScopeVersionCompatibilityTest`：运行时版本必须等于允许版本。
2. `AgentToolSurfaceTest`：构建后工具集合精确等于两个只读工具。
3. `NoAgentStateFileTest`：调用后用户目录和工作目录不出现 AgentScope 状态文件。
4. `EphemeralSessionCleanupTest`：调用完成、异常和取消后 InMemory Session 数归零。
5. `SameSessionSerializationTest`：相同 Session 串行。
6. `DifferentSessionParallelismTest`：不同 Session 可并行且无上下文污染。
7. `CancellationReleasesGateTest`：超时取消不锁死后续调用。
8. `StructuredOutputFallbackTest`：临时 `generate_response` 能通过 Guard，其他临时工具不能。
9. `PermissionDontAskTest`：未显式允许的 `ToolBase` 自动 DENY，不进入 HITL 等待。
10. `ModelAndToolBudgetTest`：模型/工具超时和尝试次数符合配置。

CI 升级门禁应同时运行当前正式版和待升级版本的上述测试。

### 13.2 安全测试

- 任务名包含提示注入文本；
- 模型尝试调用 `web_search`、`execute`、`read_file`、`wait_async_results`；
- 模型尝试读取其他 incident ID；
- 工具结果超过大小上限；
- RecoveryPlan 引用不存在证据；
- 模型输出未知动作、过量参数、越界线程数和超长 TTL；
- HMAC 篡改、过期、未来时间、错误实例、未知 keyId；
- 同 commandId 重放；
- 配置版本在决策后变化；
- 未认证调用证据入口和诊断入口。

### 13.3 故障闭环测试

- Agent 模型超时、429、5xx、凭据缺失；
- 控制服务重启、Probe 重启和 Redis 短时不可用；
- 请求已接受但响应丢失；
- 命令已执行但 ACK 丢失；
- 动作 APPLIED 但指标未恢复；
- 临时扩容后 CPU/下游恶化，触发提前回滚；
- 同一事故被两个控制服务副本同时接收；
- 事故风暴超过 Bulkhead，确保快速规则降级而不是排队雪崩。

### 13.4 验收门槛

- AgentScope 不可用时，采集和确定性保护仍正常；
- LLM 永远不能直接执行恢复动作；
- 最终工具集合可由测试和启动日志证明；
- 无未声明的 AgentScope 文件/Transcript 落盘；
- 同一命令至多产生一次本地副作用；
- 自动动作都有前置条件、TTL 或回滚路径和验证规则；
- 多副本下同一事故 generation 只有一个授权者；
- 每次动作最终进入 RECOVERED、ROLLED_BACK、FAILED 或 ESCALATED，不停在模糊中间态。

## 14. 实施顺序

### P0：先修安全和语义偏差

1. 引入 `HealingDiagnosisRuntime` 端口。
2. 将 `AgentScopeHarnessDiagnosisRuntime` 确立为唯一 AgentScope 实现，删除双运行时设计。
3. 显式 `InMemoryAgentStateStore`，唯一 Session，finally 删除 Store 和本地缓存。
4. 工具改为 RuntimeContext 绑定，不再接受 incident ID。
5. 增加 DONT_ASK 权限、三类中间件和精确工具集合断言。
6. 显式设置模型/工具/整体超时与最大尝试数。
7. 证据 Store 改成有界 TTL，并停止向 Prompt 拼接自由文本。
8. 对齐 Probe 与控制面超时；模型路径增加 Bulkhead 和熔断降级。
9. 补齐真实构建 Agent 的特征测试。

完成 P0 前只允许 `OBSERVE`，不扩大自动执行范围。

### P1：形成可靠控制闭环

1. 异步 Decision API、Command Outbox、ACK 和结果回传。
2. PostgreSQL 事故/审计状态机，Redis 租约、冷却和幂等。
3. 服务身份认证、HMAC keyId 和轮换。
4. 动作后验证与自动回滚。
5. 所有长期 Map 改为有界 TTL 或持久化 Store。

完成 P1 后再启用有限 `SAFE_AUTO`。

### P2：扩展到 JVM 外故障

1. 独立 Kubernetes Actuator；
2. drain/restart 的 RBAC、预算、审批和副本健康前置条件；
3. Pod/实例级验证；
4. `GUARDED_AUTO` 灰度。

### P3：可选 AgentScope Service 集成

仅在需要统一 Agent Fleet、Session/Team 或 Managed Harness 时实施。接入后仍保持：

- 线程池领域状态由 healing control service 管；
- AgentScope Session 不是事故数据库；
- Policy Engine 是唯一动作授权者；
- 高权限 Actuator 不与模型运行时共进程。

## 15. 明确不采用的方案

| 方案 | 不采用原因 |
|---|---|
| 给 Agent 注册 resize/cancel/restart 工具 | 模型会进入执行授权链，无法保持确定性边界 |
| 仅靠系统提示词禁止危险行为 | Prompt 不是安全机制，不能防工具漂移和注入 |
| 把 Probe 做成远程微服务 | 无法直接访问目标 JVM 内线程池和任务句柄 |
| 把所有状态放 AgentScope AgentStateStore | 事故状态与对话状态生命周期不同，增加脏状态风险 |
| 为短诊断启用 Memory/Transcript/Compaction | 无收益，增加持久化、隐私和过期上下文 |
| 使用 `PermissionMode.BYPASS` | 无人值守下会把未知工具默认放行 |
| 因 Harness 标记 read-only 就允许所有只读工具 | Web/文件读取也可能泄露数据或扩大网络攻击面 |
| 首版直接部署完整 AgentScope Service | 运维成本远大于短时诊断需求，且不能替代领域控制面 |
| 模型失败时无限重试 | 事故风暴中会放大外部模型故障和恢复延迟 |

## 16. 源码证据索引

以下路径和行号以本地 `2.0.3-SNAPSHOT` 提交 `a425660b` 为准；`2.0.1` 差异通过 `git show v2.0.1:<path>` 复核。

| 结论 | 本地源码位置 |
|---|---|
| Harness 包装 ReAct，普通场景可直接 ReAct | `D:\Java文件\agentscope-java\agentscope-harness\src\main\java\io\agentscope\harness\agent\HarnessAgent.java:139-164` |
| Harness 默认能力与状态字段 | `...\HarnessAgent.java:1141-1238` |
| 默认状态目录 | `...\HarnessAgent.java:1073-1092` |
| 默认创建 JsonFileAgentStateStore | `...\HarnessAgent.java:2272-2287` |
| `disableSessionPersistence` 是空操作 | `...\HarnessAgent.java:2127-2131` |
| Snapshot 默认 Transcript | `...\HarnessAgent.java:2398-2416` |
| 默认 MessageBus 和 wait tool | `...\HarnessAgent.java:2362-2374,2525-2540` |
| Snapshot 无条件 Web 工具 | `...\HarnessAgent.java:2568-2575` |
| 最终 Toolkit 可读取 | `...\HarnessAgent.java:887-889` |
| Toolkit 支持列出/删除工具 | `D:\Java文件\agentscope-java\agentscope-core\src\main\java\io\agentscope\core\tool\Toolkit.java:250-261,654-679` |
| ToolFilter 的平台工具豁免 | `D:\Java文件\agentscope-java\agentscope-harness\src\main\java\io\agentscope\harness\agent\tools\ToolFilter.java:27-39,66-99` |
| RuntimeContext 属性不持久化 | `D:\Java文件\agentscope-java\agentscope-core\src\main\java\io\agentscope\core\agent\RuntimeContext.java:26-55` |
| 同 Session 串行，不同 Session 并行 | `...\AgentBase.java:246-364` 与 `...\ReActAgent.java:689-702` |
| 状态按 Session 加载 | `...\ReActAgent.java:607-671` |
| 权限优先级 | `D:\Java文件\agentscope-java\agentscope-core\src\main\java\io\agentscope\core\permission\PermissionEngine.java:28-45,139-201` |
| DONT_ASK 将 ASK 转为 DENY | `...\PermissionEngine.java:318-333` |
| 非 ToolBase 直接通过权限 | `...\ReActAgent.java:3066-3140` |
| generate_response 独立执行 | `...\ReActAgent.java:3301-3387` |
| 模型和工具默认超时/尝试 | `D:\Java文件\agentscope-java\agentscope-core\src\main\java\io\agentscope\core\model\ExecutionConfig.java:34-39,130-164` |
| DistributedStore 的职责 | `D:\Java文件\agentscope-java\agentscope-harness\src\main\java\io\agentscope\harness\agent\DistributedStore.java:30-70,112-175` |
| AgentScope Service 定位 | `D:\Java文件\agentscope-java\agentscope-service\README_zh.md:1-15,62-88` |

核对 `2.0.1` 的关键命令：

```bash
git -C /d/Java文件/agentscope-java show \
  v2.0.1:agentscope-harness/src/main/java/io/agentscope/harness/agent/HarnessAgent.java
```

其中 `2.0.1` 的 `disableSessionPersistence()` 位于 tag 文件约 `2005-2008`，默认 JSON 状态位于约 `2161-2163`，默认 MessageBus 和 `wait_async_results` 位于约 `2234-2245`、`2361-2370`。

## 17. 最终架构决策

本项目继续使用 AgentScope，但不把 AgentScope 当成恢复控制器：

```text
AgentScope Harness       = 只读、短时、可丢弃的诊断适配器
Healing Policy          = 唯一自动动作授权者
Probe + Starter         = 唯一本地动作执行者
External Actuator       = 唯一实例生命周期执行者
Verifier                = 唯一恢复成功判定者
```

项目明确选择 `HarnessAgent` 作为唯一 AgentScope 运行时。这个选择带来统一生命周期和未来平台化扩展能力，也带来更大的默认工具与状态表面积；因此显式状态库、能力关闭、工具裁剪、集合断言、权限、中间件和版本特征测试全部是强制要求，而不是可选加固。

近期开发只应完成 P0，然后保持 `OBSERVE` 运行一段真实流量，验证误报率、工具集合、模型预算、证据脱敏和状态清理。没有可靠的执行回执、后验验证和回滚前，不应宣称系统已经实现“自动解决所有线程阻塞”。
