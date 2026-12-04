# 空库安装冲突定位

复核基线为阶段二联合分支的 0c48165b。财务联测在独立空库初始化时报告 MySQL 1050 / SQLSTATE 42S01，失败步骤为 V093。本记录提供源代码定位。原始 MySQL 执行日志由财务联测留存。

| 执行位置 | 内容 |
| --- | --- |
| server/src/main/java/com/lanf/database/FreshInstallBootstrap.java 第 119、151 行 | 先导入 deploy/sql/init.sql。 |
| deploy/sql/init.sql 第 2059、2072 行 | 已创建 t_courier_dispatch_source 与 t_courier_cancellation。后者包含 waiting_generation、uq_courier_cancel_waiting 及 reconciliation_note。 |
| FreshInstallBootstrap.java 第 157 至 172 行 | 顺序执行各版本 SQL 并登记校验值。 |
| server/src/main/resources/db/migration/V093__courier_cancellation_recovery.sql 第 1 行 | 再次无条件创建 t_courier_cancellation。 |
| V094__courier_pending_dispatch_cancellation.sql 第 1 至 4 行 | 再次添加生成列与唯一索引。 |
| V095__courier_dispatch_source.sql | 再次创建配送来源表并添加 reconciliation_note。 |

修复需要明确基线快照与版本化迁移对这两张表的所有权，兼容单独导入快照的使用方，同时保留历史迁移的校验值。需要以空库安装、历史库逐版本升级、结构一致性、版本账本以及既有异常结构的拒绝行为验证。仅把 V093 改成 IF NOT EXISTS 仍会触发后续两版的冲突。

该修复尚未达到项目实施门禁。WI-136 原有的实施就绪记录限定在另一个工作树的 T01 配送业务改动。本记录不构成修复、验收或集成。

## 已执行的检查

- check_overlap.py 读取当前 Git HEAD 的脚本内容，报告 V093 与 V095 的重复建表项，实际退出码为 1，输出在 static-overlap.txt。此检查属于静态诊断。
- gate.py --phase ready 在本目录实跑失败，输出在 readiness.txt。缺少正式 Work Item、影响图、实施设计、实施就绪、场景矩阵及交付门禁资料。
- 独立分支 codex/phase2-bootstrap-v093 以 0c48165b 建立，仅追加本诊断证据。
## 后续修复状态

独立工作树的可修复前置已经补齐，实际工作树预检与实施就绪门禁均通过。随后仅在 FreshInstallBootstrap 导入快照时排除两张配送表，交由原始 V093–V095 建立。快照文件和历史迁移文件保持原始内容。

- 原安装器11项基线测试通过。
- 新增快照重放断言先失败，修复后12项通过。独立重跑四阶段证据已落档。先前命令选择器、日志占用和编译失败均保留在 initial-observation，未计入通过。
- 规格审查发现匹配可能跨表及重复定义未拒绝。新增两项用例先观察14项中2项断言失败、0运行错误，修复后14项通过。
- 修复后的 JAR 已重新完成 Maven package。
- 两次完整空库尝试分别在300秒、1200秒达到时限，后者已进入V020。保留两个独立合成库和日志。
- 使用该隔离库继续剩余版本迁移，结果见 continuation.log。这一验证范围为迁移恢复，完整从零安装尚未完成验收。
- 尚待最终不同上下文复审、审计与集成门禁。

最终缩进边界回归先以15项中1项断言失败复现，限制首个分号边界后15项全部通过。最终JAR哈希与测试计数见 final-manifest.json。恢复库与原始升级链的最终两表结构、V093–V095校验值全部一致，见 mysql-parity.json。原始运行日志集中压缩于 execution-evidence.zip。完整从零安装最终步骤与正式独立审计仍待完成。

## 2026-11-18 完整空库验证

最终 JAR 在新 UUID 空库完成一次连续完整安装，退出码 0。基线、V093–V095、身份种子和内置就绪检查全部执行。另独立重跑十五项单测全部通过。后置实库核对管理员 1 个、门店 1 个且禁止点餐、KDS 云权威记录 1 条，87 个迁移校验值一致。第二次启动安装器实际拒绝非空库，退出码 1，身份行数未变化。

full-install-20261118.log/json 和 full-postconditions-20261118.json 为本轮原始证据。为降低测试盘开销，独占合成实例 flush 参数临时为 2 并恢复原值 1，记录见 test-instance-tuning.json。本轮不包含崩溃耐久性证明。旧完整安装超时已补齐为本轮连续完成；原实施凭据和规范日志链仍未闭合，正式验收须保留该问题。
