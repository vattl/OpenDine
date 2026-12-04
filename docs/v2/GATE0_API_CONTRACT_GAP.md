# Gate 0 — API 契约与接口隔离盘点 (`GATE0_API_CONTRACT_GAP`)

> 工作区：`pos-v2-capability` (`v2/feature/capability-registry`)  
> 审计依据：`server/docs/openapi.yaml`、`server/src/main/java/com/lanf/controller/`、`SysInterceptor.java`

---

## 1. V1 接口现状与 SaaS 接入边界

1. **鉴权与门店上下文**：
   - `SysInterceptor` 已对 `/admin/**` 与 `/cashier/**` 校验 JWT 与 `t_api_permission`，并对非豁免路径强制解析 `X-Shop-Id` / `X-Shop-Code`（错误码 `4001` 缺失、`4003` 越权）。
   - `ADMIN_SHOP_CONTEXT_EXEMPT_PREFIXES` 豁免列表包含 `/admin/me/`、`/admin/shop/list`、`/admin/shop/init`、`/admin/access/`、`/admin/rbac/` 等。
   - **缺口**：`super_admin` 拥有 `AdminDataScope.HQ` 全局越权豁免，若用于多租户 SaaS 平台，必须区分“平台超级运维”与“单租户老板（Tenant Owner）”，且所有业务查询均须经 `TenantContextResolver` 限制在当前 `tenant_id` 作用域内。
2. **新增 `/onboarding/**`（V075 已合入）**：
   - `GET /onboarding/status`、`POST /onboarding/register`、`POST /admin/shop/init` 已打通单品牌首次使用注册与建店。
   - V2 阶段需在此基础上提供 `SaaS` 语义端点（`/api/saas/v1/**`），支持显式创建 `saas_tenant`、`saas_store`（含 `POS` 与 `IMPORT_ONLY` 模式）及 `saas_member`，不破坏已有 `/onboarding/**` 与 `/admin/shop/**` 兼容契约。

---

## 2. V2 首期增量 REST API 契约规划（T1-01 / T1-02）

| 路径 | 方法 | 鉴权与隔离要求 | 用途 |
|---|---|---|---|
| `/api/saas/v1/me/stores` | `GET` | 已登录管理员；服务端解析 `saas_member` → `saas_tenant` → `saas_store` | 返回当前成员所属租户及可访问门店列表（含 `saasStoreId`、`legacyShopId`、`sourceMode`、`timezone`） |
| `/api/saas/v1/stores` | `POST` | 已登录管理员 + `shop:manage`（或租户 OWNER）；禁止客户端伪造 `tenant_id` | 在当前租户下新建 `saas_store`（支持 `IMPORT_ONLY` 纯导入店与 `POS` 店自动关联 `t_shop`） |
| `/api/saas/v1/me/context` | `GET` | 已登录管理员；可选传 `X-Saas-Store-Id` 或 `X-Shop-Id` | 校验并返回服务端解析后的 `TenantContext`（用于跨租户隔离验证与前端上下文初始化） |

---

## 3. 兼容与开关策略

- 新增功能开关：`opendine.v2.saas.tenant-isolation.enabled`（默认 `false`）。
- 开关为 `false` 时：现有 V1 `/admin/**`、`/cashier/**`、`/kds/v2/**` 行为 100% 保持不变；`/api/saas/v1/**` 接口本身始终强制执行 `TenantContextResolver` 租户隔离校验。
- 开关为 `true` 时：`SysInterceptor` 对携带门店上下文的请求同步叠加 `TenantContextResolver` 归属校验，阻断跨租户 `X-Shop-Id` 探测。
