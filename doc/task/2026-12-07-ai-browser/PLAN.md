# AIBrowser · Android 单 APK 实施计划

修订 r2，2026-12-07。Q3 为初次规划阶段的交付边界。用户随后授权实施，并指定在模拟器测试、由用户后续真机验证。调查时工作区为空，现已建立 Android 工程、安装包、原型和测试。下文保留 r2 的设计与验收定义。[需求原文、澄清与本次修订](USER-REQUIREMENTS.md) · [共享数据与接口](CONTRACT.md)

## 实施交付

应用已接入本地双代理、网页进程门控、Profile 物理目录、订阅更新与入口管理。上游的 Android geo 读取需要实际文件路径；T04 从已校验的随包资源原子提取至私有目录。实名账户登录留给真机实测。旧版普通 WHITE 启动错误及正常返回后一直占用 Profile 的情况已修复。短暂退出中的目录锁仍须释放后才允许新实例访问。

订阅返回单个自定义文档时，SQLite v2 用来源及响应形状保持其身份；所选出站标签失效时报告 FULL 错误，RULES 独立校验。官方 Gecko Java 包含三处带完整 URI 的日志，构建阶段有窄范围修订及随包的等效源码补丁。其他核心差异详见[上游兼容表](tasks/T03-import/compatibility.md)。产物与复验见[安装包](../../../artifacts/)及[最终模拟器交付记录](../../../qa/results/DELIVERY.md)。

## 打开应用后的体验

1. 首次启动显示 GPT 和 Gemini 两张卡。尚无节点时可以整理入口，点开站点则进入导入配置页。导入分享、批量配置、文件或订阅后，界面显示成功及失败记录；首次成功启用后记住选择。
2. 后续打开 App 即尝试启动已选节点的两个认证回环端口。各入口按所选模式独立开放。默认全代理端可用时，即使规则端出错也能浏览；反向同理。故障卡显示该端原因和重试操作，禁止跨模式回退。
3. 添加入口时填写网址、选择账号 Profile 和连接方式，默认全代理。同一网址可添加多次，Grok 等其他网站可自行加入。共用同一个 Profile 的入口共享持久登录；不同 Profile 的 Cookie、存储、缓存、授权分开。
4. **全代理**将网页请求从本机核心送往所选上游，普通国内或局域网例外也不能直出。**按规则分流**仍要求网页先进入第二个端口，由核心依规则代理、直连或阻断。主页、子资源、弹窗、重定向、WebSocket 和后台网页请求都归属于当前入口。规则可能让身份提供商与首页使用不同出口；用户可改用全代理入口重新登录。
5. 首版同一时间一个活跃浏览器。换 Profile/模式先结束旧实例。打开文件选择器、切到验证器、锁屏或切换网络时保留页面；后台暂停转发，返回并确认当前端口及门控后恢复。切节点、换网时旧上传或流式回答可能中断，保持登录和当前页面，非幂等操作不自动重发。Android 回收进程后按持久化数据重开。网页 WebRTC 与直接 UDP 关闭，实时通话可能不可用。

## 单包内的数据流

```text
主进程：Compose 首页 ／ 本地数据库 ／ 代理协调器、可信 SOCKS 桥
  ├─ 启动 :fullCore   127.0.0.1:P1 → 所选代理节点
  └─ 启动 :rulesCore  127.0.0.1:P2 → 按配置代理、直连或阻断

:browser 与 Gecko 子进程
  网页／弹窗／Service Worker
    → 当前入口唯一的私有 Unix socket
    → 可信桥按已授权的入口模式只连 P1 或 P2
```

两个 Xray 实例各有配置、凭据、路由和 DNS，避免把自定义配置的全局副作用混入全代理端。代价是双份运行时及可能重复驻留的 geo 数据，需测量双进程 PSS/RSS。两个端口都只绑数字回环；桥不接受网页指定“改用另一端口”。浏览器进程要在内核限制下无法自行创建 IP 网络通道。协议节点自身的物理拨号（例如 Hysteria2 发往代理服务器的 UDP）与网页自身发出的 UDP 在抓包中分别归因。

