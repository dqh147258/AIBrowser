# T03 配置兼容性

参照 v2rayNG 2.3.15 的 AngConfigManager、Fmt 与 CoreOutboundBuilder。逐项断言和最小脱敏输入见 `app/src/test/java/app/aibrowser/proxy/config/ConfigTest.kt`，实核夹具为同目录的 `ConfigCoreTest.kt` 和 `core-fixture.mjs`。来源和散列见 [来源清单](../../../../../licenses/v2rayNG-SOURCES.md)。

| 输入 | 导入与激活 |
|---|---|
| VMess Base64 QR JSON / VMess 标准 URI | 上游 VmessFmt 的两条分支；QR WS/TLS 样例双端实核加载。 |
| SS SIP002、旧式整体 Base64 | 保留上游密码和加密方式、HTTP obfs 分支。两种样例双端实核加载。 |
| socks://、socks4://、socks5:// | 复用 SocksFmt，它将三种输入均转换到同一个 Xray SOCKS 客户端。实测 SOCKS4/SOCKS5 分享前缀加载与 SOCKS5 对端传输。 |
| VLESS / Trojan | 保留上游 transport、TLS/REALITY、SNI 等字段。测试 VLESS WS/TLS、Trojan gRPC/TLS。 |
| hysteria2://、hy2:// | 上游产生 hysteria 协议、version 2。测试 hy2 双端加载。 |
| wireguard:// / WireGuard conf | 配置保存原文，用户态 WireGuard；支持括号 IPv6 端点，实核加载两个样例。与上游相同，conf 读取一个 peer，多个 peer 需使用 JSON。 |
| v2rayn:// | 使用固定 DTO 的 ConfigType 映射，包括 HTTP。明确 ChildItems 的链按上游反序建立 dialerProxy；FULL 只可选择整条链。组保留成员及选择标签，FULL 可选单一成员。上游策略组的健康探针会产生独立流量，RULES 返回 UNSUPPORTED_ROUTE。引用缺失、重复 id 冲突、依赖其他来源且无法固定成员的组/链保存原文并报告依赖字段。 |
| http(s):// 与 hysteria:// | AngConfigManager 未注册独立 HTTP 节点分享或 Hysteria v1 分享解析；HTTP 节点经 v2rayN 的 type 10 或自定义 JSON。HTTPS URL 进入订阅确认，HTTP 限私网地址或 localhost。 |
| 自定义 JSON 对象或数组 | 严格读取原始 JSON，逐项报告索引；保持原出站顺序、显式规则顺序及缺省。FULL 选唯一或指定的代理标签后证明 dialerProxy 链，输出只包含所选出站依赖，不保留路由规则、balancer 或健康探针，网页域名交给上游解析。自定义复杂配置在两个端上独立校验。 |
| 明文 / Base64 批量、订阅正文、混合无效行 | 第 1 行起编号；有效记录按输入原序一次提交，语义指纹交存储层 HMAC；全部损坏和超过 8 MiB/10,000 条的输入不会覆盖列表。SAF 流最多读取上限加一个字节；额外限制 JSON 深度 64、总元素 350,000，组成员快照总放大上限 8 MiB。 |

## 路由和实核证据

普通节点使用 AsIs，WHITE 按资产原序首条匹配。默认代理出站在 outbounds[0]。有效规则 JSON 在 [WhiteRouting.kt](../../../../../app/src/main/java/app/aibrowser/proxy/config/WhiteRouting.kt)，测试逐字段与原资产比对。自定义 JSON 不注入 WHITE，输出日志统一关闭。FULL 的可达图允许已声明固定节点的普通代理和只服务节点传输的 freedom 依赖，不保留任意 fallback。没有可证明的候选时返回 NO_PROXY_EGRESS。

在含 `AIBROWSER_XRAY` 的宿主环境运行 `./gradlew :app:testDebugUnitTest --tests '*Config*'`。Xray 按 `version` 检查到 a4a3dff。集成夹具临时生成测试证书和端口，使用 22 份协议配置执行 `xray run -test`，再同时启动 FULL 与 RULES。它验证口令错误被拒、三个自定义路由、未命中 WHITE 的缺省代理、Google 代理、私网直连，观察 SOCKS 上游接收的原始域名。最后在仅用于测试的第三个本地 core 中调用 RoutingService.TestRoute，证明 UDP/443 block、Google TCP proxy、中国域名 TCP direct。Android APK 不包含该诊断接口或测试证书。

未覆盖所有 transport/TLS 参数的实际远端握手。跨来源动态组、需要观测器的策略、自定义全局 transport、无法映射的多入站标签、不可证明的 FULL DNS/插件会按字段拒绝；用户仍可恢复原配置。真实订阅服务的跨域授权、Android 进程生命周期和数据库事务由接入层及 T02/T04/T07 的验收记录描述。

同一订阅连续返回单个自定义 JSON 对象时，文档身份由该订阅和已记录的响应形状共同确定。修改出站标签保留节点 ID、活动引用和用户选择，失效标签报告 FULL_OUTBOUND_TAG_INVALID，FULL 阻止启用，RULES 按新文档独立启用。订阅 URL 变化、数组或多条输入继续使用同来源语义指纹。SQLite schema v2 增加 singleton_document，v1 原记录迁移默认 0，下次成功刷新后才有可信来源形状。
