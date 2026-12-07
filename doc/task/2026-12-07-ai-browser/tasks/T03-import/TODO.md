# T03 执行清单

实施使用 v2rayNG 2.3.15、Xray 26.10.31 a4a3dff、Gson 2.14.0 和 202612062204 geo。参见[兼容矩阵](compatibility.md)、[实施方案](PLAN.md)和[上游归属](../../../../../licenses/v2rayNG-SOURCES.md)。

## 实现

- [x] 复用固定版本的格式解析器、ProfileItem、DTO 与出站生成器；独立处理组和链的源记录身份及依赖。
- [x] 粘贴、SAF、离线二维码和订阅正文共享有界 UTF-8 解析。逐行和数组给出坏项位置，自定义 JSON 单项与数组中单项均保留原始文本。
- [x] 实现事务导入与手动刷新。单对象订阅保留 ID 和失效的 FULL 标签，数组、多节点和更换 URL 分开处理。传输与首次/重定向授权接在主界面与 SubscriptionDownload。
- [x] 编译 FULL 时验证所选出站、嵌套传输、TLS 和 dialerProxy 依赖；RULES 保留自定义规则顺序或采用 WHITE。两端独立编译、独立失败。
- [x] 三个资源在 Gradle preBuild 核验散列；许可证通过 assets/licenses 随包。地理数据库位于 assets 根。固定核心的 filesystem.OpenAsset 先调用 os.Stat，T04 须将随包资产原子提取至应用私有目录并核验，作为 InitCoreEnv 的真实数据目录。

## 验收

- [x] T03-A1。11 个分享/文件样例 × 两种模式，实际固定核心加载 22 份 JSON。另有 V2rayN 组/链、明文/Base64、订阅 URL、数组、坏行与原文保真回归，详见兼容矩阵。
- [x] T03-A2。同源自定义配置双进程双端口，FULL 所有测试 CONNECT 均交 SOCKS 上游；RULES 分别直连、代理、阻断。TLS 及口令判定、原始域名由本机受控夹具观察。
- [ ] T03-A3。空文件、损坏输入、前后字节上限、条数上限及混合项通过单测。独立 JBR JVM（256 MiB 堆）实测 10,000 个节点，228,894 字节、290 ms，堆池峰值之和 20,048,816 字节；8,388,608 字节边界样例 157 ms，堆池峰值之和 73,529,728 字节。两次均 0 个导入错误。该指标包括输入缓冲和 JVM 基线，Android 设备峰值待测。旧 revision、活动快照、所选标签失效与 schema 迁移见 LibraryStoreTest；新增两项仪器测试已编译，由 T07 统一在设备上执行。
- [x] T03-A4。普通节点验证整份有序 WHITE、缺省代理、私网直连；同版核心 RoutingService.TestRoute 注入 UDP/443、Google TCP、中国域名 TCP 分别匹配 block/proxy/direct。自定义配置覆盖及两个单端失败的回归通过。
- [x] 2026-12-07 实际执行 `AIBROWSER_XRAY=/private/tmp/aibrowser-t03-test/xray ./gradlew :app:testDebugUnitTest --tests 'app.aibrowser.proxy.config.*' :app:compileDebugAndroidTestKotlin`，8 个测试通过、0 跳过，三份资产散列通过。宏变量应指向测试宿主平台的 Xray 26.10.31 同提交可执行文件。

跨来源动态成员、健康探针策略组、不可证明的复杂传输和多入站标签不等价时报告字段路径。此项保留原始输入，详细行为及未测范围列于兼容矩阵。版本更新时重新核对上游 Fmt、真实核心配置、资源散列和数据面实测。
