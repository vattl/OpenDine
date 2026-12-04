# Deployment Safety

- CI 只编译、测试和生成制品，不执行生产部署。
- 生产部署必须由批准的发布流程和环境保护规则触发；本任务不修改 GitHub 组织权限。
- 禁止开发环境连接生产数据库、支付商户、真实 KDS 设备或生产对象存储。
- 发现未知支付/设备状态时，立即停止 V2 下游调用，不影响 POS 核心收银。
- 回滚优先使用上一份已验证 JAR、上一版配置和数据库向前兼容迁移；禁止回滚已执行的不可逆 SQL。
- 事故处理：停止 V2 流量 → 保留日志/审计 → 恢复 V1 → 核验订单、支付、KDS、日结 → 复盘并补测试。

## 需要管理员在 GitHub 手动设置

保护稳定分支：Require pull request、Require status checks（server-quality、V1/V2 CI）、Require conversation resolution、禁止 force push/delete；生产环境启用 required reviewers，V2 CI 不授予 production environment 权限。
