# V2.1 数据库安装与升级

V2.1 使用同一套服务端迁移。V1 `saas_*` 继续保存原有租户、门店、授权和账单。`/api/saas/v1` 使用独立的 `v2_saas_*` 表，同一个数字 ID 在两套表中没有关联含义。升级只初始化 V2 套餐目录。门店和管理员须通过业务流程明确注册、绑定。

## 新建空库

使用现有的 `com.lanf.database.FreshInstallBootstrap` 空库安装入口。将 `BOOTSTRAP_REPOSITORY_ROOT` 指向与 JAR 同一版本的仓库。安装器会检查空库并执行包内所有迁移。

## 从 V1/stable 升级

先在现有 V1 库的独立备份副本上演练。升级时暂停应用写入，使用已验证可以恢复的备份。设置以下环境变量，密码通过运行环境注入。

| 环境变量 | 值 |
| --- | --- |
| `MIGRATION_JDBC_URL` | 包含目标数据库名的 MySQL JDBC 地址 |
| `MIGRATION_DB_USER`、`MIGRATION_DB_PASSWORD` | 该数据库的迁移账户与密码 |
| `MIGRATION_CONFIRM_V1_DATABASE` | 与 JDBC 实际选中的数据库名完全相同 |

从 `server` 目录执行以下命令。如果构建产生其他文件名，请替换 JAR 路径。

```sh
java -Dloader.main=com.lanf.database.UnifiedSchemaUpgrade -cp target/diancan-0.0.1-SNAPSHOT.jar org.springframework.boot.loader.PropertiesLauncher
```

升级器先检查 V1 V007 至 V106 已发布版本的全部校验和，其中 V077 为空号。它会拒绝缺失、旧 V2、被修改或顺序不一致的历史，以及没有版本记录的 V2 表。检查通过后才执行新增版本。成功后再次运行会校验历史并正常退出。

MySQL 会单独提交部分 DDL。执行中断时，`t_app_schema_version` 中的 `APPLYING` 标记会阻止自动重放。保留失败输出和数据库副本，在新库恢复已验证备份后重新执行。旧 V2 测试库请按空库流程创建独立的新库并重新生成测试数据。
