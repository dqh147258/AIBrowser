# T04 执行清单

[实施方案与验收定义](PLAN.md) · [共享契约](../../CONTRACT.md) · r2

## 实现

- [x] 两个私有 bound Service 分别在 :fullCore 和 :rulesCore 中运行固定版 libv2ray。主进程聚合界面可见性，使用 500 ms 合并旋转和页面交接，处理 Binder 死亡和暂停。
- [x] 两端分别编译和启动。按 selectionId 与 epoch 拒绝迟到结果，端口占用时最多再尝试三次。各代生成随机 SOCKS 凭据及 TLS 证书，对端经私有 Binder 返回公钥指纹，桥验证 TLS 和密码认证后才允许发送 CONNECT。首个可用端提交节点，单端故障仅撤销所属端。
- [x] Unix listener 绑定 nonce、selectionId、mode 和 epoch，需要匹配的浏览器进程凭据。初始仅响应私有 HTTP 探针，真实转发另须通过 T05 验证器。相同 lease 可在新 epoch 恢复，旧监听及流会先关闭。工程上限为 64 流、每方向 16 KiB 缓冲、10 s 握手超时。
- [x] 默认网络变化或最后一个界面离开会撤销网络授权；切节点保留网页实例；显式结束或进程死亡撤销 nonce，等验证器确认旧进程及存储锁结束再允许下一实例。未注册的新实例 15 s 后进入退出检查。
- [x] 固定版 Xray 会先用文件系统 stat 检查 geo 文件。需要 geo 的核心配置启动前，把随包验证的公开数据按散列原子安装到应用私有 no-backup 目录，并处理进程间写入互斥。
- [x] 通过只读可靠 PFD 传输，严格校验 UTF-8、JSON、声明长度和 EOF。发送端的读描述符副本保留至核心检查写端成功状态，防止提前关闭吞掉状态并把正常 EOF 判成死亡。配置不落盘。

## 验证与交接

- [ ] T04-A1　已用普通 SOCKS 分享链接在两进程同时启动两个真实且互异的 TLS/SOCKS 端口，分别验证本代密码，拒绝另一端密码与错误公钥指纹。冷启动 UI、无凭据、外部设备连接和两个真实出站策略仍需完整取证。
- [ ] T04-A2　已验证停止 RULES 后 FULL 继续认证。双向 WSS 保持、故障时旧流关闭、快速 A→B→C、端口冲突重试及假监听未收到目标或凭据仍需取证。
- [ ] T04-A3　已在同 UID 仪器进程验证文件型 Unix SOCKS 探针和撤销，关闭监听会中断正在握手的 socket 并删除路径。64/65 流、慢接收方、半关闭、后台与进程重启、FD/RSS/电耗未测。
- [ ] T04-A4　已通过真实 AIDL 启动 1 MiB + 37 B 和恰好 16 MiB 的合法配置，拒绝 16 MiB + 1 B 声明、短读、额外字节、无效 UTF-8 和末尾非法 JSON。读进程中途死亡、峰值以及其他端并行流的持续性仍需取证。
- [x] 已回填命令、散列、实测结果和待核验条款。

2026-12-07，Android API 36 x86_64，emulator-5586。libv2ray v26.10.31，AAR SHA-256 为 2efdf731b1ed624eb1cb0d5a4d0aa95c0672e89f9702226d1ba2dc90308630b6，Xray 源提交 a4a3dff5b20c。对应运行的 debug APK SHA-256 为 b0692463de58de27e5cb74ba3dbbe08b33d7ea5271af5143e57a0ef263ac5124，测试 APK SHA-256 为 c0e7bdb4fc9f278a5afe5101cd4e0444c376129009e3a90f9916035e3422cb8b。运行时 3 项及数据库 4 项合计通过 7 项，耗时 8.425 s。

```sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb -s emulator-5586 shell am instrument -w \
  -e class app.aibrowser.proxy.runtime.ProxyRuntimeTest,app.aibrowser.store.LibraryStoreTest \
  app.aibrowser.test/androidx.test.runner.AndroidJUnitRunner
```

浏览器联调由 T05 提供进程识别和门控证据。浏览器通过明确组件绑定 BrowserCoordinatorService，在 CHECKING 时由 Gecko 经 Unix SOCKS 请求 `http://self-check.aibrowser.invalid/probe`，取页面 title 中的随机值，与策略摘要一同交给 `confirmFence`。探针通过前桥只允许这条本地请求。真机 Gecko 流量与账号验收见 [T01](../T01-feasibility/TODO.md)、[T05](../T05-browser/TODO.md) 和 [T07](../T07-integration/TODO.md)。

同一设备 11:49 的复测使用 debug APK 369865b7ce44d63d2ddc64455d6659e2bfe8862b974764ceefcbcef13be312be 和测试 APK 3f0684a4f89a51e0a53f0090527b035803ad295bd963088fc697a7221a731329。普通 SOCKS 节点双端启动与三项运行时测试均通过。浏览器端到端测试已通过双端就绪和第一个 Profile 对本地上游的真实请求，换 Profile 时碰到尚存的 Gecko CrashHelper，交由 T05 处理退出屏障。
