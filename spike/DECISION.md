# T01 · GeckoView 单 APK 网络边界实验

2026-12-07。固定版 GeckoView 在 API 36 x86_64 AVD 的非调试 APK 中，可以在进程级 TSYNC 过滤生效以后，通过私有文件系统 Unix SOCKS5 加载文档并执行网页 fetch。产品可以复用已测试的 JNI 过滤和本地挑战。**本次实验没有签发生产设备支持清单**。量产真机、带 INTERNET 的产品桥及完整出站归因仍需验收。[运行日志与散列](evidence/api36-x86_64/)

## 可复现环境

| 工件 | 结果 |
|---|---|
| 官方 AAR | `org.mozilla.geckoview:geckoview:161.0.20261130185826`，249,726,578 字节。直下工件和 Gradle 实际解析工件 SHA-256 均为 `06b8b6b032964c99a7a73ef35efb15f9aca1239ee5c771f59cf3873e9da84e47` |
| 引擎 | POM 对应 `7a5e357cc05ed44e67d9b67ab2b68a53af1df835`。实验进程读回 AAR 的 BuildConfig，build ID 为 `20261130185826`。两个 ABI 的 libxul.so 和 omni.ja 在 release APK 与官方 AAR 中逐字节摘要一致 |
| 设备 | Google SDK API 36，x86_64，Android 16，SELinux Enforcing。镜像为 userdebug/dev-keys。两个应用均为普通应用 UID，两个构建类型都没有 DEBUGGABLE 标志，实验使用开发签名安装。没有连接量产真机 |
| 构建 | 内核夹具 Gradle 8.13／AGP 8.10.1／SDK 36，Gecko 夹具 Gradle 9.8.2／AGP 9.4.1／SDK 37.2。两者共享产品 JNI，NDK 27.2.12479018、CMake 3.22.1，编译 arm64-v8a 与 x86_64。arm64 未运行 |
| 约束 | Gecko AAR 的 minSdk 为 26，最低编译平台为 37.2。工件另外包含 armeabi-v7a。本次过滤只实现两种 64 位 ABI |

