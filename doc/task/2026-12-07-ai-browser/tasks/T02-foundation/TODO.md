# T02 执行清单

[实施方案与验收定义](PLAN.md) · [共享契约](../../CONTRACT.md)。采用 r2。

## 实现

- [x] 对应实施第 1 步：配置单 APK、ABI 筛选、依赖校验、qa/release 构建和签名入口。工程以 Gradle 9.8.2、JDK 21 和 Android SDK 37.2 完成配置，JVM 字节码目标为 17。GeckoView 161 AAR 的最小编译 SDK 为 37.2，targetSdk 为 37。
- [x] 对应实施第 2 步：建立 SQLite v1、WAL、外键、索引、节点与订阅事务和 StateFlow。首页数据通过一次入口与 Profile 的关联查询读取。
- [x] 对应实施第 3 步：首建事务写入 GPT／Gemini、两个 Profile 和 seedVersion。使用 selectionId 串行确认首次成功的选择。保存原始大小写的 FULL 出站标签。Profile 删除在引擎目录清理前写入 DELETING，清理成功后删除元数据。
- [x] 对应实施第 4 步：Android Keystore 分别保管 AES-GCM 和 HMAC 密钥。每次写入使用新 IV，AAD 包含记录类型、记录 ID 和版本。备份配置排除云备份和设备迁移。Android Keystore 实测见下。

## 验证与交接

- [ ] **T02-A1** 200 条入口的本机 SQLite 3.45.1 查询计划为 `SCAN e USING INDEX entries_order`、`SEARCH p USING INDEX sqlite_autoindex_profiles_1 (id=?)`。Android 测试覆盖两次启动和删除模板后重启。
- [ ] **T02-A2** 本机 SQLite 验证没有指定 mode 的 INSERT 得到 FULL，并拒绝删除仍有引用的 Profile。Android 测试覆盖重复 URL、独立 Profile 和模式、外键以及单卡删除。
- [ ] **T02-A3** Android 测试覆盖 DELETING 恢复、密文单字节篡改、密钥丢失和超过 CursorWindow 大小的节点读取。实际浏览器目录清理通过 T05 和 T07 验证。
- [ ] **T02-A4** Android 测试覆盖标签冷启动、订阅修订号保护、活动节点保留为手动快照和迟到 selectionId。失效标签只影响 FULL 的编译行为由 T03 验证。
- [ ] 运行 `./gradlew :app:testDebugUnitTest :app:assembleDebug` 及 `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.aibrowser.store.LibraryStoreTest`，补齐真机或模拟器结果。

使用本机缓存 Kotlin 2.2.21 和 SDK 37.2 的 android.jar 单独编译了生产存储源码、JVM 测试和 instrumentation 源码。JUnit 4.13.2 的 `StoreValidationTest` 通过 3 项，覆盖 Unicode 名称、有效 HTTP／HTTPS URL 和危险 URL 拒绝。完整 Gradle 构建、合并 Manifest 与 Android instrumentation 结果由集成核验补齐。
