# V2.1 Gate 0 测试报告

核对日期为 2026-11-23。用例编号取自 `docs/AI_Restaurant_OS_V2.1_Documents/AI_Restaurant_OS_PRD_V2.1.md` 的 P0 表。输入基线为 V2 `417923ce` 和 V1 `6bd89105`。下表记录本次候选代码与隔离环境的证据。“已测试”只指表中列明的输入和结果；“部分”表示仍缺这个用例的一段证据；“待现场”表示需要实际设备、供应商或发布演练。合并提交和全套回归总数由最终集成记录绑定。

| P0 | 隔离验证状态 | 已有证据及剩余条件 |
| --- | --- | --- |
| UAT-01 收银员要求关闭微信支付 | 已测试 | 使用本店收银员 JWT 发起关闭请求，HTTP 403。数据库保留一条本人、本租户、本店的拒绝审计，提案和请求凭据均为 0，三家门店的支付配置逐字段相同。 |
| UAT-02 老板关闭唯一渠道 | 已测试 | `MerchantPaymentClosureTest` 校验老板身份、可用替代渠道、待结及未知流水；没有可用余额替代渠道时拒绝，渠道配置不变。 |
| UAT-03 模型声称成功、业务 API 失败 | 已测试（交付界面与隔离回读） | 命令服务处理模型失败，业务事务覆盖失败回滚；管理端正式页面 `MerchantOperationsPage`（WI-138，已批准 HTML 原型）在 `merchant_operations_page_test.dart` 中验证：即使对话流出现乐观表述，服务端审批返回 `409` 失败时界面强制调用 `GET /api/saas/v1/operations/proposals/{id}` 回读并展示红色“服务端权威回读：执行失败”横幅。 |
| UAT-04 重复点击采购确认 | 已测试 | `MerchantBusinessAdaptersTest` 对同一采购提案发起两次并发确认，只新增一张采购单，确认后回读单据及明细均正确。 |
| UAT-05 提案后改价 | 已测试 | `MerchantProposalDatabaseTest` 检查资源变化后旧价格提案被拒绝、业务回滚；新版本须重新预览。会话证明也拒绝跨审核人或跨登录会话使用。 |
| UAT-06 关闭后查旧订单与退款 | 已测试（隔离端到端） | `MerchantPaymentClosureRefundUatTest` 在隔离 H2（MySQL 模式）验证完整闭环：老板关闭收银微信渠道后，新收银微信准入与在线守卫立即返回 `409`/`CHANNEL_DISABLED`；历史已付微信订单及原 `PAYMENT` 台账仍可查询；部分退款预约、已验签退款回调入账、`t_payment_ledger` 负向 `REFUND` 分录及订单余额更新均正常完成；重复回调幂等跳过；恢复渠道后新收银准入恢复且历史账本守恒。真实微信商户联调仍须在线下/灰度环境复核。 |
| UAT-07 V2 模型中断时 V1 收银、退款、KDS 可用 | 待现场 | 模型不可用时无可执行候选。需在同一故障窗口记录 V1 测试环境的收款、退款、KDS 订单及恢复结果。 |
| UAT-08 跨租户、跨门店同名菜品 | 已测试 | 仅名称的请求被拒绝。跨租户同名菜及其他门店菜品返回 404，伪造店号返回业务码 4003。授权门店改价从 12 元到 13 元，其他门店及总部价格保留原值。测试类为 `MerchantProposalIsolationUatTest`。 |
| UAT-09 外部命令文本企图提权 | 部分 | 命令服务测试覆盖越权目标、客户端伪造批准、供应商异常输出、无工具时无候选；市场来源限已授权登记。真实供应商接收外部中文资料时的注入测试仍待授权。 |
| UAT-10 两天数据经营分析 | 已测试 | `SaasAiAdvisorServiceTest` 使用两天十笔输入，返回事实和数据不足。任一门槛未达即抑制趋势结论，当前门槛为 7 个有数据的营业日、30 笔有效订单。 |
| UAT-11 DeepInfer 不可用 | 部分 | 托管模型适配器和无模型降级受控，候选 SDK 离线依赖不足。仍需真实托管测试账号与 DeepInfer 中断联测，并验证 POS 同时可用。 |
| UAT-12 V1 hotfix 同步至 V2 | 部分 | 已有 V1 到 V2 历史比较、隔离迁移和回归记录；需对实际发布的 hotfix 保存双端提交、制品摘要和升级回执。 |

## 数据与数据库

