# 0.1.6 账号代理验收

## 实际操作

在 Android 13 模拟器的 0.1.5 里建立两个测试节点，选择 QA-Tokyo 为默认，然后以同一签名升级到 0.1.6。原有两个账号均显示跟随默认。将 Gemini 固定到 QA-Frankfurt 后重新冷启动，打开 Gemini，浏览器菜单显示 QA-Frankfurt。关闭后，代理管理显示 QA-Tokyo 为全局默认且正在运行，两种模式均就绪。UI 检查使用合成节点；菜单截图用于核实会话元数据。出口验证见下节。

[账号选择器](picker.png) · [账号列表](profiles.png) · [首页](launcher.png) · [浏览菜单](menu.png)

在最终签名包中，先取消删除固定节点，随后重新选择替代节点并确认迁移。冷启动后固定账号已绑定到替代节点，另一个账号仍跟随原默认节点。[迁移界面](removal/rebind.png) · [操作记录](removal/actions.log)

## 真实引擎与存储

- 两个独立本地 SOCKS 测试上游接收同一个测试站点的流量。无默认节点时，固定 B 的账号先成功打开。设置默认 A 后依次以 A、固定 B、A 浏览，分别以 FULL、FULL、RULES 打开，每次控制文档都只抵达预期上游。打开固定账号不会写回默认节点。
- 对照 Cookie、localStorage、IndexedDB、Service Worker、CacheStorage 及可缓存 HTTP 响应，验证第二个 Profile 的隔离和回到第一个 Profile 后的数据恢复。随后令 B 拒绝连接，在观察到 B 收到请求后继续观察，默认 A 没有收到故障测试文档。
- 数据库升级保留账号和已有存储键。普通删除拒绝移除仍被绑定的节点；明确改绑与删除在同一事务提交。同名订阅节点替换后，旧固定绑定显示缺失，包括旧节点另作默认手动快照的情况。
- 13 项 JVM 测试、16 项 Android 设备测试通过，lint 为 0 个错误。两个单 ABI 包均验证了与上版相同签名及 16 KiB 对齐。RMX3708 已覆盖安装 ARM64 包并校验 SHA-256。双出口流量实验在模拟器完成。

[真实浏览会话用例](../../../app/src/androidTest/java/app/aibrowser/integration/BrowserFlowTest.kt) · [数据库回归](../../../app/src/androidTest/java/app/aibrowser/store/LibraryStoreTest.kt) · [设备测试结果](instrumentation.txt) · [安装包校验值](../../../artifacts/SHA256SUMS)
