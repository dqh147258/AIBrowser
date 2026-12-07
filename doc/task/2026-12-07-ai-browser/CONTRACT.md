# 跨任务契约 · r2

由总调度者维护。T02 将下列 Kotlin 类型落在 `app/src/main/java/app/aibrowser/model/Models.kt`。其他任务直接引用。以下路径均相对仓库根，类名和包名均为拟新增。上游 DTO 的 ProfileItem 表示网络节点，禁止用其作为账号 Profile 的持久标识。

## 本地数据

| 记录 | 字段与约束 |
|---|---|
| AccountProfile | id: String（随机 UUID，不重用），name: String（去首尾空白，1–80 个 Unicode 码点），storageKey: String（由实现生成的 UUID，唯一、不可编辑），state: ProfileState = ACTIVE 或 DELETING |
| AppEntry | id: String（UUID），title: String（同上），url: String（绝对 http/https URL，必须有 host，禁止 userinfo、控制字符），profileId: String（非空外键），mode: RouteMode = FULL，sortOrder: Long（从 0 递增，按 sortOrder、id 稳定排序）。网址与 Profile 均可重复 |
| ProxyNode | id: String（UUID），sourceId: String?（手动时 null），label: String，upstreamType: Int（固定版 EConfigType），payload: ByteArray（Keystore AES-GCM 密文，含版本、随机 IV 及 tag），fullOutboundTag: String?（null 表示尚未指定；显式选择保留原始大小写，与节点同事务保存），fingerprint: ByteArray（私有安装密钥 HMAC 规范化语义内容，用于同来源刷新匹配）。原始秘密只给核心与配置编辑器 |
| Subscription | id: String（UUID），label: String，source: ByteArray（加密 URL），lastSuccessMs: Long?（epoch ms），修订号 rev: Long 从 1 递增。多条相同端点按同来源同规范内容去重；同名不同凭据分别保留 |
| Settings | 单行 selectedNodeId: String?（上次至少有一个模式成功启用的节点），seedVersion: Int。新库 schema v1。初始 null，后台刷新、导入其他节点不改变选择。切换仅在当前目标第一次就绪时提交；两个模式均失败保留上次持久化值，本次留在失败页。 |
| Enums | RouteMode = FULL、RULES。模式属于入口。ProfileState = ACTIVE、DELETING。FULL 是新建入口和首启模板的默认值；持久化用稳定字符串，未知值报修复错误并禁止打开 |
| 导入结果 | ImportReport(inserted: Int, unchanged: Int, issues: List<ImportIssue>)；ImportIssue(row: Int?, code: String)，1 基记录序号，整体错误为 null；不给 UI 返回含密钥的输入片段 |

建议用 SQLiteOpenHelper、WAL、外键、私有数据库；附加数据库连接均开启外键。T02 创建 schema、seed 与事务入口。Profile 删除按 id 阻止有引用的删除，移除入口只删入口；清空 Profile 须展示受影响的入口，用户确认后执行。T05 删除或清理具体引擎目录。订阅移除活动节点时，保留选中记录为手动快照并提示；手动删除活动节点先停服务，再由用户选择新节点。密钥丢失时只标出需重新导入的配置，不清空浏览数据。Profile 数据、配置密文与密钥材料排除云备份和跨设备自动恢复，禁止日志记录 URL 查询、cookie、节点原文与凭据。

有效例：`Gemini · 工作 | https://gemini.google.com/ | P1 | FULL`、`Gemini · 工作规则 | https://gemini.google.com/ | P1 | RULES`、`Gemini · 个人 | 同址 | P2 | FULL`。实际 id 用 UUID。P1 前两项共享登录状态，网络连接不能共享；P2 看不到 P1 的站点数据。`javascript:...`、未知 Profile、空 host 均拒绝，已保存的入口保留。

## 端口、网页实例和连接授权

```kotlin
enum class RouteMode { FULL, RULES }
sealed interface ModeState {
    data object Idle : ModeState
    data object Starting : ModeState
    data object Paused : ModeState
    data class Ready(val epoch: String, val port: Int) : ModeState
    data class Blocked(val code: String) : ModeState
}
data class ProxyState(val targetNodeId: String?, val selectionId: String,
    val full: ModeState, val rules: ModeState)
data class BrowserLease(val nonce: String, val entryId: String,
    val profileId: String, val mode: RouteMode)
data class BrowserLaunch(val lease: BrowserLease, val socketPath: String,
    val storageKey: String, val startUrl: String)
```

