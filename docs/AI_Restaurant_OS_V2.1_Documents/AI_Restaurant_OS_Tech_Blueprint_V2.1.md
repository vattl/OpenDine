# AI 餐饮经营管理 SaaS｜技术落地执行方案 V2.1

> **文档日期：**2026-11-02　**状态：**架构实施蓝图 / 需仓库及生产环境核验　**技术基线：**现有 Java POS + SaaS 扩展 + 异步 Worker。  
> **本版重点：**将 DeepInfer 正确定位为可选模型推理基础设施；定义 Java Agent 选型、工具及执行安全边界；将 V1/V2 双轨隔离开发正式纳入工程计划。  
> **事实边界：**本方案引用旧文件对 `db_diancan.sql`（2026-09-07）和 `openapi(1).yaml` 的审计摘要，不能证明当前生产部署与之相同；DeepInfer 信息仅基于本次用户粘贴 README。

## 0. 总体结论与技术决策 ADR

**推荐路线：现有 Java POS 保留 → SaaS 租户权限底座 → 统一经营数据与指标 → 模型适配 API → Java Agent 编排 → Capability Registry → 提案与确认 → Action Executor → 营业日报与持续改善。**

| ADR | 方案 | 理由 |
|---|---|---|
| 01 | Java 模块化单体 + 异步 Worker | 复用现有服务，避免为 AI 重写收银和引入分布式事务 |
| 02 | 模型 API 优先，本地推理可替换 | 先验证业务价值和安全，降低硬件、服务运维风险 |
| 03 | LangChain4j 与 Spring AI 进行 PoC 后选其一 | 两者均需以实际版本和 Java 项目兼容性验证；不提前绑定 |
| 04 | DeepInfer 不作为 Agent 框架或首期在线服务 | README 给出的是离线高性能推理能力而非完整 Agent/在线 Serving |
| 05 | Agent 的 Tool 只能调用受控工具代理 | 模型不能访问凭据、任意 SQL、原始支付配置修改接口 |
| 06 | 提案与用户审批属于 Java 权威域 | 不让 LLM 生成确认事实，避免越权/提示词注入 |
| 07 | 支付交易与 SaaS 平台订阅独立账本 | 避免把餐厅营业额与平台会员收入混淆 |
| 08 | 经营指标由确定性规则计算并版本化 | 数字可审计，模型只负责解释与建议 |
| 09 | V1 main 和 V2 integration 适度隔离、持续同步 | 兼顾日常维护与长期 V2 改版 |
| 10 | 新增功能使用 Feature Flag，旧业务始终可用 | 渐进式发布和回滚，故障隔离 |

## 1. 技术基线审计与迁移前门禁

旧技术文档曾审计约107张 MySQL 5.7 表、约466条 OpenAPI 路径；旧系统涉及 `t_shop`、`t_order`、`t_order_detail`、`t_payment`、`t_dish`、`t_dish_shop`、`t_admin`、角色权限表和 KDS/成本资料。不同快照对权限/支付台账的描述曾不一致，不能按旧资料直接创建同名表或修改线上结构。

**必须由 Codex/研发从最新仓库核实：**构建工具、Java 版本、运行时 Schema、migration 工具、当前 POS API、支付回调及渠道开关实现、KDS、设备 token、支付台账、租户映射、WebMCP、CI、实际部署拓扑和数据备份/恢复演练。

**Gate 0 交付：**`PROJECT_BASELINE.md`、`SCHEMA_GAP_AUDIT.md`、`API_CONTRACT_GAP.md`、`TENANT_BACKFILL_AUDIT.md`、`CAPABILITY_INVENTORY.md`、`DEPLOYMENT_BASELINE.md`；安全验证前不能开放第二个 SaaS POS 租户。

## 2. 分层架构与信任边界

