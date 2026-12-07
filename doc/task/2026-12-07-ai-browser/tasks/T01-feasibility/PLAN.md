# T01 单 APK 浏览器网络边界与登录原型

r2 · [总计划](../../PLAN.md) · [需求原文](../../USER-REQUIREMENTS.md) · [共享数据与接口](../../CONTRACT.md) · [执行清单](TODO.md)

## 输入与开工条件

R2–R4、Q1/Q2。需要官方 AAR、SDK、可抓包网络与原厂真机；只有证实须修改引擎时才需 Gecko 源构建环境。

## 独占写入范围与交接产物

spike/（独立 Gradle 工程、可选的最小 Gecko 补丁、两个本地受控代理、测试页及实验记录）。交付 spike/DECISION.md、源版本、构建步骤、进程/权限图和脱敏证据给 T04/T05/T07。原型不引入产品工程的运行依赖。 包路径简写均相对 `app/src/main/java/app/aibrowser/`，测试与 Gradle 文件按 Android 工程常规根目录。所有产物均待创建。

## 实施顺序

1. 直接集成总计划锁定的 Mozilla 稳定 AAR，复算 SHA-256、记录 source/build ID、合并清单和 ABI。以相同工件构建非 debuggable 的 qa 与 release。先在 Application.attachBaseContext 按进程角色安装网络门控，登记 browser、socket、content、GPU、media 等进程启动入口和能力；只有发行包无法满足已定位的功能/启动门控，才从匹配修订制作最小补丁，附官方包失败记录及补丁前后对照。任何网页加载均在门控成功之后。

2. 首选原型在宿主 Application.attachBaseContext 的浏览器分支、以及 Gecko 子服务/原生入口创建引擎前安装继承式内核过滤；现存线程用 seccomp filter + TSYNC，检查返回值并探测每种进程。只允许必要的本机 IPC socket 域，拒绝直接建 IPv4/IPv6、原始/分组网络及可替代的异步建网通路；检查传入/继承的描述符，不将可任意对外连接的 FD 交给浏览器。Android 派生的新子服务重新门控。安装或验证失败即关闭该浏览器实例，设备上不尝试无过滤启动。构建表列 ABI、架构特有 syscall 和 Android 系统已有过滤组合。 先用短命自检进程在原厂未 root 的量产系统验证 seccomp TSYNC 准入、no_new_privs、系统过滤叠加和线程同步；IPv4/IPv6 的 stream/dgram 四种自检需得到可预期的权限错误。设备 SIGSYS 只使本次原型失败。已有系统隔离的 Gecko 子服务需分别验证有效权限与继承 FD，不为验证去读其不可访问的 Profile 目录。

3. 优先测试发行版固定 Gecko 的内建 Unix SOCKS（nsSOCKSSocketProvider 对 file: 路径建 AF_LOCAL）：桥在私有短目录为当前 lease 创建唯一 socket，参数随 GeckoRuntimeSettings.Builder.configFilePath 的显式私有配置装入。应用内置配置不可从 URL/下载覆盖。桥只接合规身份的当前运行时，连接上游高位回环 SOCKS 口，浏览器不能开放任何 IP socket。若该版本过早创建 IP socket、首选配置在 release 不生效或 Gecko socket 进程无法访问私有路径，在 spike 内用契约所述 PFD 变体作局部适配，独立记录代价与验收；两个方案都失败即停止下游。

4. 强制 SOCKS5 remote DNS / 无 proxy bypass；排除 NoProxyForLocal、PAC/WPAD、localhost 自动例外和 direct failover。源码核对并关闭 WebRTC、HTTP/3、WebTransport UDP、预解析与网络预测、引擎更新/遥测/推送/外置下载；核查 Android resolver、DoH、Intent、系统下载和媒体委托。seccomp 无法约束受托给系统的请求，另列每个委托的调用点、禁止/接管方式与测试。使用不可缓存随机域名和本机/局域网/IPv6 反例。页面跳转、弹窗和 IdP 重定向仍在当前受限会话。 参考源码中可查 network.proxy.failover_direct、network.proxy.socks5_remote_dns、network.http.http3.enable、media.peerconnection.enabled；在目标构建核验值、有效作用域及 localhost 的反例。Android getaddrinfo、DnsResolver 各加独立的正/负对照。 核验发行包实际偏好与行为；去除引擎连通性检测、门户探测及非必要系统语音/定位委托。记录冷启动、空闲十分钟和脚本导航的全部目的地，区分浏览来源、核心和系统自身。