协调器向本地 UI 暴露只读 StateFlow<ProxyState>；字符串标识非空。targetNodeId 为 null 时两端 Idle；selectionId 是本次目标选择的随机 ID，防止延迟回调覆盖新的选择。每一模式独立生成 epoch，只有 Ready 含已验证的 1–65535 回环端口，两端口同时存在时互异；重试一端不改变另一端 epoch。切换目标先使两旧授权失效，双端尝试启动同一新目标，首个 Ready 即允许对应入口并持久化选择。另一端显示 Starting 或具体 Blocked 原因；两端都失败时不静默复用旧节点。重复选择同一正在启用的目标合并；修复、重试某一模式只作用于该端。双端状态描述本地就绪，网站可达性单独显示。

**网页身份与网络授权。** 全局一个活跃网页实例，BrowserLaunch 是主进程原子读取入口与 Profile 后创建的不可变 Parcelable 快照。lease.nonce 绑定本次浏览实例（entryId、Profile、mode），独立于核心 epoch；socketPath 是应用私有短路径，storageKey 只用系统生成 UUID，startUrl 已按入口校验。桥维护内存中的授权 (nonce, selectionId, mode, epoch)，每条已接受连接、待握手及传输流都绑定此四元组。暂停时关闭入口 listener、全部登记流及待完成的任务，失效后到达的回调不得发送字节。保留页面时，可在旧流清理完后用同一路径重新监听，只给原实例及当前端的新 epoch 授权；暂停期间的请求失败，不排队重放。换 Profile/模式、显式结束或浏览器实例死亡时永久撤销 nonce，unlink 路径，等待旧实例及其关联子进程退出和目录锁释放后才开始下一实例。选择其他入口首版按新实例处理。可见性变化或换网络不会主动杀掉网页进程。系统真实回收时重新申请启动快照。

**调用与生命周期。** T04 生产 ProxyCoordinator.state、ensureStarted()、select(nodeId)、retry(mode)、acquire(entryId): BrowserLaunch、confirmFence(leaseNonce, policyDigest)、reportVisible(clientBinder, seq, visible)、end(leaseNonce)。acquire 要求当前模式 Ready，只交启动快照，桥初始仅允许本地自检。可信启动代码完成进程检查、配置校验和本地探针后调用 confirmFence，协调器复核调用实例、nonce、策略摘要及当前模式状态再开放转发。恢复时重新检查当前端 epoch 和原实例门控。IPC 用非导出显式 AIDL，主进程串行更新；浏览进程校验、页加载、SAF 回调由 T05 负责。首页与 BrowserActivity 各自上报可见性；主进程聚合存活客户端，序号去除乱序，Binder death 清登记。旋转/Activity 交接先合并一个短延迟（工程初值 500 ms）；最后一个界面确实不可见即暂停数据面，停止核心后状态 Paused。返回时尝试两端，当前端就绪且门控仍有效才解冻原页。系统选择器/验证器期间保存页面、待回传请求及原 lease 身份，恢复时重新校验；若身份变化丢弃迟到结果。切节点或网络切换先断旧流再启用新 epoch，同 Profile、同模式保留页面；已中断的上传、流式响应和非幂等请求由用户决定重试。无节点或主动结束时不自动重开页面。

**转发与端口所有权。** AF_UNIX 入口位于应用私有 0700 目录；校验路径字节长度（含 NUL）、已登记的实例和对端凭据，UID 配合进程生命周期绑定，不能单独证明同 UID 进程身份。桥只支持 SOCKS5 CONNECT（域名原样、IPv4/IPv6 字面量），拒绝 BIND、UDP ASSOCIATE。目标模式选择仅来自 BrowserLaunch。两个真实 TCP 入站只绑 127.0.0.1，由对应核心实际 bind 并经私有 IPC 确认，冲突最多重新选三次；每模式每代独立随机认证。为覆盖端口释放与死亡通知的时间差，桥到核心在真实端口上使用 TLS 包裹 SOCKS5：经已绑定的私有服务取得本代公钥指纹，先校验服务端身份，再交付 SOCKS 用户名、密码及 CONNECT。T04 先验证固定核心的 SOCKS 入站支持此 TLS 配置；若不可用，须给出同等的对端证明并复核，不能仅凭当前占用端口者应答就放行。浏览器只连接 Unix 桥；凭据和密钥只留桥/核心所需内存。产品面向应用内浏览，端口与状态可见，不提供局域网监听。网页禁直接 UDP/WebRTC；节点协议自身所需的外层 UDP 独立记账。

