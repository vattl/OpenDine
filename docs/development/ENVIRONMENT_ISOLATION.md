# Environment Isolation

| 环境 | 端口 | 数据库 | Redis | 支付/KDS | 文件目录 |
|---|---:|---|---|---|---|
| Production | 8080（以批准部署为准） | 生产实例 | 生产实例 | 真实凭据，仅部署系统 | 生产目录 |
| V1 Staging | 28080 | `db_diancan_staging` 独立实例/库 | `v1:staging:` 前缀或独立实例 | 沙箱/stub | `.local/staging` 或独立 Bucket |
| V2 Development | 28081 | `db_diancan_v2_dev` 独立实例/库 | `v2:dev:` 前缀或独立实例 | stub/沙箱；禁止生产地址 | `.local/v2` 或独立 Bucket |

模板见 `.dev-environments/v2.env.example`。所有密钥为占位符，禁止提交真实值。V2 migration 只能对 V2 数据库执行。

## Feature Flags（默认关闭）

`ai.enabled=false`、`ai.capability_registry.enabled=false`、`ai.action_planner.enabled=false`、`ai.action_executor.enabled=false`、`ai.write_actions.enabled=false`、`ai.insight.enabled=false`、`saas.multi_tenant.enabled=false`。

这些配置只是基础开关，不能替代 RBAC、授权、审计和按门店灰度能力。
