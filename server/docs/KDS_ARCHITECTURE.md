# KDS 云端权威与显式边缘容灾服务端边界

> 架构版本：KDS-CA-2.0（兼容 KDS-CA-1.3）；状态：ACTIVE。跨三端基础设计见 `admin_panel_flutter/docs/KDS_CLOUD_AUTHORITY_PROXY_ARCHITECTURE.md`。

## 正常模式（Cloud-Authority）

- 云端是设备身份、Token、权限、订单/KDS 状态、命令终态、revision 和事件序列的唯一权威。
- KDS 正常优先直连云端（Cloud-first）；当 KDS 无外网而收银端有外网时，收银端作为局域网透明 HTTPS/WSS 代理转发全部 KDS V2 接口至云端。
- KDS 经 LAN 代理或直连云端必须使用同一云端 Token、V2 路径、正式业务 ID、`command_id`、revision 和 WS 信封。
- HTTP 接口仅接受请求头 `X-Kds-Device-Token`，URL query token 强制退役拒绝（HTTP 401）。
- 所有正式写操作最终进入 `/kds/v2/commands` 的同一事务边界；`/ws/kds/v2` 只发布已提交的云端事件。

## 云端故障显式边缘容灾模式（Degraded Edge-Failover，KDS-CA-2.0）

- **触发条件**：仅当云端不可达（网络中断/5xx/超时）时允许进入显式容灾态；严禁伪造云端 `event_seq` 或冒充云端正式提交成功。
- **收银端离线建单与局域网广播**：
  - 收银端本地 SQLite 生成全局唯一 `client_order_uuid` 与 `client_line_uuid`（临时负数本地 ID），标记 `degraded_mode: true`、`event_seq: 0`，写入本地待同步队列，并通过局域网代理（`17026`）以显式容灾形态推送给局域网 KDS（同时叠加至容灾态 `/kds/v2/bootstrap`）。
- **KDS 端容灾展示与离线划菜**：
  - KDS 识别 `degraded_mode: true` 卡片并展示「离线容灾单」标识；后厨划菜时携带 `(command_id, client_line_uuid, type, quantity)` 持久化写入本地 Outbox 并做乐观展示。
- **云端恢复严格顺序对齐**：
  1. 收银端调用 `POST /cashier/offline/sync-orders` 按 `(shop_id, client_order_uuid)` 幂等补录正式云端订单并落库 `t_offline_order_sync_map` / `t_offline_line_sync_map`，返回 `client_line_uuid -> (cloud_order_id, cloud_detail_id)` 映射表。
  2. KDS 端调用 `POST /kds/v2/commands/replay-offline` 按 `client_line_uuid` 由云端权威映射回正式 `cloud_detail_id` 并以原 `command_id` 幂等重放离线划菜（若收银尚未补录完毕返回 `PENDING_ORDER_SYNC`，由 KDS 保留在 Outbox 自动重试）。
  3. 全部对齐后触发全量 `/kds/v2/bootstrap`，三端收归云端唯一权威视图。

## 契约与迁移真源

- 字段级契约：`docs/openapi.yaml`
- 人类可读摘要：`docs/API.md`
- 云端权威基础迁移：`src/main/resources/db/migration/V008__kds_cloud_authority.sql`
- 离线容灾映射迁移：`src/main/resources/db/migration/V225__offline_order_sync_mapping.sql`
