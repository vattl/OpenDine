# OpenDine System Architecture — 多端合一系统架构

Last Updated: 2026-11-01
Status: CURRENT

---

# 1. 架构总览 (Architecture Summary)

OpenDine 采用**多端合一（Monorepo）**工程架构，融合了：
1. **云端业务中台 (`server/`)**：Spring Boot 单体微服务，作为全系统交易、订单、库存、报表与配置的单一真实数据源（Single Source of Truth）。
2. **顾客端小程序 (`miniprogram/`)**：微信点餐小程序（Uni-App / Vue），提供堂食扫码加菜、外卖配送与自提、会员与微信支付闭环。
3. **收银端终端 (`pos_app/`)**：Flutter 3.x 跨端桌面应用（Windows / Android 一体机），支持聚合收银、日结交班及局域网断网容灾。
4. **管理端控制台 (`admin_panel/`)**：Flutter 3.x Web & 桌面后台，提供连锁门店多级配置、财务对账、报表导出与员工权限管控。
5. **后厨 KDS 出餐大屏 (`kds_app/`)**：Flutter 3.x 工业级触控大屏应用，通过 WebSocket 毫秒级流转出品，支持双模容灾。
6. **前端共享基础库 (`packages/shop_core/`)**：跨 Flutter 各端共享的核心数据模型、业务契约与网络客户端。

---

# 2. 系统拓扑与多端边界 (System Boundaries & Topology)

```text
                      ┌──────────────────────────────┐
                      │    顾客微信点餐小程序          │
                      │       (miniprogram)          │
                      └──────────────┬───────────────┘
                                     │ HTTPS
                                     ▼
┌────────────────────────┐      ┌──────────────────────────────┐      ┌────────────────────────┐
│     收银前台 POS       │─────▶│   OpenDine 云端业务中台       │◀─────│    后厨 KDS 大屏       │
│       (pos_app)        │◀─────│         (server)             │─────▶│       (kds_app)        │
└───────────┬────────────┘      │   Spring Boot / MySQL / Redis│      └───────────┬────────────┘
            │                   └──────────────▲───────────────┘                  │
            │                                  │ HTTPS                            │
            │                   ┌──────────────┴───────────────┐                  │
            │                   │     连锁运营管理后台          │                  │
            │                   │      (admin_panel)           │                  │
            │                   └──────────────────────────────┘                  │
            │                                                                     │
            └──────────── 局域网直连与容灾降级 (LAN Direct Failover) ──────────────┘
```

---

# 3. 各子工程目录规范

| 子工程目录 | 业务定位 | 技术栈 | 运行形态 |
| :--- | :--- | :--- | :--- |
| **`server/`** | 云端业务中台与调度中枢 | Java 8 / Spring Boot 2.3.2 / MySQL 8 / Redis | 可执行 JAR / Docker 容器 |
| **`miniprogram/`** | 顾客点餐与会员中心 | Uni-App / Vue 2.x / 微信小程序 | 微信客户端 Webview |
| **`pos_app/`** | 门店前台收银与开台对账 | Flutter 3.x / Dart | Windows 桌面 / Android 平板 |
| **`admin_panel/`** | 总部与店长连锁运营后台 | Flutter 3.x / Dart | Web 浏览器 / Windows / macOS |
| **`kds_app/`** | 厨房制作与出品流批协同大屏 | Flutter 3.x / Dart | Android 触控大屏 / 平板 |
| **`packages/shop_core/`** | 共享领域模型与通信底座 | Pure Dart / Flutter | 本地依赖 Package |
| **`deploy/`** | 运维部署脚本与配置模板 | Docker-Compose / Nginx 反向代理 | 服务器宿主环境 |
| **`docs/`** | 架构设计、接口契约与规范资产 | Markdown / OpenAPI 3.0 YAML | 仓库知识资产 |

---

# 4. 关键架构原则与业务约束

1. **云端业务权威 (Cloud-First Authority)**：
   - 订单状态变更、金额计算、优惠券抵扣、退款审批必须由云端服务端裁定。
   - 客户端（小程序、POS、Admin）不得向服务端上送最终不可信应付金额，所有金额均以服务端基于分（fen）的计算逻辑为准。
2. **KDS 权威状态与局域网容灾**：
   - 正常通信下，所有 KDS 状态机流转在云端持久化并经 WebSocket 下发广播。
   - 当外网断开时，POS 与 KDS 大屏自动切换至局域网广播模式，确保高峰期出餐不丢单，待网络恢复后自动双向对齐。
3. **微信支付与资金安全**：
   - 商户私钥（PEM）仅存放在服务端安全密钥目录中，绝不下发至客户端。
   - 所有微信支付结果必须通过微信异步签名验签回调或主动调用微信查单接口确认。
4. **统一契约与接口文档**：
   - 任何涉及后端的接口新增或变更，必须同步更新 `docs/openapi.yaml` 与 `docs/API.md`。
