# V2 SaaS 数据迁移与接口切换

V1 SaaS 客户端使用 `/admin/me/saas` 和 V096–V102。V2 客户端继续使用 /api/saas/v1。以下说明用于两套接口之间显式迁移数据。旧 V2 的 V076–V087 迁移编号已与 dev 的日结、退款、身份和优惠券迁移交叉。两条分支也复用了 `saas_tenant`、`saas_member`、`saas_store` 和 `saas_billing_order` 表名，但主键、关联和权限模型不同。旧 V076 的 `DEFAULT_SELF` 根据既有 POS 数据构造租户归属。迁移应先在目标验证每个实际租户、门店和所有者，由目标服务建立归属、邀请成员以及授予门店权限。现有 SQL 迁移历史保留原值。

## 可移植的已结订单

`deploy/mysql_recovery.py prepare-v2-saas-import` 在离线环境准备现行 CSV。每次指定一组旧租户、门店、来源和一个已核对的目标租户、门店。仅在该来源代表目标期间完整订单范围时使用。取经授权的导出副本，逐笔核对以下文件。

| 输入 | 固定表头 | 真实性要求 |
|---|---|---|
| 订单事实 | `tenant_id,saas_store_id,source_id,source_record_id,external_order_no,business_date,order_status,gross_amount_fen,discount_amount_fen,net_amount_fen,refund_amount_fen` | 取同一来源仍有效的最终结单事实。已撤销批次、取消单、待结单、零实收及无法复核记录需另行核对。 |
| 结单凭据 | `tenant_id,saas_store_id,source_id,source_record_id,completed_at,currency,paid_fen,refunded_fen` | 从已核对的交易、结单及退款记录提取，键与事实一对一。币种为 `CNY`，时间须带 UTC 偏移，金额须为整数分。旧事实表的 `ordered_at` 仅记录下单时间。 |
| 封账覆盖 | `tenant_id,saas_store_id,source_id,business_date,close_status,order_count` | 从原来源的封账记录提取完整销售笔数。请求区间每个营业日恰好一行，状态为 `CLOSED`，确已封账且没有销售的日期填 `0`。 |

使用 Python 3.11 或更新版本和可用的 IANA 时区数据。命令需要绝对本地文件路径。以下示例为 Windows PowerShell，省略 `--output` 即可先核验文件和摘要。

```powershell
python -B deploy/mysql_recovery.py prepare-v2-saas-import `
  --facts 'C:/migration/v2-facts.csv' --evidence 'C:/migration/settled-evidence.csv' `
  --coverage 'C:/migration/closed-days.csv' `
  --source-tenant 12 --source-store 34 --source-id 56 `
  --target-tenant 120 --target-store 340 --timezone Asia/Shanghai --close 06:00:00 `
  --from 2026-10-01 --through 2026-10-31 --output 'C:/migration/order-import.csv'