## 配置编译与跨进程交付

T03 提供 parseImport(input: ImportInput): ImportReport 和 compileMode(nodeId: String, mode: RouteMode, binding: ModeBinding): CompileResult。ImportInput 为 UTF-8 文本、SAF 文档或订阅正文。ModeBinding 包含本端 port: Int、user/secret: String 和本代 TLS 入站材料。CompileResult 为有效 UTF-8 JSON 字节，或带 code 和字段路径的失败。每个模式独立调用、独立失败。FULL 只允许经过所选代理的可证明出站图；多个候选由用户选择 fullOutboundTag。订阅刷新保留仍存在且有效的选择，标签失效只阻止 FULL，并保留 RULES 及原文；禁止默选另一个标签。RULES 对带显式路由的自定义 JSON 优先忠实保留匹配顺序、出站、默认行为和依赖；无法等价重映射入站标签则报告对应字段。自定义 JSON 未指定规则保留原生默认出站语义，普通分享/订阅节点使用下述内置预设。FULL 全程不应用该预设。

内置预设取 v2rayNG 2.3.15 的 RoutingType.WHITE，资源 custom_routing_white 的 SHA-256 为 ca2b9d02b2c1fdff704b54f3d557efd3fc3a289cfb77c53104877941006b0cd0。按源数组原序首次匹配：阻断 UDP/443 → Google 代理 → 私有 IP、私有域名直连 → 中国公共 DNS IP、域名直连 → 中国 IP、域名直连；其余默认代理。域名/IP 的实际查表由固定版 Xray 的 domainStrategy 与生成规则决定，T03 导出有效 JSON 固化黄金样例。geo 数据随包分发，采用 Loyalsoldier/v2ray-rules-dat 标签 202612062204；geoip.dat SHA-256 为 00e3003d790c8e28cc5a177d296226dc0f630c296382abd00e6222064ecdc5a0，geosite.dat 为 74b9bfa22098c8a248e20870cf7f2a720d30e6fb778a93a9dfeb57ddd2b2c450。T03 在构建阶段重算并比对三份文件，缺少所选规则依赖时仅阻止受影响的模式。规则说明展示“v2rayNG WHITE 2.3.15／geo 202612062204”。[上游规则](https://github.com/2dust/v2rayNG/blob/57907cf354d9769200ed4717b4430d605abe0952/V2rayNG/app/src/main/assets/custom_routing_white) · [geo 发行记录](https://github.com/Loyalsoldier/v2ray-rules-dat/releases/tag/202612062204)

T04 用 AIDL startMode(selectionId, mode, epoch, length, readFd) 把已编译的单端配置送给该核心；Binder 只传少量元数据及只读 ParcelFileDescriptor。写端通过有背压的 pipe 在 IO 线程分块写入 UTF-8 字节（先交读端，避免写满后死锁）；接收方按字节长度、EOF 和合法 JSON 完整读取后才能启核。编译输出工程上限每端 16 MiB，区别于 8 MiB 导入限制，超限返回 CONFIG_TOO_LARGE。对端死亡、短读、超长或取消均关闭双方 FD，当前模式报错或丢弃旧代结果，不在磁盘落明文、不把 JSON 塞入 Bundle。起核 Material 与节点秘密须从日志、诊断中剔除。[Binder 限制](https://developer.android.com/reference/android/os/TransactionTooLargeException)

## 故障与验证

UI 可处理 NO_NODE、INVALID_INPUT、IMPORT_LIMIT、CONFIG_TOO_LARGE、CONFIG_TRANSFER_FAILED、KEY_UNAVAILABLE、NO_PROXY_EGRESS、UNSUPPORTED_ROUTE、PORT_BUSY、CORE_FAILED、FENCE_UNAVAILABLE、STALE_LEASE、PROFILE_BUSY、SITE_LOGIN_REFUSED。模式错误随模式发布；浏览器门控失败时禁止一切远程页面并保留本地管理界面。T01 确认官方 Gecko 发行包的实际配置与启动路径。若文件型 SOCKS 在该版本确实不可用，可评估 openStream(lease): ParcelFileDescriptor 返回已连接 Unix socketpair 的局部引擎适配；须更新此契约并重新验证撤销和 poll 行为。