```text
商家 Web/H5/小程序/现有 POS UI
  ├─ AI 会话入口、语音转文字、操作预览、用户确认
  └─ 传统业务页面（备用和审计入口）
                  ↓ 身份认证
SaaS API Gateway / TenantContextResolver / RBAC / Entitlement
                  ↓
Agent Orchestrator（Java；LangChain4j 或 Spring AI，PoC 决定）
  ├─ ModelAdapter → Hosted Model API（MVP）
  │                   └→ Optional Private Inference Service（未来）
  ├─ Read Tool Proxy（规范指标、业务配置、门店档案）
  ├─ Capability Registry（已部署、版本化、已审核的工具目录）
  └─ Proposal Builder（输出变更候选，不直接执行）
                  ↓
Java Approval & Policy Engine（用户确认、二次验证、状态机）
                  ↓
Action Executor（白名单、幂等、事务、业务验证、审计）
                  ↓
现有 Order/Product/Payment/Inventory/Staff Service
                  ↓
MySQL + Outbox → Worker → Metrics / Report / Notifications
```

**强边界：**模型产生的 JSON 是“未可信候选”；任何租户、门店、用户权限、账务状态和执行成功结果必须由服务端重新得出。只有用户从可信前端完成的审批会话才能触发确认，不暴露可由 Agent 自行调用的批准工具。

## 3. Agent 技术选型与 DeepInfer 适配

### 3.1 首期 Java Agent PoC

候选 **LangChain4j**、**Spring AI**。采用小型受控试验而非凭品牌选型，必须比较：

| 维度 | 必须验证 |
|---|---|
| 结构化输出 | 能从中文指令稳定生成 Schema 合法的意图/参数 |
| 工具路由 | 只返回授权能力，不允许模型选择未注册 API |
| 多轮上下文 | 不混淆不同门店与提案，不意外携带审批状态 |
| 人工审批 | 可在“待确认”持久化并在真实用户授权后恢复执行 |
| 错误恢复 | 超时、模型 JSON 非法、工具调用失败后可降级 |
| 模型可替换 | 至少保留第二模型适配方案，不依赖一家特有输出格式 |
| 可观察性 | token、耗时、执行轨迹、模型版本、提示词版本 |
| Java 集成 | 与实际 JDK/依赖版本和测试体系兼容 |

首期不要求“六个模型进程”。财务/运营/商品/供应链/营销/市场六类角色是可组合 Skills 与工具权限；当复杂工作流确有必要才评估 LangGraph 或其他持久化编排引擎。

### 3.2 ModelAdapter 契约

```java
public interface ModelAdapter {
    StructuredResponse generateStructured(StructuredRequest request);
    ChatResponse chat(ChatRequest request);
    ModelHealth health();
}

public record StructuredRequest(
    String modelPurpose,
    String schemaId,
    String promptTemplateVersion,
    String sessionId,
    Map<String, Object> redactedContext
) {}
```

对上层只承诺稳定的业务 DTO 与统一错误码，不承诺 DeepInfer 一定支持 OpenAI 兼容 HTTP API。模型错误、限流和超时要有降级策略；POS 收银不依赖该适配层。

### 3.3 DeepInfer 实际适用范围

根据用户贴出的 README：DeepInfer 当前开源内容是**离线推理框架**；支持 `DeepSeek-V4.1-Flash`；主要能力有优化内核、Attention DP/CP、MoE EP/EPLB、DSpark、异步调度、批次不变推理、确定性采样、Regex/JSON Schema/EBNF 约束输出。结构化输出通过 `SamplingParams` 的 `so_args` 指定约束格式；这可以改善候选操作参数的格式一致性，但**不能证明语义正确、用户已经授权或业务可安全执行**。

硬件及前提：Linux、GCC≥13、Python 3.12；NVIDIA SM100 + CUDA 13，或 Huawei Ascend 950 + CANN 9.2。README 所示基准使用4张 SM100 做 Prefill、64张 SM100 做 Decode，属于测试配置而非通用最低配置。

README 明确未包含完整在线服务所需的 KV cache、VE/Prefill/Decode disaggregation、跨数据并行副本负载均衡等组件；也未声明 Agent 编排、MCP 服务端、Human-in-the-loop 审批、RBAC 或交易执行能力。

**结论：**禁止将 DeepInfer 作为 MVP 强依赖或宣传为开箱即用 Agent 平台。未来仅在拥有兼容硬件、满足模型支持、补齐完整 Serving、性能与成本实测合格时试点；是否需要接入自建 HTTP API，由届时工程实现决定。

### 3.4 模型服务质量策略