[官方 POM](https://maven.mozilla.org/maven2/org/mozilla/geckoview/geckoview/161.0.20261130185826/geckoview-161.0.20261130185826.pom) · [实际比较结果](evidence/api36-x86_64/gecko-upstream.txt) · [APK 散列与设备指纹](evidence/api36-x86_64/artifacts.txt)

从项目根目录执行。先准备上述 SDK、NDK 和 CMake，在环境中设置 ANDROID_HOME 与合适的 JDK。测试命令只针对指定序列号，安装夹具，在各次运行之间 force-stop 相应夹具，最后留下两种构建的日志。

```sh
./spike/gradlew -p spike :app:assembleQa :app:assembleRelease
./gradlew -p spike/gecko assembleQa assembleRelease
python3 spike/run-probes.py emulator-5586 --output spike/evidence/my-run
```

## 内核与实际角色

`app.aibrowser.fence.NetworkFence.installAndVerify(isolated)` 须在对应进程的 Application.attachBaseContext、引擎初始化前调用。此进程必须已有系统 seccomp，随后设 no_new_privs 并增加 TSYNC 过滤。过滤限定本架构、socket/socketpair 的 AF_UNIX 域，拒绝 io_uring_setup、enter、register；x86_64 另外拒绝 x32 syscall 编码。C 层仅在安装返回零、三线程探针通过、启动 FD 检查通过时成功。Android 拒绝系统调用造成 SIGSYS 时会终止该进程。调用方仍需拒绝本次授权。[原语](../app/src/main/cpp/network_fence.c) · [Java 入口](../app/src/main/java/app/aibrowser/fence/NetworkFence.java)

有 INTERNET 权限的内核夹具启动独立 `:probe`。原始四种 IPv4/IPv6 stream/dgram socket 均创建成功并立即关闭，随后已有系统 filter=2、NNP=1、TSYNC 返回 0。调用线程、已有工作线程及新线程上的四种 socket 均返回 EPERM，Unix stream 仍成功。首次 fstat 原型在四个继承 FD 上收到 EACCES，曾拒绝通过。最终实现先复制 FD 固定其对象，再用 SO_DOMAIN 分类，ENOTSOCK 表示内核确认该对象不是 socket。其他查询错误或非 AF_UNIX 套接字阻止通过。[release](evidence/api36-x86_64/kernel-release.log) · [qa](evidence/api36-x86_64/kernel-qa.log)

Gecko 夹具在合并清单里去除 INTERNET，同时在其每次 Application.attachBaseContext 安装同一过滤。真实 Gecko 父进程、crashhelper、GPU 和多条普通内容进程均通过。QA 另外显式启用 `isolatedProcessEnabled(true)`，关闭 App Zygote，两个真实 isolatedTab 进程分别使用 UID 99002 和 99003，均成功装载过滤；检查只访问该进程自己的 FD。该次 Unix SOCKS 文档、fetch 的 SO_PEERCRED 均为父进程 7336/10225。普通内容模式的 release 中，两次对端也都为父进程 6765/10224。[隔离进程](evidence/api36-x86_64/gecko-isolated.log) · [非隔离进程](evidence/api36-x86_64/gecko-release.log)

AAR 共声明 89 个不同的 service 进程名。包括 40 个普通 tab 和 40 个隔离 tab、一个 App Zygote tab、媒体、GMP 及其隔离版、GPU、RDD、utility、IPDL 测试和 crashhelper。清单未声明独立的 socket Service。夹具未触发的角色、App Zygote 预加载及完整进程退出屏障仍无运行证据。每个产品工作进程须按角色先门控，新到 FD、Binder 可信调用及系统委托继续受宿主策略控制。[全部角色、隔离与预加载属性](evidence/api36-x86_64/gecko-services.tsv) · [实验合并清单](evidence/api36-x86_64/gecko-release-manifest.xml)

## 实际配置和页面行为

显式调用 `GeckoRuntimeSettings.Builder.configFilePath`。文件在私有目录生成并精确核对，只使用本地固定项；启动前创建实际 Profile 目录。SOCKS 地址使用 `Uri.fromFile(socket).toString()`，得到 `file:///data/…`，端口项为正整数。固定版本的 nsSOCKSSocketProvider 在看到 `file://` 前缀时直接建立 AF_LOCAL。仅有 `file:` 前缀没有覆盖该早期分支。普通 app 和 isolatedTab 组合均已完成真实的文档及 fetch。[套接字创建实现](https://hg.mozilla.org/releases/mozilla-release/file/7a5e357cc05ed44e67d9b67ab2b68a53af1df835/netwerk/socket/nsSOCKSSocketProvider.cpp) · [Unix 路径与 SOCKS 握手](https://hg.mozilla.org/releases/mozilla-release/file/7a5e357cc05ed44e67d9b67ab2b68a53af1df835/netwerk/socket/nsSOCKSIOLayer.cpp)

本地监听器仅识别合成域名 gecko-probe.invalid、端口 80 和两条固定路径。没有向外拨号代码。文档及独立 fetch 的两次 SOCKS CONNECT 均携带 ATYP=3 的原始域名。网页脚本先检查 RTCPeerConnection 在 JS 中为 undefined，再 fetch 不缓存的随机 token，并把结果写入 document.title；Java 端同时检查两次本地请求及随机标题。QA 打开该偏好作为正对照，JS 观察到 function 才准许取 token。HTTP 合成挑战只能说明这些观察项，网站 DNS 系统委托、HTTPS、WSS、UDP 打洞及媒体仍要单测。[实验实现](gecko/src/main/java/app/aibrowser/localgecko/LocalProbe.java) · [WebRTC 打开对照](evidence/api36-x86_64/gecko-rtcControl.log)

| 变体 | 运行结果 |
|---|---|
| 正常 release／qa | 加载显式 YAML，私有 Unix SOCKS 收到文档与 fetch，匹配随机标题 |
| QA 缺失、损坏 YAML、合法 YAML 代理类型错误 | 宿主预检拦住，未开始 Gecko 初始化 |
| QA 合法 YAML，listener 已关闭、socket 文件已删除 | 启动门控与 Gecko 均运行，30 秒后停在本地 BLOCKED_NO_ATTESTED_RESPONSE，监听器未接到请求 |
| 生产代码行为 | 固定 GeckoRuntime.java 对显式配置文件的 FileNotFoundException 直接继续，ConfigException 记警告后继续。调用方需要预检和引擎启动后的行为证明 |

[缺文件](evidence/api36-x86_64/gecko-missing.log) · [损坏](evidence/api36-x86_64/gecko-malformed.log) · [策略错误](evidence/api36-x86_64/gecko-wrongPolicy.log) · [路径失效](evidence/api36-x86_64/gecko-deadPath.log) · [固定 GeckoRuntime 实现](https://hg.mozilla.org/releases/mozilla-release/file/7a5e357cc05ed44e67d9b67ab2b68a53af1df835/mobile/android/geckoview/src/main/java/org/mozilla/geckoview/GeckoRuntime.java)

## 验收与恢复条件

| 项 | 已有证据 | 后续验证 |
|---|---|---|
| A1 | 非调试 release 经 Unix SOCKS 的真实 HTTP 文档与 JS fetch | 最终带 INTERNET 的单 APK 经两种 Xray 端口，关联受控 HTTPS、WSS、媒体、SW 及撤销后的旧流终止；三方时间线 |
| A2 | 四类 IP socket 三线程封锁、Unix stream 可用、普通及隔离 Gecko、WebRTC JS 对照、SOCKS 端收到原始域名 | 真机、双栈网关抓包，localhost、mDNS、QUIC、STUN、预解析和 Android getaddrinfo／DnsResolver 委托正负对照；10 分钟空闲目的地 |
| A3 | 本地 listener 缺失后行为挑战失败 | 授权撤销、单端失效、切网、多代连接清理 20 轮 |
| A4 | 独立私有 Profile 可启动 | 两个 Profile 的登录、持久化、SW 隔离、两站实际登录及流式响应。需设备及用户掌控的测试账号 |
| A5 | 两种非调试形态的有效行为，三个启动前负例及一个启动后负例 | 最终单 APK 的无注入 release 黑盒端口失效、抓包和授权屏障。实验四种负例仅在独立 QA 夹具可触发 |

正常启动还观察到 Gecko Remote Settings 尝试获取更新并报网络失败。该夹具没有打通任何真实上游。产品需核验引擎背景请求与系统委托的归属。固定版 GeckoSession 的宿主调用入口包括 NavigationDelegate.onLoadRequest／onNewSession、ContentDelegate.onExternalResponse，以及 Android/content/media 权限委托；GeckoAppShell 还使用 LocationManager。实验未向外部下载器、浏览器、位置或语音服务交付网页请求，也未测量这些委托在产品中的表现。后续可将其逐路径落到宿主拒绝或接管及相关运行证据。[固定 GeckoSession 源码](https://hg.mozilla.org/releases/mozilla-release/file/7a5e357cc05ed44e67d9b67ab2b68a53af1df835/mobile/android/geckoview/src/main/java/org/mozilla/geckoview/GeckoSession.java)

**当前交接**。T04 可使用本地挑战与真实 peer PID/UID 验证桥，T05 可接入 NetworkFence 并使用已验证的 Unix 地址和显式关闭 App Zygote 的隔离内容配置。T07 须在最终产品、目标量产设备和实际出口复验上述未覆盖项。在支持矩阵、页面/后台委托、跨进程受控 FD 以及撤销证据齐备前，保持产品远程页面门控。