5. 以两个物理目录分别启动、关闭、重启 Gecko，记录实际目录、全进程终止屏障、Service Worker 与跨 Profile 可见性。使用测试账号尝试 chatgpt.com 和 gemini.google.com 的实际登录、重启、发送文字和流式响应。供应方拒绝内嵌登录时记录拒绝页面、设备和方式；不得伪装成外部浏览器或把登录移交到绕过代理的浏览器。获得可验实现前标该站点阻塞。

6. 用受控局域网网关/模拟器宿主双栈抓包及目的端、代理、DNS、STUN 服务日志交叉归因。未限制的对照客户端必须命中测试端点。区分 Android 自有后台流量与浏览器后代、core 节点握手与目标域名。在 T01-A1～A5 给出逐项结果并满足必需的数据面条件后签发仿真/真机支持矩阵，未证明的运行组合拒绝打开页面；涉及产品能力不足交给调度者。

## 验收

- **T01-A1**　在无调试权限的 release APK 上执行受控 HTTPS fetch、WSS、媒体段与 SW fetch。每个远程响应能关联对应代理流与出口（允许 HTTP/2 复用）；关闭该模式后新请求失败且旧流终止。保留 manifest、APK 散列、进程角色图及三方时间线。

- **T01-A2**　同页测试裸 IPv4/IPv6 TCP、UDP、STUN、QUIC、mDNS、localhost、预解析以及系统委托。过滤后各浏览进程的本地负向探针都被拒，随机目标 DNS 在设备抓包和可归因的系统解析日志均无条目。DNS 为用户接受的单列例外，无法观察某项即记录未验证。将节点域名引导 DNS 单独记账。 网站 DNS 独立报告：若真实系统委托仍可解析，说明实际触发条件和域名可见方，应用 DNS 例外只限 DNS；额外 JNI 探针命中不等于实际网页必然触发。

- **T01-A3**　撤销当前模式授权、单独停止无关核心、冷启子进程及切网，分别发请求。旧授权终止、无关端故障不打断当前 WSS，切网后须重获当前模式授权；保持 20 次记录无残留流增长。

- **T01-A4**　两个真实站点各完成计划内登录路径，两个 Profile 重启后账号正确，抓包覆盖授权域和重定向；任一站点认证不可行单独标红，不能凭首页截图通过。

- **T01-A5**　发行形态依次注入缺文件、损坏 YAML、合法文件含无效偏好/错误代理路径三例。启动前预检语法与策略摘要，启动后在任何远程页面及桥授权前读取关键有效偏好（可先用本地可信诊断通道）并用仅限本地探针验证当前 SOCKS 路径、DNS 与网络门控；缺少有效读回能力需给出等效行为验证或记录官方包缺口。三例均应停在本地阻塞页，零远端流量。以正常配置作正对照。QA 使用仅测试构建的注入器；生产 APK 通过首次正常启动和受控端口失效的黑盒路径复验，禁止保留可外部触发的配置覆盖或调试后门。

## 检查、失败与恢复

在 spike/ 创建 qa 与 release 构建类型后执行 `./gradlew :app:assembleQa :app:assembleRelease`。qa 从 release 继承优化、配置与进程边界，只增加进程内自检和只在 QA 测试可用的故障夹具。adb 安装对应 APK 并按 T01-A1～A5 记录两者散列及测试矩阵；发布构建可通过同版离线故障资源构造负向变体，另在最终无注入的 APK 做关键黑盒复验。debug 测试辅助开发。T01 无法证明关键数据面则暂停相应下游；站点登录和允许的 DNS 例外独立报告。
