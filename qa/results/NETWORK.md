# 产品网络验证记录

测试日期为 2026-12-07。设备是 x86_64、Android 13 API 33 的只读 SDK AVD，指纹 `google/sdk_gphone64_x86_64/emu64x:13/TE1A.220922.010/9219351:userdebug/dev-keys`。早期产品 QA 安装包 SHA-256 为 `bed939cc296ff507ee2522ba315f6956bfc0355e0151cd0819dfc046f7b02ed6`，dumpsys 的安装标志没有 DEBUGGABLE。夹具通过正常桌面入口、导入表单、Profile 与模式选择和卡片开启产品浏览器。

| 早期 QA 实测 | 观察 |
|---|---|
| FULL 正向 | 经真实 Gecko、应用桥、Xray 和所选上游，页面、子帧、JS fetch、Range 请求、SSE 消息以及 WebSocket 文本帧都有关联回执。页面观察到 RTCPeerConnection 未暴露 |
| 服务工作线程 | 新随机子域名 `<nonce>.localhost` 经 FULL 的 Unix SOCKS 和 Xray 到达上游。Service Worker 脚本与运行中的 worker 主动 fetch 都出现在同一代理端点 |
| 上游失效 | 编号轮询及 WS 在受控上游运行；关闭节点、强制中止旧通道，节点关闭期间私有直连哨兵无连接，恢复后新轮询抵达。该用例没有模拟设备换网 |
| 目的地归因 | 一次 FULL 网关抓包出现 45 个指向已选节点 A 的 SYN、0 个直达私有测试目标的 SYN 和 0 个哨兵 UDP。无保护 guest shell 对照实际抵达该目标，记录 1 SYN 和 1 UDP。TLS/WSS 拒绝自签证书的两次握手在 A 被捕获 |
| 真实公网站点 | 仅开放用户指定的两个 443 域名。ChatGPT 一条 TLS 流收到 2,257,612 字节，Gemini 两条收到 8,877 与 163,967 字节。无认证或消息发送。两站依赖的其他主机在此夹具中未开放 |
| 未归因 DNS | 上游收到合成域名，FULL 的上述网关窗口无明文 DNS，但全 AVD 有 38 个 TCP/853 报文。无法判定这些查询的域名或发起进程 |
| 已复现故障 | 早期 APK 的普通 SOCKS 分享节点 FULL 已就绪，内置 WHITE 的 RULES 报核心启动失败。正常 BACK 后同一 Profile 的下一入口反复返回 PROFILE_BUSY，冷启动可恢复。该记录用于对照后续修复 |

[正常页面与真实站点](api33-qa-03/) · [网关对照](api33-wire/) · [切断与恢复](api33-upstream-cut/) · [最初故障记录](api33-qa-01/) · [宿主 TLS/WSS 正对照](host-control/)