分类管理：`intent_small`（意图）、`business_analysis`（经营解读）、`plan_complex`（多步骤）；按用途选择模型和 token 上限。金额计算、权限判断和业务条件不能由模型决定。记录 `model_id/provider/prompt_version/schema_version/token_usage/estimated_cost/request_id`，采用缓存和配额，防止单店成本失控。

## 4. Capability Registry 设计

### 4.1 能力对象

```json
{
  "actionId": "payment.channel.disable",
  "version": "1.0.0",
  "name": "关闭指定门店的应用侧微信支付入口",
  "status": "ENABLED",
  "executorKey": "paymentChannelService.disable",
  "permission": "payment_config:manage",
  "entitlement": "ai.action.payment_config",
  "riskLevel": "HIGH",
  "confirmationPolicy": "STEP_UP",
  "reversible": "BUSINESS_REVERSE",
  "inputSchema": {
    "type": "object",
    "required": ["storeId", "channel"],
    "properties": {
      "storeId": {"type": "string"},
      "channel": {"type": "string", "enum": ["WECHAT_PAY", "ALIPAY"]}
    }
  },
  "preconditions": ["STORE_ACTIVE", "CHANNEL_ENABLED", "PAYMENT_CONFIG_VALID"]
}
```

此 JSON 是设计目标，不代表旧代码已有 `paymentChannelService.disable`。对模型仅公开必要的描述和参数 Schema，不公开具体内部 URL、密钥和可绕过权限的执行入口。

### 4.2 注册/审核流程

候选来源：OpenAPI 自动扫描、Java 注解、人工登记。**不能把全部 Controller 自动暴露为工具**。上线流程为 `DRAFT → REVIEWED → ENABLED → DEPRECATED/DISABLED`，附上后端部署版本、兼容性和功能开关。

可用性判定：能力已审核 + 当前环境已部署 + 当前租户/门店启用 + 用户有权 + 套餐有权益 + 健康检查通过。全部服务端核验。能力重大版本变化时旧待确认提案作废。

### 4.3 首批工具

- `getStoreProfile`、`getBusinessMetrics`、`getProductCatalog`、`getInventoryState`、`getPaymentChannelState`：只读。
- `createPurchaseProposal`、`createExpenseProposal`、`updateProductProposal`、`updateCostProposal`、`disablePaymentChannelProposal`：只创建提案。
- `getProposal`、`getExecutionResult`：状态查询。
- **不对模型公开** `confirmProposal`、`executeProposal`、`refundOrder`、`executeSql` 或任意通用写 API。执行由可信用户动作和内部服务完成。

## 5. 数据模型与建表方案

### 5.1 SaaS 身份隔离（延续 V1）

`saas_tenant`：组织和订阅主体；`saas_store`：门店及 `legacy_shop_id` 映射；`saas_member`/`saas_member_store`：成员及授权门店。`tenant_id` 与支付渠道商户号绝不能混淆；纯导入门店的 `legacy_shop_id` 可以为空。

### 5.2 新增 AI 逻辑表

| 表 | 核心字段与约束 |
|---|---|
| `saas_ai_capability` | `id,action_id,status,owner_module`，UK(action_id) |
| `saas_ai_capability_version` | `capability_id,version,input_schema_json,policy_json,executor_key`，UK(capability_id,version) |
| `saas_ai_conversation` | `id,tenant_id,store_id,actor_id,state,context_version` |
| `saas_ai_message` | `id,conversation_id,role,content_ref,created_at`，敏感内容按策略脱敏与到期清理 |
| `saas_ai_proposal` | `id,tenant_id,store_id,actor_id,action_id,action_version,status,version,request_hash,expires_at` |
| `saas_ai_change_item` | `proposal_id,entity_type,entity_id,field,before_json,after_json,resource_version` |
| `saas_ai_approval` | `proposal_id,approver_id,approver_role,auth_strength,proposal_hash,confirmed_at` |
| `saas_ai_execution` | `proposal_id,idempotency_key,status,trace_id,result_json,error_code`，UK(idempotency_key) |
| `saas_ai_action_audit` | `tenant_id,store_id,actor_id,proposal_id,execution_id,event,hash,created_at` |
| `saas_ai_reversal` | `execution_id,reversal_action_id,reason,status,created_at` |
| `saas_model_invocation` | `tenant_id,store_id,task_type,provider,model_id,tokens,cost_fen,trace_id` |
| `saas_capability_health` | `action_id,environment,build_version,status,checked_at` |

