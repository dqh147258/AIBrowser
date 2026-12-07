# 0.1.0 模拟器交付记录

2026-12-07。用户选择由 Codex 完成模拟器验证，后续由用户在真机上登录测试。首版产物是使用本地测试签名、不可调试的 QA APK；两个文件针对不同 CPU，每台设备安装对应的一个文件。

| 文件 | SHA-256 |
|---|---|
| `AIBrowser-0.1.0-arm64-v8a.apk` | 8135488945688525f1914c4ccdaa10caec3ac16e5b6f4608afee5db1133309fa |
| `AIBrowser-0.1.0-x86_64.apk` | d021e30b59780d968dd4978f9cebf4880d5f5349ecf2d31ca0d9155feb05a5db |

## 实验结果

- 两包分别验证了签名、单一目标 ABI、16 KiB 对齐、嵌入的资源/许可证以及 Gecko 三处 URI 日志的窄范围修订。JVM 全部 11 项通过，其中包括固定 Xray 26.10.31 的原生夹具。lintDebug 为 0 个错误和 23 个警告。配置导入范围和复杂出站限制见[兼容矩阵](../../doc/task/2026-12-07-ai-browser/tasks/T03-import/compatibility.md)。
- API 36 x86_64 全部 14 项 instrumented tests 通过。真实 Gecko 访问同一测试域名时，第二个 Profile 读不到第一个的 HttpOnly Cookie、localStorage、IndexedDB、Service Worker 注册或 CacheStorage；换回第一个 Profile 的 RULES 入口后五类数据均恢复。Home 退后台后两端暂停，返回产生新网络 epoch；同一网页 UUID/PID 和 DOM 状态保留，没有重复请求主文档。还覆盖真实 Binder 双核、大小配置、认证、跨模式凭据拒绝、数据库和订阅流程。[浏览器测试](../../app/src/androidTest/java/app/aibrowser/integration/BrowserFlowTest.kt) · [T05 证据](../../doc/task/2026-12-07-ai-browser/tasks/T05-browser/TODO.md)
- API 33 安装并比对**最终 x86_64 文件**的 SHA-256。正常启动恢复所选节点，两端就绪。打开 FULL 与 RULES 的卡片均一次成功。FULL 阶段网关记录 47 个到测试节点的 SYN，受控直连目标 0 个 SYN、0 个 UDP；在 RULES 的私网直连用例，同一目标收到 12 个 SYN。无保护对照收到 1 个 SYN、1 个 UDP。文档、iframe、fetch、字节范围请求、SSE 和 WebSocket 回执从预计出口到达。区分规则允许的核心直连与浏览器自身套接字；网关计数只代表本轮受控目标。[两种模式的结果](shipped-api33/summary.json) · [FULL 抓包计数](shipped-api33/full-wire.json) · [RULES 抓包计数](shipped-api33/rules-wire.json)
- 最终包 Service Worker 用例单独复跑成功，在受控可信上下文观察到注册、worker 发出的请求和 WS 回执均经 A 节点；直连目标 TCP/UDP 均为零。第一次批量运行时 UI 脚本在长网格末行误点悬浮按钮，已修正定位并保存两次记录。[单独复验](shipped-api33-sw/summary.json) · [抓包计数](shipped-api33-sw/local-wire.json)
- 上一版 QA 在同一网络设置下访问两个内置站点的公开入口，实际与 chatgpt.com、gemini.google.com 的 443 端口经指定节点交换了 TLS 数据；没有登录个人账号。切断上游时既有 WS 关闭；恢复后幂等 GET 可由引擎重新发送。自签 TLS/WSS 夹具被拒绝。[站点及断线上游的运行记录](NETWORK.md) · [带时间的请求](api33-upstream-cut/traffic.jsonl)
- 量产形态的初始试验验证应用进程在加载引擎前阻止 AF_INET/AF_INET6 socket、允许 AF_UNIX；最终产品额外验证本地 SOCKS 挑战、独立认证、策略摘要和进程身份。API 36 核对了已安装的进程角色、缺少/损坏/不生效配置时的阻塞、以及 WebRTC 开关的正反对照。[原型实验](../../spike/DECISION.md)
- 首页实际截图覆盖 360dp 明色、暗色、200% 字号及大屏；长列表使用稳定入口 ID，配置状态按 FULL/RULES 独立显示。[截图和界面标签](ui)

## 仍需现场确认的边界

真机型号/内核、移动网络、OEM 的系统网络委托差异、真实 GPT/Gemini 认证和聊天均未用个人账号实测。设备上观察到加密 DNS 流量，无法把全部 DoT/DoH 请求归因到某个进程或域名，不能给出所有设备零 DNS 泄漏结论。浏览器 WebRTC 已关闭，依赖它的实时通话可能不可用。成功的公网 WSS/完整双栈路径、系统文件选择/上传、全部 OAuth 分支以及整组长期性能/无障碍指标尚未完整验收。系统文件选择器的自动化方案涉及向共享 Downloads 放入夹具，自动审批拒绝了该组合操作；文本导入、同一解析器的输入样例和其他已授权模拟器验证已完成。手机试用可参考[安装说明](../../README.md)。
