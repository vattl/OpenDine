<p align="center">
  <h1 align="center">🍽️ OpenDine AI智能餐饮系统 (V2.1)</h1>
  <p align="center">
    <strong>全场景高可用开源餐饮数字化与 AI Agent 运营系统</strong><br>
    微信小程序点餐 + 智能收银 POS + 多租户 SaaS 管理端 + KDS 2.0 后厨流批协同 + AI 大模型与按需 Skill / MCP Agent 控制台
  </p>
  <p align="center">
    <a href="https://op.laofei.com.cn"><strong>🌐 产品官网：https://op.laofei.com.cn</strong></a>
  </p>
  <p align="center">
    <a href="https://op.laofei.com.cn"><img src="https://img.shields.io/badge/Website-op.laofei.com.cn-0ea5e9.svg" alt="Website"></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache%202.0-blue.svg" alt="License"></a>
    <img src="https://img.shields.io/badge/Java-8%20%7C%2011%20%7C%2017-orange.svg" alt="Java">
    <img src="https://img.shields.io/badge/Spring%20Boot-2.3.2.RELEASE-brightgreen.svg" alt="Spring Boot">
    <img src="https://img.shields.io/badge/Flutter-3.x-blue.svg" alt="Flutter">
    <img src="https://img.shields.io/badge/Uni--App-Vue-green.svg" alt="Uni-App">
    <img src="https://img.shields.io/badge/MySQL-5.7%20%2F%208.0-blue.svg" alt="MySQL">
    <img src="https://img.shields.io/badge/PRs-welcome-brightgreen.svg" alt="PRs Welcome">
  </p>
</p>

---

## 📖 项目简介

**OpenDine** 是一套专为现代实体餐饮门店与连锁品牌打造的**全链路数字化开源系统**。项目基于真实餐饮业务场景持续打磨，覆盖**顾客端扫码点餐与外卖**、**商家收银前台与日结交班**、**多租户 SaaS 运营后台**、**KDS 后厨流批协同大屏**、**AI 大模型与按需专家 Skill / MCP 经营助手**以及**多联网络云打印**的完整闭环。

系统针对餐饮高峰期并发高、网络易抖动等痛点，在收银与后厨模块深度实现了**云端权威 + 显式边缘容灾（KDS-CA-2.0）双模通信架构**，保障点餐、结账与厨房划菜出餐在断网场景下仍可平稳运转并在恢复后幂等对齐。

---

## 🏗️ 仓库模块架构 (Monorepo)

```text
OpenDine/
├── server/          # ☕ 后端服务 (Spring Boot 2.3.2 / MyBatis-Plus / Redis / WebSocket / AI Agent & MCP)
├── miniprogram/     # 📱 顾客端：微信点餐与外卖小程序 (Uni-App / Vue)
├── pos_app/         # 🖥️ 收银端：POS 点餐收银一体机应用 (Flutter 3.x：Windows / Android 平板)
├── admin_panel/     # 💻 管理端：多租户 SaaS 运营、财务与 AI Agent 控制台 (Flutter 3.x：Web / Windows)
├── kds_app/         # 🍳 后厨端：KDS 2.0 实时出餐协同大屏 (Flutter 3.x：Windows / Android 大屏)
├── packages/        # 📦 前端共享基础组件包 (shop_core 共享领域模型)
├── deploy/          # 🚀 Docker-Compose / Nginx / 开箱即用脱敏数据库初始化脚本 (deploy/sql/init.sql)
└── docs/            # 📚 OpenAPI 接口规范、权限设计、架构文档与运维指南
```

---

## 🌟 核心特性（V2.1 全面升级）

### 1. 后端服务 (`server/`)
- **细粒度 RBAC 与接口权限矩阵 (`DbApiPermissionMapping` / `SysInterceptor`)**：
  - B 端接口严格对齐 `t_api_permission` 表（支持 `*` 单段通配符与 `HTTP Method + Path` 校验）；
  - 收银高危操作（改价、退菜、整单作废、大额退款）支持店长双人授权与审批二维码（60s 可配置复用窗口）；
  - C 端用户支持微信静默登录、手机号安全绑定与会员合并资产守恒。
- **AI 大模型、按需专家 Skill 库与 MCP 控制台 (`com.lanf.saas.operations.*`)**：
  - **多厂商/多协议大模型接入**：支持 DeepSeek、火山方舟、通义千问、智谱 GLM、Kimi、硅基流动、OpenAI、Google Gemini、Anthropic Claude、OpenRouter 与本地 Ollama/vLLM；
  - **按需加载专家 Skill 库 (`AgentSkillRegistry`)**：采用「轻量目录索引 + 意图路由按需加载」机制，普通查询零上下文开销；内置 ClawHub `inventory-demand-planning`（Apache-2.0）餐饮备货与安全库存预测专家 Skill，支持后台在线编辑、`.md` / `.zip` 上传与热生效；
  - **MCP 与 Agent 能力治理**：内置受控读/写能力注册中心（写操作强制二次确认弹窗），支持注册外部 Streamable HTTP / SSE MCP Server 与在线探活；
  - **AI 销量与 BOM 备料预测**：结合历史同星期销量、节假日因子、Open-Meteo 气象修正与 `t_dish_material_bom` 自动生成 7 天备料计划。