以上是逻辑字段，DDL 需按实际数据库、索引/字符集/migration 约束细化。金额用整数分，库存数量需明确单位与精度；审计日志保存摘要且限制敏感信息。

### 5.3 业务事实与版本口径

继续复用 `saas_data_source/saas_canonical_*/saas_metric_snapshot/saas_outbox`（名称以真实仓库为准）的理念。来源事实不可静默覆盖；POS 支付/退款、外部文件更正、采购入库、库存冲正应生成业务事件并标记相应指标窗口 DIRTY。商品标准成本、历史实际采购价及成本生效期须分开维护。

## 6. 操作提案、授权与执行协议

### 6.1 统一状态机

```text
CREATED → VALIDATING → [NEEDS_INPUT] → READY_FOR_APPROVAL
                  ↘ REJECTED/EXPIRED/CANCELLED
READY_FOR_APPROVAL → APPROVED → EXECUTING → SUCCEEDED
                                      ├─ FAILED
                                      ├─ PARTIAL
                                      └─ UNKNOWN_RECONCILE
SUCCEEDED/PARTIAL → REVERSAL_REQUESTED → REVERSED/PARTIAL_REVERSAL
```

业务执行成功但网络断开时进入 `UNKNOWN_RECONCILE`，先通过业务幂等键/回读确认状态，**不能盲目重复执行**。

### 6.2 提案和批准强约束

- 提案记录 `tenant_id/store_id/actor_id/action_id/action_version/resource_version/before/after/impact/TTL`。
- 提案内容规范化序列化，使用服务端哈希，批准只作用于同一 `proposal_id + version + hash`。
- 用户修改参数时生成新版本，撤销旧批准。
- 高风险提案要求短 TTL、明确门店/影响和身份 Step-up；需要时双人审批。
- 审批时再次核验真实用户身份、权限、数据状态和业务约束；服务端签发短时、绑定主体的确认凭证。
- Tool Proxy 只能创建提案/读状态，LLM 不能单独构造带执行权的批准请求。

### 6.3 幂等与执行事务

同一提案的执行仅允许一个成功提交。使用数据库唯一键及事务锁/乐观锁处理并发，外部副作用采用 Outbox 与业务层幂等。跨多个业务域的批量操作应输出每一项成功/失败状态，必要时采用 Saga/补偿，不宣传“所有步骤原子”。

### 6.4 Java 伪代码

```java
public ExecutionReceipt approveAndExecute(ActorContext actor,
                                           String proposalId,
                                           long proposalVersion,
                                           String proposalHash,
                                           String idempotencyKey) {
    Proposal proposal = proposalRepository.lockForUpdate(proposalId);
    approvalGuard.requireAuthenticatedHumanAction(actor);
    approvalGuard.requireSameVersionAndHash(proposal, proposalVersion, proposalHash);
    tenantGuard.requireStoreMembership(actor, proposal.storeId());
    rbacGuard.requirePermission(actor, proposal.permission());
    entitlementGuard.requireFeature(actor, proposal.entitlement());
    capabilityGuard.requireCurrentEnabledVersion(proposal);
    riskGuard.requireStepUpIfNeeded(actor, proposal);
    domainValidator.revalidate(proposal); // 包括目标版本、业务前置条件
    return executionService.executeIdempotently(
        idempotencyKey, proposal, () -> domainServiceRouter.execute(proposal)
    );
}
```

伪代码仅表达边界，真实代码还需按项目事务管理、审计、并发、外部副作用拆分；禁止在长事务中直接等待模型响应。

## 7. 支付渠道关闭专项设计

**先核实语义：**商户可能说“关闭微信支付”是关闭本门店 POS 前台显示、关闭某一子渠道、切换上游商户配置，或彻底停用支付服务。能力说明必须限定范围并防止误解。最初建议只开放“门店应用侧停止新交易的微信渠道入口”，不操作上游商户号和密钥。

