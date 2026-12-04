# 商户能力盘点与本地就绪条件

盘点对象为 `v2/integration@417923ce0c4f8bcfcfc6c830f7dd15cd5dc4d4e4` 的 Java、SQL 和 OpenAPI。下表路径相对 `server/src/main/java/com/lanf`。生产运行版本、真实生产 Schema、商户订阅与数据、模型密钥及第三方接口授权均未核验。

| 业务范围 | 源码和边界 | 本次处理 |
| --- | --- | --- |
| 租户、门店、成员 | `saas/tenant/service/TenantContextResolver.java:48` 以已认证管理员查活跃会员、租户与门店；`saas/tenant/controller/SaasTenantController.java:60` 有门店上下文接口 | 新入口要求显式门店，向同一解析器取授权身份；查询结果只含本门店字段 |
| RBAC 与套餐 | `interceptor/SysInterceptor.java:275` 查 HTTP 权限；`saas/entitlement/service/EntitlementService.java:115` 查询套餐权益；迁移 V078 定义 `ai.chat.use` | 再查真实管理员业务权限、OWNER/MANAGER 身份、当前门店权益及逐能力开关；高风险渠道仅 OWNER |
| CSV、经营数据 | `saas/ingestion/controller/SaasImportController.java:39` 导入；同文件 105 行为回滚；`saas/metric/service/SaasMetricService.java:120` 查询指标；`saas/advisor/service/SaasAiAdvisorService.java:35` 生成诊断 | 已有 Controller/Service 可核查；原接口和经营报告由各自模块管理，不从 OpenAPI 自动生成工具 |
| 采购、商品 | `inventory/service/InventoryService.java:444` 存在按 legacy shop 建采购单的服务；`mapper/DishShopMapper.java:11` 是门店商品映射 | 采购与调价候选同时要求门店 POS 映射、动作执行器 bean、业务权限与单店开关 |
| 费用、库存、人员、营销 | DRAFT 描述与实际执行器分开，费用、人员有专属权限；所有写候选须有后端流程 | 整合验收以各域测试为准。未装配 bean、未发布或未按店灰度均不能进入目录 |
| 收银渠道与支付 | `payment/admin/PaymentChannelOpsService.java:108` 的旧未决交易计数异常返回零；`payment/service/PaymentCapabilityService.java:395` 有能力设置入口 | 渠道专项候选仅支持 CASHIER / WECHAT / false。健康检查和专用 bean 就绪才可被发现。审批、退款与资金执行不在模型工具表中 |
| 原顾客 AI | `ai/service/impl/AiLlmBridgeServiceImpl.java:57` 与 88 行为点餐会话接口 | 商户侧通过独立适配器、门店绑定和专用服务密钥访问预登记提供商；未复用顾客对话或支付凭据 |

## 目录上线控制

1. 构建内的 `saas-v21-capabilities/*.json` 声明能力参数、版本、风险、权限、权益、角色、前置条件和服务端路由键。允许的 action ID 在 `CapabilitySpec` 显式列出。运行时返回独立的 JSON 副本并去除内部字段。
2. V201 仅写入 DRAFT 版本和 HTTP 权限映射。以版本号和 SHA-256 绑定代码策略与参数；发布时由授权运营人员记录 reviewed_by、reviewed_at 和发布状态。改变 schema、政策或执行语义需新增版本，再次审核。ENABLED 之外的 DRAFT / REVIEWED / DEPRECATED / DISABLED 都不进入目录。
3. 试点门店须具有匹配 tenant_id、store_id、action_id、version_no 的启用行，并有最近 24 小时内的成功健康记录。数据库记录从未向商户 HTTP 或模型开放管理权限。健康探测由环境运营侧提供，如停止回报会自动退出目录。
4. 目录开关 `opendine.v21.registry.enabled`、写门禁 `opendine.v21.operations.enabled` 与模型开关 `opendine.v21.model.enabled` 默认 false。模型只接受启用且逐店登记的 DEEPSEEK，目标主机和模型代码固定；凭据来自服务端 `opendine.v21.model.deepseek-token`。上线前需由商户授权及运营核准数据处理范围。现有 V1 服务没有依赖此适配器。
5. 模型故障或回复无效时返回 UNAVAILABLE，不转写、不退回执行、也不向调用者展示供应商原文。观察日志只记 trace、租户/门店、耗时、返回状态和用量；上游未返回 token 数按 -1 保留未知。人民币成本、商户试点准确率与在线延迟待实际账单和授权测试核对。
6. 凡声明 POS_MAPPED_STORE 的能力，包括采购、门店调价、收银微信、库存调整与营销草稿，均同时核验 SaaS 门店授权和该管理员在 IAdminShopAccessService 中的现有 POS 门店授权。域服务在执行前再次核验。撤销 POS 授权后，这些能力立即退出目录和发给模型的候选集；无可用候选时不会发起模型请求。
7. V211 保存短期规划上下文，绑定 tenant/store/member/admin 与独立会话 ID。原话、模型原文、自由文本备注、provider 密钥与审批凭据不会写入该表。每轮先检查私密输入，再从当前授权清单重验上一轮的结构化参数。网络调用在数据库事务外运行，租约令并发消息互斥。
