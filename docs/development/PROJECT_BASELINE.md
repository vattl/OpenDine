# Project Baseline — V1/V2 双轨研发（2026-11-02）

## 已验证事实

- 当前工作分支：`dev`；工作区存在大量未提交修改和未跟踪文件，全部视为受保护资产。
- 远程：`origin=https://github.com/vattl/BbqMiniProgram.git`，`oss=https://github.com/vattl/OpenDine.git`。
- 已存在分支包括 `main`、`dev`、`feat/ai-smart-dining` 等；尚未发现 `v2/integration`。
- 已存在多个 Git worktree；未发现本项目专用的 `pos-main` / `pos-v2` 命名目录。
- 后端位于 `server/`，Spring Boot 2.3.2、Java 8、Maven Wrapper、可运行 JAR；默认端口 8080。
- 本地调试 profile 已存在：`application-debug.yml`，端口 18080，数据库 `127.0.0.1:3307/db_diancan_debug`，本地上传目录 `.local/debug`。
- 生产默认配置使用 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD`；支付商户配置来自数据库，私钥目录由 `PAYMENT_PRIVATE_KEY_UPLOAD_DIR` 指定。
- 数据库迁移位于 `server/src/main/resources/db/migration/`，采用版本化 SQL；Redis 依赖存在，但本次审计未确认独立实例或 key 前缀约束。
- 已有 CI：`.github/workflows/server-quality.yml`，使用临时 MySQL 3307、Java 8、`clean verify -Pprod,quality`，没有生产部署步骤。
- 测试主要位于 `server/src/test/java`，覆盖支付、订单、KDS、权限、迁移等若干能力；未发现专用 V2 多租户隔离测试套件。

## 保护边界

本轮不修改既有业务实现、不删除或覆盖工作区改动、不连接生产数据库、不使用生产支付或 KDS 凭据。生产分支和部署权限保持人工审批。

## 目标状态

V1 在稳定主线维护；V2 在 `v2/integration` 及其独立 worktree、数据库、端口、凭据和 CI 中演进。V1 稳定修复通过显式同步记录进入 V2；V2 未完成代码不得反向进入生产主线。

## 未确认项

生产分支的组织级保护规则、Redis 部署拓扑、真实 Staging/V2 凭据、脱敏数据副本流程、GitHub 环境审批权限需要仓库管理员补充确认。