```

先获取目标门店的实际时区和营业日截止时间。转换核对原营业日与目标营业日一致，并要求已收金额精确等于原应收减优惠，再单列退款。逐日核对封账笔数和实际导出笔数，缺日、重开或笔数不符时拒绝生成。成本未知时保留空值。CSV 按外部订单号排序，完整校验通过后才创建文件。转换保留外部订单号，让现行服务可识别同一订单。命令回执包括输入和输出摘要、导入路径及日期范围，表示文件已准备或试运行通过。

在当前后台的目标门店上传该 CSV，或由具备 `IMPORT` 权限的会话向回执中的 `/analytics/imports` 路径提交 `text/csv`，并携带 `from` 和 `through`。服务复查门店和订阅授权、封账时间、日期覆盖、重复订单和导入额度。同一文件、同一门店、同一覆盖期间重放返回原回执。已覆盖的日期冲突须核对，保留原有批次。每次最多 90 个营业日、5000 条记录、输出 1 MiB。重叠来源或同一营业日超过 5000 条的数据需要另行制定完整转换方案。旧内部 POS 事实优先使用现有经核验的 POS 绑定和封账导入，避免与 CSV 重复统计。

## 接口切换表

下表中 `<store>` 表示 `/admin/me/saas/tenants/{tenantId}/stores/{storeId}`。启动时应从当前会话取得目标 ID，旧编号仅用于离线来源对照。

| 旧 V2 接口或行为 | 现行接收方式 | 切换时验证 |
|---|---|---|
| `GET /api/saas/v1/me/stores`、`/me/context`、`POST /tenants/init`、`POST /stores` | `GET /admin/me/saas/tenants`、`GET /admin/me/saas/stores`、`POST /admin/me/saas/tenants` | 刷新当前会话可见范围并逐项核对目标门店。现行开通使用幂等键创建租户和首店，旧追加门店操作需要单独安排。 |
| `GET /api/saas/v1/plans`、`GET /entitlements`、`POST /entitlements/check` | `GET /admin/me/saas/billing/plans`、`GET /admin/me/saas/billing/entitlement` | 读取目标报价版本及门店有效权益。旧套餐、周期和配额需单独复核。 |
| `/api/saas/v1/billing/orders`、订单详情及取消 | `GET/POST /admin/me/saas/billing/orders`、`POST /orders/reconcile`、`POST /orders/cancel`，后两项使用相同账务前缀 | 目标创建须有报价版本和幂等键。旧订单历史保留来源，金额、商户、账单和退款事实需凭提供方证据核对。 |
| `POST /api/saas/v1/billing/callback/{channel}` | `POST /saas/billing/wechat/notify` | 现行回调采用专用配置和验签。旧支付回调、签名、权益及退款不能按路径转发或从导出值推定。 |
| `POST /api/saas/v1/imports/csv` | `POST <store>/analytics/imports`，Excel 使用 `POST <store>/analytics/imports/excel` | 改为固定五列原始文件和显式营业日期。现有转换器只接收凭据齐全的 V2 CSV 事实。 |
| 旧 `/imports/batches`、批次详情、回滚和健康查询 | 现行导入回执与 `GET <store>/analytics/metrics`，历史批次保留旧系统 | 现行覆盖和来源记录具有不同语义。旧批次号和回滚操作须单独核对。 |
| `POST /api/saas/v1/analytics/sync-pos` | `GET/PUT/DELETE <store>/analytics/pos-binding`、`POST <store>/analytics/imports/pos` | 验证原 POS 门店权限、明确绑定，使用已封账历史及截止水位。 |
| `GET /api/saas/v1/analytics/trends`、`GET /dashboard/business-day` | `GET <store>/analytics/metrics` 查有凭据的分析数据 | 目标按覆盖完整度返回可用或未知状态。原运营看板的未结实时量与趋势字段需独立对接。 |
| `POST /api/saas/v1/advisor/diagnose`、旧报告列表和反馈 | `POST <store>/analytics/diagnoses`、`GET <store>/analytics/diagnoses/{reportId}` | 使用当前报告 ID 和模型配额。旧报告列表、反馈和历史快照需独立保留或对接。 |
| 旧 AI 日报周报任务和 `/api/saas/v1/notices` | `GET/PUT <store>/scheduled-reports/settings`、`GET <store>/scheduled-reports`、`GET <store>/scheduled-reports/{reportId}` | 由目标所有者显式启用计划并核对下一次运行。旧通知及已读回执与目标报告列表分别管理。 |

字段和错误状态见 [API 说明](../../server/docs/API.md) 及 [OpenAPI](../../server/docs/openapi.yaml)。

## 旧订阅权益与门店授权凭据

`deploy/mysql_recovery.py review-v2-saas-provenance` 对照一笔旧订阅或一项既有门店浏览授权。每次使用一个旧环境的单店范围、一个现行环境的单店范围和一个 UTC 快照时点。命令仅读取本地证据并输出 JSON 回执，现行账单和门店权限继续由服务端判定。

| 对照项 | 旧 V2 `c6785086` | 现行 dev |
|---|---|---|
| 付费订阅 | V078 的订阅行属于租户，V079 的门店计费行记录当前订阅指针。账单和流水分别保存应付和实付，支付流水缺少商户号和应用号列。V081 到期事件和消息用于生命周期追踪。 | V098 以已核验的微信商户、应用、商户订单号和交易号确定门店权益。旧服务生成 `SB` 订单号，现行服务查询并核验 `AS` 订单号。旧交易继续保留原始归属。 |
| 门店授权 | V076 的 `saas_member_store` 记录显式授权。初始化用 `DEFAULT_SELF` 桥接旧 POS 账号，部分账号从旧平台角色派生为 `OWNER`。 | V096 使用 `saas_member` 和 `saas_store_grant`。V097 生命周期状态和 V102 角色配置约束授权。浏览还须满足目标租户、门店、成员、账号和授权的有效状态。 |

### 准备副本

由各数据责任人先核验源数据和出具方，再用一致的受控脱敏标识准备副本。旧付款及退款事实须由负责旧商户的人员从已验签通知、权威交易查询或经认证的支付对账记录取得。门店归属和账号绑定须经独立核验。目标租户所有者须批准对应账号、角色、门店及动作。原始凭据及哈希保存在受控档案，由归档责任人核对跨批次的订单、门店和账号映射冲突。

每个文件包含一个 UTF-8 JSON 对象，最多 64 KiB，并包含全部列出的字段。通用字段为 `kind`、`as_of_ms` 和 `scope`。所有文件使用同一 `as_of_ms`。时间为 UTC Epoch 毫秒整数，金额为人民币分整数，布尔值使用 JSON 布尔值。`scope` 和 `legacy_scope` 均含 `realm`、`tenant`、`store`，使用经核对且可区分环境的脱敏标识。其余字符串为 1–128 位 ASCII 标识或固定状态。

| 文件 | `subscription` 类型及附加字段 |
|---|---|
| `legacy.json` | `v2-payment`，旧范围。`tenant_status store_status scope_kind order_ref channel order_status payment_status transaction_ref order_fen paid_fen received_ms subscription_ref active_subscription_ref subscription_status plan_version billing_cycle start_ms end_ms`。来自 V076、V078、V079 的旧账单、成功支付流水、订阅套餐版本及门店计费指针。`scope_kind` 为 `STORE`，`received_ms` 为旧服务记录支付成功的时间。 |
| `independent.json` | `provider-statement`，旧范围。`channel merchant_ref app_ref merchant_order_ref transaction_ref trade_state currency paid_fen settled_ms refund_state refunded_fen`。来自已核验的微信订单、渠道结算及退款记录（所需退款状态为 `CLEAR`、零分）。 |
| `mapping.json` | `finance-scope-map`，目标范围。`legacy_scope legacy_order_ref legacy_plan_version legacy_billing_cycle current_plan_revision merchant_ref app_ref account_binding_ref legacy_subscription_ref activation_ref`。由账务和归属责任人批准商户/应用、门店及计划版本对应。`account_binding_ref` 引用旧商户配置档案，`activation_ref` 引用能证实旧账单触发该订阅的流水或审计记录。旧计费指针之外仍需这项归因证据。 |
| `current.json` | `current-billing-scope`，目标范围。`tenant_status store_status plan_status plan_revision billing_state`。来自现行 V096、V098 完整范围。方案为 `PUBLISHED`。确认门店无待支付、待关单、在途退款、当前或未来有效付费周期时使用 `NO_OPEN_BILLING`。其他及未知状态进入个案核对。 |

单笔月付或年付仅可覆盖旧服务已归因的 30 或 365 天有效窗口。叠加续期、宽限、退款、人工入账及租户级计费需要单独对账。即使来源匹配，历史范围、额度、使用量、剩余期间及退款和续订条款仍须依据各自版本与交易核对。

| 文件 | `store-grant` 类型及附加字段 |
|---|---|
| `legacy.json` | `v2-store-grant`，旧范围。`tenant_code tenant_status store_status member_ref admin_ref principal_type account_status member_status role explicit_store_grant`。来自旧租户、管理员身份、成员行和该店显式授权。 |
| `independent.json` | `owner-approval`，目标范围。`legacy_scope owner_ref current_admin_ref legacy_admin_ref source_member_ref binding_ref approval_ref role permission decision approved_ms revoked_ms`。来自所有者可追踪的授权记录，须已批准且在快照时生效。具备未撤销证明时 `revoked_ms` 填 `null`。`permission` 为 `VIEW`。 |
| `mapping.json` | `identity-scope-map`，目标范围。`legacy_scope legacy_tenant_code legacy_admin_ref source_member_ref current_admin_ref binding_ref`。来自独立的账号及门店绑定材料。旧 `DEFAULT_SELF` 来源仍需这项材料及实际所有者授权。 |
| `current.json` | `current-store-grant`，目标范围。`tenant_status store_status admin_ref account_status member_status owner_ref owner_active role custom_role explicit_store_grant`。从现行租户、门店、管理员、成员和授权记录核对被授权人及同租户所有者的有效状态。 |

命令覆盖旧 `ADMIN` 主体的 `STAFF`、`MANAGER` 或 `ANALYST` 显式门店授权与既有目标 `MEMBER` 或 `CASHIER` 浏览授权的一致性。所有者、管理、分析、成本、导入、自定义角色和已撤销记录按现行规则单独处理。

### 运行与凭据状态

把四份证据与 `manifest.json` 存在同一独立目录。清单包含 `format`（`opendine.saas-provenance/v1`）、`kind`（`subscription` 或 `store-grant`）、`as_of_ms` 和 `sha256`。最后一个对象的 `legacy`、`independent`、`mapping`、`current` 分别存放文件原始字节的小写 SHA-256。通过可信独立渠道获取责任人确认的清单 SHA-256。命令核对字节、范围及已出具事实。提供方验签和所有者身份核验应在导出前完成。

```powershell
python -B deploy/mysql_recovery.py review-v2-saas-provenance `
  --manifest 'C:/migration/provenance/manifest.json' `
  --manifest-sha256 '<经独立渠道核验的清单 SHA-256>'
```

`MATCHED` 表示脱敏副本在给定时点符合该项对照，回执中 `authority` 为 `NONE`。订阅回执表示旧支付和目标归属范围匹配，现行权益仍按 V098 核验。`BLOCKED` 附原因码并以状态码 1 结束。回执仅包含校验信息，原始凭据保留在受控档案。

当前隔离验证使用合成数据。真实对账仍缺旧账单、支付及订阅激活导出，旧商户/应用绑定与微信交易退款事实，跨环境租户和门店对应、旧/新账号绑定与未撤销的所有者授权，以及现行计费、角色和授权快照。
