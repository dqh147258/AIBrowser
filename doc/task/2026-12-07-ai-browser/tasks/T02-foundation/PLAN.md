# T02 工程、账号模型与持久化

r2 · [总计划](../../PLAN.md) · [需求原文](../../USER-REQUIREMENTS.md) · [共享数据与接口](../../CONTRACT.md) · [执行清单](TODO.md)

## 输入与开工条件

R1、R5–R7、Q1/Q2。可与 T01 并行。输入为空项目与 CONTRACT.md；SDK 平台和工具见总计划。

## 独占写入范围与交接产物

根 Gradle wrapper、版本清单、app/build.gradle.kts、app/src/main/AndroidManifest.xml、model/、store/、单元测试。唯一工程接线由本任务负责人维护，其他任务提交所需依赖/组件清单。 包路径简写均相对 `app/src/main/java/app/aibrowser/`，测试与 Gradle 文件按 Android 工程常规根目录。所有产物均待创建。

## 实施顺序

1. 使用 Kotlin、Compose Material 3、JVM 17、单应用模块，按 Java 包划职责。以固定上游工具链配置 compileSdk/targetSdk 37，首次原型以 API 29 为候选下限，实际最低版由 T01 与用到的 SDK 实测确定。用 dependency verification 固定校验，每台设备交付一个 APK，首个真机产物 arm64-v8a；为模拟器构建对应 ABI。T07 按验证覆盖决定发行 ABI。Manifest 只注册私有服务与一个导出 launcher；合并三方 manifest 后审查。 依赖清单、验证散列、qa/release 构建及签名入口由 T02 独占。

2. 实现 LibraryStore(SQLiteOpenHelper, KeyStore) 的 observeEntries、createEntry、updateEntry、deleteEntry、createProfile、beginDeleteProfile、finishDeleteProfile、commitSelectedNode 和订阅事务。按契约分表，entry.profileId 加索引、sourceId/fingerprint 唯一作用于同一订阅，选中节点外键实施显式删除语义。只用一个主进程写库，子进程走窄 IPC。查询首页用一次 JOIN（入口、Profile），按稳定键映射 StateFlow，仅数据变化时通知。

3. 首次事务创建两个 Profile 和两个本地模板：GPT（ChatGPT）→ https://chatgpt.com/，Gemini → https://gemini.google.com/，均 FULL；seedVersion 同事务更新，用户删掉模板后不会复活。首版 schema v1，mode 默认 FULL；fullOutboundTag 可空，同节点事务提交。未来从第一个实际发布的库版本开始维护迁移。删除 Profile 展示引用，显式移走或移除所有入口后执行两阶段删除；DELETING 状态拒开，T05 清理成功后删除元数据，崩溃后继续。

4. 使用 AndroidKeyStore AES/GCM/NoPadding 每次写用新 IV，AAD 绑定行 id 和密文版本。测试密钥不可取时返回 KEY_UNAVAILABLE。禁用包含账号/节点材料的自动备份、调试日志与崩溃附件，保留本地可操作错误。

## 验收

- **T02-A1**　空库启动两次，只生成两条模板、两个 Profile；删除 GPT 并重启后不复活。SQL 查询 plan 与查询计数显示 200 条入口同样只做一次关联查询。

- **T02-A2**　两个相同 URL 使用同/不同 Profile、FULL/RULES 均可保存；未知外键、危险 scheme 拒写；删除一条入口其余入口与 Profile 不变。新库不指定 mode 的入口得到 FULL。

- **T02-A3**　删除中断在目录清理前后分别重启，可恢复；引用期间禁止删除。检查备份清单、数据库与脱敏日志，原始凭据不出现；对密文篡改单字节只影响该条读取。

- **T02-A4**　同一自定义节点有两个合规出口，显式选第二个、退出并冷启动，读取相同 fullOutboundTag；刷新后该标签失效只提示重选 FULL，不能改用第一个，原 RULES 仍可使用。首个成功模式触发一次选中节点写事务；延迟到达的旧 selectionId 不得覆盖。

## 检查、失败与恢复

仓库根建立 `./gradlew :app:testDebugUnitTest :app:assembleDebug`，真机 SQLite、Keystore 用 `:app:connectedDebugAndroidTest`。本任务固定全项目构建和版本目录，其他负责人不并发改同一清单。 在 [TODO](TODO.md) 记录可复现结果。改变网络边界、数据格式或调用签名时暂停受影响项，按总计划的异议规则处理。
