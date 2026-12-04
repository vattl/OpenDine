# Java Agent 候选验证

| 事项 | LangChain4j | Spring AI |
| --- | --- | --- |
| 锁定依赖 | `dev.langchain4j:langchain4j:0.36.2` | `org.springframework.ai:spring-ai-model:1.0.0` |
| 对照输入 | 共用 `merchant-intents.tsv` 的八条中文输入及预期意图；独立 JVM，不修改收银服务的 POM | 同一语料、相同隔离 |
| 适配探针 | 用 SDK 的 UserMessage 构建并回读用户文字 | 用 SDK 的 Prompt 构建并回读用户消息 |
| 本机实测 | Maven 离线解析缺少指定依赖，SDK 未加载，不能报告运行结果 | Maven 离线解析缺少指定依赖，SDK 未加载，不能报告运行结果 |
| 选择结论 | 两者均保留为待测候选，尚无依据选出框架 | 未将候选 SDK 加入 POS 或业务审批服务 |

仓库基线为 Java 8 / Spring Boot 2.3.2.RELEASE。探针目录中的 `run-probe.ps1 -Framework langchain4j` 和 `run-probe.ps1 -Framework spring-ai` 使用固定 Maven 坐标和离线缓存。命令遇到依赖缺失直接退出。获得已审核的 SDK 后可在独立测试 JVM 复跑，确定其字节码能否被选定 JDK 加载，以及消息能否按原样往返。Spring AI 的目标版本 Prompt API 提供按文本构建及读取消息的方法。[版本 API](https://docs.spring.io/spring-ai/docs/1.0.0/api/org/springframework/ai/chat/prompt/Prompt.html)

业务边界测试独立验证结构化数据、权限白名单、超时/错误降级、跨店与过期版本。模型 transport 测试使用隔离连接替身。该结果不计作两家 SDK 的推理质量、中文意图准确率、费用或吞吐性能。要完成 G3 对比，应使用获授权的同一模型、相同门店能力快照和脱敏标注指令，通过两套框架输出候选，比较真实正确率/金额字段准确率/延迟/成本及失败后业务零写入。选型门槛及可用模型仍需项目方确认。

`*-offline.log` 与 `*-probe.log` 分别记录 Maven 直接解析和可复跑探针的实际阻塞。DeepInfer 不参与上述 SDK 对比。

环境检查发现 JDK 8、JDK 21 与 Maven 3.9.15。指定 SDK 在 Maven 和 Gradle 的标准缓存中没有 JAR。PATH 和常见安装目录没有 Docker/Podman CLI；未发现用户级 Maven settings、Gradle init、额外制品库变量名、模型凭据变量名或可调用的 Java/模型沙箱连接器。检查只判断存在性。当前允许联网的域名不含 Maven Central 和托管模型推理主机；访问公开文档不能代替下载带校验和的依赖或验证模型。

真实二选一验证缺少两项输入：一套含候选框架及其传递依赖的已核准 Maven 缓存或可访问镜像，以及能从隔离 JVM 访问的获准模型测试端点和专用测试授权。完成第一项即可实跑 SDK 消息对照；评估语义准确率、耗时与计费还需要第二项及经商户授权的标注语料。当前可运行的 JDK 商户模型适配器使用官方 `deepseek-flash` 名称与固定 HTTPS 路径。[调用格式](https://api-docs.deepseek.com/) · [结构化输出支持](https://api-docs.deepseek.com/quick_start/pricing/)