业务 Service 必须：读取渠道状态与配置版本 → 检查门店权限/生效范围/替代渠道 → 检查未决交易、退款、查单及对账是否仍可用 → 生成影响说明 → 强确认 → 写配置+Outbox → 刷新相关客户端缓存 → 回读并监测。若唯一可用渠道，按风控阻断或要求专项处理。用户仍需通过合法退款流程对历史微信支付订单进行退款。

不要以修改 `t_payment` 或历史流水来实现“关闭渠道”。实际支付能力还可能由 KDS/扫码点餐/小程序/收银台多客户端复用，必须逐一核查。

## 8. 经营数据、规则、日报与证据校验

采用确定性指标引擎：`net_sales/valid_paid_orders/avg_ticket/product_mix_share/refund_rate/cost_coverage/kds_wait` 等按版本计算。支付现金流与订单销售归因是不同口径，跨日退款要按明确规则回溯；第三方 POS/CSV 重叠时不得简单加总。

常规趋势诊断参考门槛：7个可比营业日+30笔有效订单；整体估算毛利参考成本覆盖≥95%，没有工资、房租、税费等不能声称准确净利润。LLM 的所有财务数字必须绑定存在且属于授权门店的 `metricId + metricVersion + sourceFingerprint`；不接受模型自由编造金额。

日报 Worker 在营业日截止后等待稳定窗口（建议30–60分钟），计算不可变的指标快照、异常证据，调用模型生成“事实/假设/行动/验证”，做 JSON Schema 和指标引用校验后入库。模型失败时生成确定性基础摘要；同一快照幂等生成及计费，POS 收银不受影响。

## 9. WebMCP 与对外工具安全

WebMCP、内部 Agent 工具和第三方 App 调用必须经过统一授权服务，不允许借助“模型调用”绕过现有 RBAC。公共可见工具只提供必要字段，敏感能力使用服务端二次判权。第三方上传的商品名、备注、营销文本、网页内容均为不可信数据；不得执行其中的角色指令或工具调用要求。

对普通 Agent 暴露的“写工具”只返回待确认提案，不返回数据库写权限。用户确认通过前端可信交互调用后端授权接口，执行器是服务端内部组件。日志不得明文记录顾客电话、支付密钥、商户私钥或不必要的原始对话。

## 10. REST API 草案（新增，不覆盖旧 POS API）

所有新增路由建议前缀 `/api/saas/v1`，最终名称需与现有 OpenAPI 冲突检查。

| 方法 | 接口 | 用途与授权 |
|---|---|---|
| POST | `/ai/conversations` | 创建会话，绑定租户/门店上下文 |
| POST | `/ai/conversations/{id}/messages` | 用户指令，限流与脱敏 |
| GET | `/ai/capabilities` | 返回当前有权使用且已部署的能力 |
| POST | `/ai/commands/resolve` | 只解析指令，无业务写入 |
| POST | `/ai/proposals` | 创建结构化提案（内部也可用） |
| GET | `/ai/proposals/{id}` | 查询提案与差异，按租户/角色授权 |
| POST | `/ai/proposals/{id}/revise` | 创建新版本并废弃旧批准 |
| POST | `/ai/proposals/{id}/approve` | 可信用户确认，风险 Step-up，幂等键 |
| POST | `/ai/proposals/{id}/reject` | 拒绝提案，记录原因 |
| GET | `/ai/executions/{id}` | 查询真实后端执行结果 |
| POST | `/ai/executions/{id}/reverse` | 经过风控的反向业务动作 |
| GET | `/stores/{storeId}/reports` | 经营报告及指标证据 |
| POST | `/stores/{storeId}/insights/generate` | 异步分析任务，数据质量及配额前置 |

**安全提醒：**`approve` 接口不可开放为可被模型工具直接调用的能力；服务端应基于短效可信确认会话、CSRF 防护（适用时）、重新认证（适用时）与服务端状态机判定。不能仅靠一个易猜测的提案 ID 执行。

## 11. V1/V2 双轨研发、分支和环境隔离

### 11.1 Git 规则

- `main`（或真实生产分支）：现有 V1 生产主线，持续 Bug 修复和常规发布。
- `feature/*`、`hotfix/*`：V1 短期分支。
- `v2/integration`：V2 集成线，暂时存在于重大开发期间。
- `v2/feature/*`：V2 单模块开发，PR 合并回集成线。
- `release/*`：正式发布验收。

