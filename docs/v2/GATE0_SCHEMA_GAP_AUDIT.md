# Gate 0 — 数据库 Schema 与迁移缺口审计 (`GATE0_SCHEMA_GAP_AUDIT`)

> 工作区：`pos-v2-capability` (`v2/feature/capability-registry`)  
> 初始审计基线：对齐 `dev` (`81e00ff3`) + `v2/integration` (`fad57091`)
> 2026-11-24 基线同步说明：`v2/integration@9443e908` 已完整合入 `v1/stable@6bd89105` 并消除全部 15 个历史重号迁移（共 119 份无重号迁移脚本，详见 `docs/development/v21/GATE0_TEST_REPORT.md` 与 `docs/development/V1_V2_SYNC_POLICY.md`）；下文第 3 节生产库只读盘点仍作为生产 DDL 前置门禁保留。
> 审计依据：仓库内 `server/src/main/resources/db/migration/V001..V075` 与 `docs/db_diancan.sql`

---

## 1. 消歧：原技术方案 §1.1“快照缺失表”核查结果

原《技术落地执行方案 v1.0》基于较早的 `db_diancan.sql` 快照，曾标注未见 `t_access_policy`、`t_payment_ledger`、`t_daily_close_snapshot`、`t_kds_shop_authority`。经核查仓库 Flyway 迁移脚本，**上述表均已存在于正式迁移序列中**，V2 禁止重复建表：

| 表名 | 已存在的 Flyway 迁移 | 说明 |
|---|---|---|
| `t_kds_shop_authority` | `V008__kds_cloud_authority.sql`、`V010__kds_cloud_authority_fail_closed.sql` | Cloud-first KDS 权威模式表 |
| `t_payment_ledger` | `V014__payment_ledger.sql`、`V018__backfill_and_cutover.sql`、`V062__payment_ledger_merchant_key.sql` | 支付不可变台账（含 `merchant_key`） |
| `t_daily_close_snapshot` | `V016__daily_close_snapshot_and_precheck.sql`、`V019`、`V021`、`V028`、`V065` | 日结不可变快照与幂等键 |
| `t_access_policy` | `V020__pos_access_control_v2.sql` | POS 访问控制 v2 策略表 |

---

## 2. 多租户隔离高风险表盘点（对照方案 §4.3）

| 现存表 | 现状与风险 | V2 治理策略 |
|---|---|---|
| `t_shop` | 仅单店主键 `id` 与区域 `region_id`，无 `tenant_id` 与 IANA 时区列 | 新增 `saas_tenant`、`saas_store`（`legacy_shop_id UNIQUE`），服务端统一经 `saas_store` 映射 `t_shop.id` |
| `t_admin` / `t_admin_shop` | `AccessService.listEmployees` / `AdminController.listAdministrators` 全库扫描；无 `tenant_id` | 通过 `saas_member` 桥接 `legacy_admin_id`，`saas_member_store` 约束同租户门店范围 |
| `t_order` / `t_payment` / `t_table` | `shop_id` 历史可空；`t_order.merchantId` 为支付渠道语义，默认 `"1"` | 严禁以 `t_order.merchantId` 作为 SaaS `tenant_id`；历史 `shop_id IS NULL` 记录进入人工核查隔离队列，不自动归属 |
| `t_category` / `t_dish` | 全局字典主数据（`AdminCategoryController.listAll` 注释明确为全局类目） | 阶段 A 保持老租户兼容；开放新 POS 租户前须完成按 `tenant_id` 隔离或租户级副本复制 |
| `t_user` | 会员身份、余额、积分按全局维度存储 | 开放多租户 C 端/会员前须补充 `(tenant_id, store_id)` 会员账户映射与资金核对 |

---

## 3. 上线前仍需补齐的真实环境证据（不阻断 V2 骨架开发，阻断生产 DDL）

1. 生产库实际 `SHOW CREATE TABLE` 与 `flyway_schema_history` 记录（确认无手工热修与仓库不一致）。
2. 生产库只读审计 SQL 执行结果：`t_order` / `t_payment` / `t_table` 中 `shop_id IS NULL` 数量、`order_no` 跨店重复情况。
3. 平台 SaaS 订阅收款商户号与回调域名配置（与餐厅经营商户号 `t_payment_merchant_config` 彻底隔离）。
