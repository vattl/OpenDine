# Isolation Audit

| 面 | 当前证据 | 状态 | 动作 |
|---|---|---|---|
| Git | `dev` 工作区有大量修改；`main` 与 `dev` 分离 | PARTIAL | 保护当前修改；建立 `v2/integration` |
| Worktree | 已有多个 worktree，但无本项目 V1/V2 专用命名 | PARTIAL | 使用 `.worktrees/pos-main`、`.worktrees/pos-v2` |
| 数据库 | debug profile 使用 3307/db_diancan_debug；生产默认 3306/db_diancan | PASS（本地） | V2 使用独立 DB 名和端口，禁止生产连接 |
| 端口 | 默认 8080；debug 18080 | PASS（本地） | V2 模板固定 28080 |
| 文件/上传 | debug 已使用 `.local/debug` | PASS（本地） | V2 使用 `.local/v2` |
| 支付 | 商户配置来自 DB；debug 不启用真实下游 | PARTIAL | V2 仅允许 stub/沙箱凭据 |
| KDS | 云端权威 KDS；已有 debug 配置 | PARTIAL | V2 禁止真实设备地址，使用 stub |
| CI | 已有 server-quality，无部署步骤 | PASS | 增加 V1/V2 路由工作流，不覆盖旧流程 |
| Feature Flag | `ai` 配置存在，但无统一按租户/门店基础设施证据 | PARTIAL | 提供默认关闭模板和后续实现边界 |
| 测试 | 有大量后端能力测试 | PARTIAL | 增加隔离静态检查；V2 专项测试待业务实现 |

## 高风险耦合点

订单支付回调、退款/结算、KDS 出餐事件、日结/报表、权限拦截器和 WebMCP 均可能被 V2 数据模型或授权改造影响。任何 V2 变更必须先经过影响面评估，并保持云端 KDS 权威、支付回调幂等和 POS 收银可用。