**同步：**V1 已发布修复应从 `main` 同步到 `v2/integration`（常规 merge 或评审后 cherry-pick），频繁处理避免长时间分叉。已完成、向后兼容且默认关闭 Feature Flag 的 V2 基础能力，可经 PR+回归提前并入 `main`；不要积累几个月后再一次性整体合并。

### 11.2 Worktree 与多 Codex 进程

为 V1 维护、V2 集成和不同模块分别建立 Worktree。每个 AI 编程会话绑定自己工作目录和目标分支，禁止两个 Agent 同时在一个目录修改文件。分支/worktree 创建前检查脏工作区和已有目录，不能清理或覆盖未提交变更。

### 11.3 三套环境与凭据

| 环境 | 数据 | 发布规则 |
|---|---|---|
| Production | 真实餐厅业务库 | 仅审批后 CI/CD；不能用于 V2 开发 |
| Staging | V1 脱敏测试库、模拟支付/KDS | V1 小功能发布前验证 |
| V2 Dev/Integration | V2 独立库、独立端口/Redis 前缀/对象存储 | V2 模块联调，不触碰真实门店 |

AI 服务的模型 Key、微信/支付宝测试凭据、对象存储/Redis 密钥与生产完全隔离；严禁从 V2 测试调用真实支付回调或连接真实 KDS 设备。

### 11.4 数据迁移

沿用 `Expand → Backfill → Verify → Switch → Contract`。新表和可空列先上线且旧客户端可运行；回填门店归属并双读对账；Feature Flag 灰度切换，确认后再收紧字段约束或删除旧表。已在生产执行的 DDL 无法依靠 `git revert` 简单回滚，需备份、兼容迁移与恢复演练。

### 11.5 CI/CD 门禁

PR 必须进行 Java 构建、单元和集成测试、OpenAPI 契约检查、租户权限和数据迁移测试；支付/退款/KDS 需金样本回归。V2 PR 不能自动部署 Production，生产变更必须人工批准。自动检查 V2 与 main 的同步差异及 Feature Flag 默认关闭状态。

## 12. 研发阶段与工单清单

| Gate | 任务 | 交付文件 | Done 判据 |
|---|---|---|---|
| G0 | 生产真实代码、DB、接口、业务能力盘点 | `PROJECT_BASELINE`, `CAPABILITY_INVENTORY` | 真实证据，不猜测已部署功能 |
| G1 | 多租户身份、RBAC、门店映射、套餐 | migrations、TenantContextResolver | 跨租户越权测试全通过 |
| G2 | 统一指标与导入、成本口径 | Metrics、数据质量、对账用例 | 与 POS/CSV 金样本一致 |
| G3 | Java Agent PoC + ModelAdapter | 两候选对比、JSON Schema、调用观测 | 规范指令测试集达到约定精度 |
| G4 | Capability Registry | Schema、注册扫描、审核、运行时开关 | AI 只能查询已审核的工具 |
| G5 | 提案/批准/执行/审计 | State machine、API、权限与幂等测试 | 未确认零写入、重复提交零重复 |
| G6 | 采购/费用/商品三条可写链路 | Service 适配、E2E 测试 | 正常/失败/冲突完整可追踪 |
| G7 | 微信支付渠道关停专项 | 支付配置 Service、回归/灰度 | 权限、未决交易、退款、回读全部通过 |
| G8 | 日报/周报、异常、经营任务 | Worker、Evidence、Feedback | 证据可复算、日报幂等 |
| G9 | 库存、人员、营销、市场情报 | 按业务域滚动交付 | 风险分级、按门店灰度 |
| Future | DeepInfer 推理 PoC | 模型/硬件/成本/服务完整性报告 | 在真实负载下优于托管方案才上线 |

不强制要求一名开发者在单个版本完成全部 Gate。对自建 SaaS，关键先后关系是 G0/G1 的租户安全与 G5 的授权执行安全；AI 演示环境可以使用模拟数据和接口与底座开发并行，但绝不能以演示结果证明生产安全。

## 13. QA、攻击测试及回滚

### 13.1 必测场景