网站域名优先原样交给 SOCKS 和上游。Android 系统 resolver 的委托调用不受单纯的浏览器 IP socket 禁令覆盖。网站查询、上游节点域名引导、用户显式发起的首次订阅下载、Android 自有流量分别验证。规则端按 IP 匹配或直连时，核心也可能按配置解析目的域名。若有网站 DNS 例外，需列明触发条件、设备与可见的域名；该容许只适用于 DNS。普通系统权限下任意网页可触发的流量均属测试范围；设备被 root 后篡改内核或 APK 不在该模型中。

## 上游和设备调查

| 来源 | 已查证事实与实施影响 |
|---|---|
| v2rayNG 2.3.15，提交 57907cf354d9769200ed4717b4430d605abe0952 | AngConfigManager.importBatchConfig 会尝试解码、普通批量、自定义及订阅，CoreConfigManager.getV2rayConfig 还处理自定义配置、链、策略组和 DNS。T03 逐实际解析分支对照。[导入代码](https://github.com/2dust/v2rayNG/blob/57907cf354d9769200ed4717b4430d605abe0952/V2rayNG/app/src/main/java/com/v2ray/ang/handler/AngConfigManager.kt) · [配置生成](https://github.com/2dust/v2rayNG/blob/57907cf354d9769200ed4717b4430d605abe0952/V2rayNG/app/src/main/java/com/v2ray/ang/core/CoreConfigManager.kt) |
| AndroidLibXrayLite | 上游子模块固定 2ffe5f794a32ba15b122e177b5acffc6f11c4959，对应 v26.10.31；CI 按子模块 tag 下载 libv2ray.aar。实施时锁定这对版本和产物 SHA-256。[子模块](https://github.com/2dust/AndroidLibXrayLite/tree/2ffe5f794a32ba15b122e177b5acffc6f11c4959) · [构建流程](https://github.com/2dust/v2rayNG/blob/57907cf354d9769200ed4717b4430d605abe0952/.github/workflows/build.yml) |
| 无 VPN | CoreProxyOnlyService.onStartCommand 调 startCoreLoop(null)，onBind 返回 null；CoreServiceManager 将空 TUN 转为 fd=0，调用 coreController.startLoop。嵌入相关源码，产品自建两个可绑定服务，不依赖外部安装 v2rayNG。[服务](https://github.com/2dust/v2rayNG/blob/57907cf354d9769200ed4717b4430d605abe0952/V2rayNG/app/src/main/java/com/v2ray/ang/service/CoreProxyOnlyService.kt) · [控制器](https://github.com/2dust/v2rayNG/blob/57907cf354d9769200ed4717b4430d605abe0952/V2rayNG/app/src/main/java/com/v2ray/ang/core/CoreServiceManager.kt) |
| Android 工具 | 上游 Gradle 9.8.2、AGP 9.4.1、Kotlin 2.4.21、Compose BOM 2026.09.00、JVM 17、compile/target 37、min 24。本机有 SDK 29、33、36、37.0 等及 API 33/36 AVD；尚未构建。本产品最低版本与 ABI 由 T01 实验决定。[版本目录](https://github.com/2dust/v2rayNG/blob/57907cf354d9769200ed4717b4430d605abe0952/V2rayNG/gradle/libs.versions.toml) · [构建文件](https://github.com/2dust/v2rayNG/blob/57907cf354d9769200ed4717b4430d605abe0952/V2rayNG/app/build.gradle.kts) |
| Gecko | 官方 Maven 稳定坐标 org.mozilla.geckoview:geckoview:161.0.20261130185826；POM 指向 mozilla-release 修订 7a5e357cc05ed44e67d9b67ab2b68a53af1df835，官方 AAR SHA-256 清单为 06b8b6b032964c99a7a73ef35efb15f9aca1239ee5c771f59cf3873e9da84e47。T01 下载后复算并核对运行 build ID；这些是供给方元数据，尚未构建或上机。r1 引用的 162.0 仅为参考源码，其行为须在上述发行包验证。[发行 POM](https://maven.mozilla.org/maven2/org/mozilla/geckoview/geckoview/161.0.20261130185826/geckoview-161.0.20261130185826.pom) · [官方摘要](https://maven.mozilla.org/maven2/org/mozilla/geckoview/geckoview/161.0.20261130185826/geckoview-161.0.20261130185826.aar.sha256) |
| 分发 | v2rayNG 使用 GPL v3。若分发采用其实现的 APK，准备对应源码、所作修改、许可证与构建材料；另核对 Gecko、核心、geo 资源和站点图标条款。[上游许可证](https://github.com/2dust/v2rayNG/blob/57907cf354d9769200ed4717b4430d605abe0952/LICENSE) |

## 执行与交接

各任务负责人待分配，详细状态以各自 TODO 为准。单人建议 T01→T02→T03→T04→T05→T06→T07；多人按下表准备。未通过核心网络边界取证前，只能推进独立工程或 UI 工作。

| 任务及交付结果 | 难度及原因 | 批次与依赖 | 实施方案与状态 |
|---|---|---|---|
| T01 单 APK 浏览器网络边界与登录原型 | ★★★★★ · 内核、引擎与量产机取证 | A · 可开工 | [方案](tasks/T01-feasibility/PLAN.md) · [TODO](tasks/T01-feasibility/TODO.md) |
| T02 工程、账号模型与持久化 | ★★★☆☆ · 存储、迁移与构建 | A · 可与 T01 并行 | [方案](tasks/T02-foundation/PLAN.md) · [TODO](tasks/T02-foundation/TODO.md) |
| T03 v2rayNG 导入兼容和双配置编译 | ★★★★☆ · 格式对照及复杂出站图 | B · T02，前期可先调查上游 | [方案](tasks/T03-import/PLAN.md) · [TODO](tasks/T03-import/TODO.md) |
| T04 双端口、启动与原子切换 | ★★★★☆ · 双进程切换与撤销 | C · T01、T02、T03 | [方案](tasks/T04-runtime/PLAN.md) · [TODO](tasks/T04-runtime/TODO.md) |
| T05 持久账号 Profile 与受限浏览器 | ★★★★☆ · 目录锁及引擎生命周期 | D · T01、T02、T04 | [方案](tasks/T05-browser/PLAN.md) · [TODO](tasks/T05-browser/TODO.md) |
| T06 入口网格与配置管理交互 | ★★★☆☆ · 多状态 UI、无障碍 | B–D · T02 后做 UI，T04/T05 后接线 | [方案](tasks/T06-ui/PLAN.md) · [TODO](tasks/T06-ui/TODO.md) |
| T07 整合、流量归因与交付验收 | ★★★★☆ · 双栈网络归因与实站验证 | E · T01–T06 的真实产物 | [方案](tasks/T07-integration/PLAN.md) · [TODO](tasks/T07-integration/TODO.md) |

T02 独占构建、版本目录、数据库、共享模型；T03 输出独立的单模式编译结果；T04 以 FD 交付各模式配置、独立管理端口，并交付 BrowserLaunch 与当前实例的转发授权；T05 消费该会话及 T02 的 Profile 元数据；T06 通过 entryId 打开浏览器；T07 组装真实 AppGraph 和全部入口。T01 独立原型不会自动进入产品。各任务向 T02 提交所需的 Manifest 和依赖变更，避免同时改共享配置。

共享字段、可空值、事务、状态转换及错误码由 CONTRACT.md 唯一定义。若实施者发现核心方案不可行，记录版本、失败条款、复现、受影响下游和替代成本，暂停受影响步骤。调度者亲自核查原始源码或复现结果，再改契约、方案和 TODO 并通知消费方；单人实施时直接核查并记录。改变单包、网络保证或数据保留语义需交回用户决定。

## 与 Neon xhigh 的讨论

Antigravity 实际调用模型 **gemini-4-neon-xhigh**，会话 e7d1c701-049d-4ed5-b116-e1fa77dfb615。已完成两轮讨论。第一轮对“双核心”提出疑问，第二轮明确为两个内嵌 Xray 服务、全局一个 GeckoRuntime。复核后的修订如下。

- 门控在原厂未 root 的真机优先验证。处理现有线程的同步过滤，以及从 Zygote 另行启动的 Gecko 服务；系统已隔离的子进程独立核验，不访问主应用私有目录。安装或验证失败时停在本地页面。
- 换 Profile 或模式要实际结束旧浏览进程，以 Binder 死亡、关联工作进程退出和目录锁释放作为启动新实例的前提。OAuth 弹窗继承旧页面对应的账号与入口模式。
- 回环端口增加每世代随机认证、端口冲突处理。采用私有短路径 Unix socket，并在 release 构建显式注入代理配置；系统 DNS 委托单独验。固定源码中 HTTP/3 的开关名是 network.http.http3.enable，最终以有效设置和抓包共同判定。
- 未采用按 tab 用扩展动态分流。首版不需要并发标签，且没有实验证明无 tab 的 SW 和已建立的 HTTP/2、WSS 连接能一直归属于正确入口。直接读上游验证了内嵌无 TUN 调用和 Unix SOCKS 的实现分支；尚无实机证据支持“绝不泄漏”或保证站点一定接受登录。

## Opus xhigh 复核与 r2 决策

用户接受上轮评审（Claude Opus xhigh，会话 67fc3b2d-f294-4686-a16e-14f81ab44af7）。已交叉检查原始需求、七个任务、固定上游的 SettingsManager 与 WHITE 规则、Mozilla 发行 POM/摘要和 Android Binder 限制。以下为本版的实施与复验入口。

| 审阅项 | 实施／验收 |
|---|---|
| 系统选择器和二次验证返回原页，换网先断旧流 | T04 汇总跨进程可见性；T05-A4 保留表单、文件选择回调和实例；T07-A4 在有网络门控的发行包复验 |
| 单端故障不影响另一端，不跨模式降级 | T03-A4 分端编译；T04-A2 双向故障、旧回调及跨模式禁回退；T06-A2 显示单端故障 |
| 发行包确实生效、同 UID 流量可归因 | T01-A5 缺失/损坏/未生效配置均停本地页；T07-A2/A4 比对真实发行包、进程自报和规则端出站 |
| 启动快照及大配置 IPC | T02-A4 标签持久化；T04-A4 只读 FD 传输大配置与取消；T05-A4 校验启动快照 |
| 分流规则可重现 | T03-A4 普通分享链接使用固定 WHITE 预设及 geo 校验值，自定义路由保留原优先级；T06 展示来源 |
| 引擎与升级 | T01 优先官方 AAR，实测证实缺口才做局部补丁；T07-A5 每次换 Gecko、libv2ray 或规则包执行对应回归，并归档散列、设备矩阵与上次可用构建 |

## 原始需求到最终验收

| 原文 | 落点及通过标准 |
|---|---|
| R1 配置导入与切换 | T03 以同版上游的实际输入逐格式对照；T04/T07 切换两节点、检查实际出口。一般配置兼容缺口需修复，冲突的自定义配置须留原文并给出可定位原因 |
| R2 打开即启动 | T04/T07 冷启动正常节点时两端口认证可用；单端故障时另一端继续工作，无配置时引导导入 |
| R3/R4 多账号、全数据面经代理、UDP/WebRTC、DNS、无 VPN | T01/T05/T07 核实网络、存储、真实账号。浏览器直接外连一个包就判失败；规则规定的核心直连须能归因到规则端，DNS 独立报告 |
| R5/R6 网格、重复入口与自定义 | T02/T06/T07 只内置 GPT/Gemini，添加 Grok、两个 Gemini、同 Profile 跨模式、删除入口及重启检查均通过 |
| R7 详细计划、评审、UI 与代码组织 | 每个任务有方案和独立 TODO，唯一共享契约、写入边界和批次明确。T06/T07 验证明暗、大字体、真实状态截图和进程/页面资源 |
| Q1/Q2/Q3 | 一个可安装 APK（每台设备单包安装）；两个真实端口、添加时可选且默认全代理；初次仅交规划，后续实施授权和设备边界见需求记录 |

首个取证目标是：量产设备上，禁掉浏览器自己的 IP socket 后，真实 HTTPS/WSS 仍可经私有通道工作；关代理时新旧网页连接均不能直连。账号登录、复杂规则、设备版本和 DNS 各自留证。当前 APK 和模拟器抓包已归档；真机数据待用户补验。