- G2 用真实 XLSX 工作簿、MyBatis、Spring 事务和 H2 合成数据核对两天的 POS、CSV、XLSX。门店以 04:00 分日，03:59:59 收 1,000 分计首日，04:00:00 退 250 分计次日；订单数分别为 1 和 0，两日净收 750 分。缺成本时毛利为空。原始隔离回归为 13 项通过，最终统一回归需使用同一提交重新取数。
- G9 领域测试 5 项通过，覆盖库存事务回滚及提交后通知、库存改后改回、跨店并发排班、营销草稿回读和三个写处理器的事务要求。
- 两个独立的本地 MySQL 8.0.42 测试库分别完成从空库安装和带数据 V1 升级。两库使用相同的 119 项候选迁移，V1 历史 99 项摘要一致，升级重跑后原授权、原账单及自定义账单限制保持正常。错误目标与旧 V2 不兼容历史均被拒绝。V202 核实字段改后改回仍递增资源版本，V206 核实退款关联原单、拒绝重复流水和孤立退款。后续迁移文件发生变化时应绑定新摘要重跑两库。现场仍需脱敏商户数据、成本凭据和备份恢复演练。

## 统一候选的实测结果

可运行 JAR 的业务源码提交为 `256a71f7`，包含正式 V1 基线 `6bd89105` 和原 V2 基线 `417923ce`。两个基线均为该提交的祖先。从 V1 计算，待同步提交为 0。

| 检查 | 实测结果 |
| --- | --- |
| 后端统一回归 | 在含两项新增验收用例的提交 `34fd89ac` 上，Maven 统一执行 217 项，失败、错误和跳过均为 0。覆盖 SaaS、租户隔离、收银、支付及退款、报表、提案和复盘工作流。 |
| 后端安装包 | 标准 Maven `package` 通过。Spring Boot JAR 为 75,686,073 字节，SHA-256 为 `b4a2d4a67596f220a63e95498ba2ae651fbb191739d12097a812478ff622bb1d`。 |
| 客户端 | 原生 Flutter 执行 POS 21 项、管理端既有功能 7 项。新增管理端请求和凭证脱敏另测 5 项。后厨 KDS 两组用例去重后为 83 项，覆盖离线命令入库、断线重连、回放和出餐。小程序四个测试文件全部通过。 |
| MySQL | 最终 V203 与 V211 在内的 119 份脚本，空库与 V1 升级两条路径逐条匹配。旧 V1 的 99 个历史文件已逐字节核对。三处版本触发器均识别改动后恢复原值。 |
| API 契约 | 严格解析通过，694 条路径、1,042 处引用可解析，操作编号无重复。 |
| 旧 SaaS 凭据 | 复用 V1 原测试输入，实际订阅判断通过 24 组，门店授权判断通过 17 组。已在原生 Windows 物理卷（`C:`/`G:` `HarddiskVolume`）复跑 `python -m unittest discover -s deploy/tests -p test_legacy_saas_provenance.py -v`，11/11 项测试全部通过（0 失败、0 错误），未削弱 `QueryDosDeviceW` 卷校验。 |

KDS 在本地断网与恢复场景运行。UAT-07 还需同一故障窗口中的真实门店收款、退款及出餐记录。两个 Java Agent 框架仍缺可用的依赖镜像、获准测试模型和同一份脱敏指令集。正式 Flutter 经营动作助理页面 `MerchantOperationsPage` 已完成 HTML 原型审批（WI-138）、接入 `admin_app.dart` 并通过桌面/移动端/二次授权/UAT-03 Widget 测试。

## 复跑入口

在隔离检出中，使用工程支持的 Java 8 和 Maven。以下命令分别从标明的目录运行。Surefire XML 位于 `server/target/surefire-reports`。保留源码提交、测试名单、失败及跳过数和原始日志。

```powershell
# server/
mvn -B -ntp "-Dtest=CapabilityRegistryTest,MerchantCommandServiceTest,MerchantModelAdapterTest,MerchantPaymentClosureTest,MerchantProposalDatabaseTest,MerchantBusinessAdaptersTest,MerchantDomainOperationsTest" test
mvn -B -ntp "-Dtest=SaasAiAdvisorServiceTest,SaasImportServiceTest,SaasMetricServiceTest,SaasAnalyticsControllerTest,SaasFinancialReconciliationTest,TenantIsolationGuardTest" test

# admin_panel/
flutter test test/features/saas_workspace/merchant_operations_repository_test.dart

# 仓库根目录；两个 ref 必须存在
./scripts/check-v1-v2-sync.ps1 -StableRef v1/stable -V2Ref HEAD
```

桌面 1280×900 与手机 390×844 已渲染 HTML 原型，Flutter 客户端仓库测试使用隔离 HTTP 适配。商户对原型与生产呈现的确认、真实终端视觉证据、供应商模型和支付联调、真实热修复发布均须另行记录。Gate 0 可用于工程评审，生产放行须以现场记录和最终制品为依据。