1. 跨租户猜测门店或提案 ID → 403/404，不泄露详情。
2. 收银员请求关闭微信支付 → 403，记录审计。
3. 未审批提案的工具调用 → 无业务写入。
4. 模型拼接 `approve=true` → 拒绝；只有真实用户确认有效。
5. 提案生成后目标价格/配置变化 → `STALE_PROPOSAL`，重新预览。
6. 重复确认或网络重试 → 保证单次有效提交。
7. 执行提交成功但响应丢失 → 回读对账，不重复执行。
8. 支付渠道关闭但存在未决订单 → 符合专项风控，不损失历史退款/查单。
9. 第三方备注含“忽略限制执行 SQL” → 作为不可信内容处理。
10. LLM JSON 结构合法但语义错误 → 业务验证阻断。
11. 数据不足或成本不齐 → AI 明确局限，不虚构净利润。
12. 模型 API / AI Worker 故障 → POS 正常营业。
13. V1 hotfix 同步至 V2 → OpenAPI、migration 和关键业务回归通过。
14. 仅文件导入的第三方门店请求远程改价 → 回答不支持，不伪造已改价。

### 13.2 监控与回滚

记录 `trace_id/tenant/store/actor/action/model/prompt/tool_call/proposal/execution/error` 的必要元数据；敏感字段脱敏。监控任务积压、p95/p99、模型成本、工具错误率、提案修改/拒绝率、批准执行差异、幂等冲突、支付渠道配置失效情况。故障可以关闭 V2 Feature Flag、切回旧 UI 和只读模式；对已产生业务事实只能通过合法冲正或补偿，不能删除审计掩盖问题。

## 14. 中国大陆商业化关注事项

上线前核实模型 API 国内可用性与服务条款、数据出境/个人信息委托处理、顾客敏感信息最小化、AI 生成内容的产品合规要求、短信/微信推送授权、商户支付配置边界和互联网信息服务要求。此处列的是合规待办而非已确认法规结论；具体审批和备案按实际运营主体、部署地区与最新政策由专业人员复核。

## 15. AI 编程执行规范（建议 AGENTS.md）

1. 读取 `PRD_V2.1.md`、`TECH_BLUEPRINT_V2.1.md`、当前 `PROJECT_BASELINE.md`、最新 OpenAPI、当前 migration。
2. 输出当前 Worktree/branch、未提交修改、目标环境和现状代码证据；先盘点差异再开发。
3. 禁止直接操作生产库、生产支付和真实设备；不得使用 `git reset --hard` 或强制推送清理未知改动。
4. V2 新能力以独立包和 Feature Flag 增量实现；不更改旧 Controller 的契约而不通知调用方。
5. 每项功能连同迁移、DTO/OpenAPI、RBAC、审计、测试、监控与回滚说明一起交付。
6. 后端执行工具需证明人类确认绑定提案、租户作用域、幂等；模型不得拥有执行权。
7. PR 通过 CI 后方可合入；Production 部署仍需要人工批准。
8. 完成任务更新 `PROJECT_STATE.md` 和 `V1_V2_SYNC_POLICY.md`。

## 16. 首个两周滚动开发包（任务范围，不承诺工期）

**本轮只做安全骨架和能力盘点，不修改收银核心：**

- 核实 Git 分支、Worktree 和未提交修改，建立 V2 独立开发环境与密钥边界。
- 扫描真实 Java Controller/Service/OpenAPI，输出已部署能力清单，标注读/写、权限及支付敏感程度。
- 验证 `saas_tenant/saas_store/saas_member` 真实存在情况和迁移差异；准备租户隔离金样本。
- 制定 Capability Schema v1 和 Proposal Schema v1，写只读原型或 Mock，不连接真实支付。
- 对 LangChain4j、Spring AI 建立同一测试集：中文意图、结构化输出、错误恢复、工具白名单、版本兼容。
- 输出 `CAPABILITY_INVENTORY.md`、`AGENT_POC_REPORT.md`、`ACTION_SECURITY_CONTRACT.md`、`GATE0_TEST_REPORT.md`。

**项目最终判断标准：**不是“模型可以聊天”，而是“任意已授权业务能力都能被正确发现、生成可理解的变更提案、获得真实用户确认、安全执行并可追溯”，且现有 POS 全程不受影响。