- **聚合支付、日结对账与外卖调度**：
  - 微信支付 APIv3 直连 / 服务商模式、退款幂等守护（`t_payment_refund_guard`）、跨日营业班次日结对账与五维交叉核验；
  - 完整待支付微信订阅消息提醒（`ORDER_UNPAID`）、同城配送调度与实时骑手轨迹。

### 2. 收银端 POS (`pos_app/`)
- **统一工业风弹窗与提示体系 (`cashier_feedback.dart`)**：亮/暗双主题自适应的 `CashierToast`（顶部居中浮层不遮挡底栏）、`CashierDialog`（语义徽章 + 结构化信息卡 + 大触控按钮）与 `CashierModalShell`。
- **完整前台收银闭环**：桌台状态看板、开台点单、挂单/取单、改人数、整单/部分退菜、折扣与优惠券、混合支付与微信刷卡/扫码结账、交接班钱箱盘点、全单作废与小票/厨打路由。

### 3. 管理端后台 (`admin_panel/`)
- **多租户 SaaS 运营工作台（V2.1）**：边到边全宽布局，涵盖经营总览、商品与 BOM 成本毛利、库存调拨、订单与外卖、会员治理与合并、财务日结、员工与 RBAC 权限、门店通知中心、SaaS 租户生命周期与 14 天自助试用。
- **超级管理员专属「AI 大模型与 Agent 控制台」**：统一管理全局模型参数与连通性测试、专家 Skill 上传/编辑/路由模拟、Agent 能力开关与外部 MCP Server、以及各租户门店的 AI 一键开通与调用审计。
- **登录页支持「记住账户」**：基于本地加密存储，支持历史账户下拉快选与一键移除。

### 4. 后厨端 KDS (`kds_app/`)
- **KDS-CA-2.0 云端权威 + 显式边缘容灾**：正常优先直连云端；公网异常时自动经收银端局域网代理进入显式容灾态，离线划菜写入本地 Outbox，云端恢复后按顺序幂等重放对齐。
- **全功能后厨菜品协同**：支持待配菜 / 待制作 / 待传菜 / 已完成多队列流批推进与撤回（Undo Toast）、等叫与起菜拦截、催菜置顶、门店级 `t_dish_shop` 缺货沽清与二次确认，以及顶部**退菜声光强提醒横幅（15 秒自动消失，支持整行与部分退菜）**。

### 5. 微信小程序 (`miniprogram/`)
- 支持扫码堂食点餐、自提与外卖下单、多人同桌加菜、套餐动态自选、会员储值/优惠券/积分与实时订单状态追踪，并支持多租户 SaaS 小程序自动识别与支付渠道开关控制。

---

## 🚀 极速部署指引

### 方式一：Docker Compose 一键启动（推荐）

```bash
cd deploy
cp .env.example .env
# 按需修改 .env 中的数据库密码、JWT 密钥等配置
docker compose up -d
docker compose ps
```

- **统一入口（Nginx）**：`http://localhost`
- **后端服务端口**：`http://localhost:8080`
- **MySQL 首次初始化**：自动导入 [`deploy/sql/init.sql`](deploy/sql/init.sql)（已包含完整表结构、RBAC 角色/权限/接口权限矩阵、审批冲突策略及脱敏示例门店与默认超管账号）。
- **默认初始超管账号**：`admin` / `Admin@123456`（**首次登录后请立即修改密码**）。

### 方式二：源码本地开发运行

#### 1. 后端工程 (`server/`)
- **环境要求**：JDK 8+（兼容 JDK 11/17）、Maven 3.6+、MySQL 5.7/8.0、Redis
```bash
cd server
# 1. 创建空库 db_diancan 并导入 ../deploy/sql/init.sql
# 2. 复制根目录 .env.example 为 .env 并填入本地数据库连接与 JWT 密钥
./mvnw clean package -DskipTests
./mvnw spring-boot:run
```

#### 2. 微信小程序 (`miniprogram/`)
1. 使用 **微信开发者工具** 打开 `miniprogram` 目录；
2. 在 `project.config.json` 与 `manifest.json` 中填入您自己的小程序 `appid`；
3. 将 `utils/requestUtil.js` 中的 `baseUrl` 修改为您的后端域名或本地地址（如 `http://127.0.0.1:8080`）。

#### 3. Flutter 桌面/平板端 (`pos_app/`, `admin_panel/`, `kds_app/`)
- **环境要求**：Flutter SDK 3.x+
- 在对应工程 `lib/src/core/app_config.dart`（或通过 `--dart-define=API_BASE_URL=https://your-domain`）配置后端 API 地址：
```bash
# 收银端 POS
cd pos_app && flutter pub get && flutter run -d windows

# 管理端后台
cd ../admin_panel && flutter pub get && flutter run -d windows

# 后厨 KDS 大屏
cd ../kds_app && flutter pub get && flutter run -d windows
```

---

## 🔐 开源数据脱敏说明

本开源分支 (`main`) 已完成全量脱敏检查：
- 不包含任何真实生产域名、服务器 IP、微信 AppID / Secret、支付证书、API Key 或真实客户/订单数据；
- `deploy/sql/init.sql` 仅保留建表结构、基础 RBAC 角色与权限初始化数据以及脱敏演示种子数据，可直接用于全新环境冷启动。

---

## 📄 开源许可证

本项目基于 [Apache License 2.0](LICENSE) 协议开源。  
允许个人与企业免费商用、修改与集成，商业使用请保留原始版权声明与许可文件。
