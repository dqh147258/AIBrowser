# T05 持久账号 Profile 与受限浏览器

r2 · [总计划](../../PLAN.md) · [需求原文](../../USER-REQUIREMENTS.md) · [共享数据与接口](../../CONTRACT.md) · [执行清单](TODO.md)

## 输入与开工条件

R3–R6、Q1/Q2。输入 T01 的已签原型、T02 的 Profile 元数据、T04 的 lease/IPC。

## 独占写入范围与交接产物

browser/、固定官方 GeckoView AAR 接入（按 T01 实证才附补丁）、androidTest/browser/。输出 BrowserActivity、BrowserSessionHost、ProfileFiles，T06 只通过 entryId 打开。 包路径简写均相对 `app/src/main/java/app/aibrowser/`，测试与 Gradle 文件按 Android 工程常规根目录。所有产物均待创建。

## 实施顺序

1. BrowserActivity 位于专用进程，显式入口只接 entryId，通过主进程获取单一 BrowserLaunch Parcelable，使用其中一致的 lease、socketPath、storageKey、startUrl；工作进程未通过门控前仅显示原生加载页。每次仅一个活跃 GeckoRuntime；启动前显式选择 filesDir/profiles/<storageKey>/，用 T01 核实的引擎 profile 参数及初始化顺序固定 profile、远端 DNS、传输和后台功能。查验实际目录，所有 Cookie、IndexedDB、localStorage、SW/CacheStorage、HTTP cache、站点权限和会话恢复均按 Profile 分开；无需持久的认证/代理连接、TLS 会话等在工作实例退出时销毁。禁用全局账号同步、自动填充和跨 Profile session restore。

2. BrowserSessionHost.open(entryId) 依次取得当前入口的 BrowserLaunch、核验进程门控、拿目录锁、装入策略并创建引擎；有效配置和允许的本地探针均通过后才准桥外连，并执行 GeckoView.setSession、加载 startUrl。新窗口、受支持的弹窗/OAuth 回调在同一 Profile/lease 内承载；以 origin 显示当前站点，HTTPS 错误不继续。拦截 intent:/market:/外部下载器/外部播放器，禁远程调试与任意原生网络桥。网页上传只用显式系统文档选择并把字节交已受限页面；首版下载可在应用内走同一受限会话或明确提示当前不可用。禁 WebRTC 后文字聊天与普通 HTTPS 音视频仍需测试；实时语音/通话无能力时给出说明。 在 NavigationDelegate.onNewSession 显式继承父租约、Profile 和站点权限上下文；跨设备 passkey/系统账户或云凭据代理若产生不可控外部访问则明确标为不支持，优先验站点提供的密码、二次验证等受限路径。

3. 换 Profile/模式或开始另一个入口时永久撤销旧网页身份，关闭 session、flush 持久数据并终止旧 :browser，等待 Binder 死亡、关联子进程退出和实际目录锁释放再起新实例。退出预算初值 5 s，超时仍占锁则 PROFILE_BUSY，禁止删除锁文件。临时退后台、选择器/验证器、锁屏、节点或网络切换仅暂停网络并关闭旧流，保留 GeckoSession、表单和待回传 URI；只在原 lease 恢复且当前端再次就绪后使用用户选择的文件，取消/失效回调不触发上传。系统回收必须重建时说明原页输入可能丢失，不自动重放提交。

4. ProfileFiles.delete(storageKey) 只清自己的规范化私有目录、缓存和与之关联的原生 permission/下载索引；拒绝活动引用或持有锁。进程被杀按 T02 DELETING 状态恢复。访问文件和枚举清理运行于 IO 线程，首页不预热 Gecko，避免每个账号常驻一个运行时。

## 验收

- **T05-A1**　同一受控 origin 的 P1/P2 分别写 Cookie（含 HttpOnly）、localStorage、IndexedDB、SW+CacheStorage 及认证缓存，退出/强杀/重启后分别检查值和权限。共享 P1 的两张卡可恢复相同登录；同网址 P2 不出现 P1 标志。清 P1 不动 P2。

- **T05-A2**　同一 Profile 两入口不同模式，注册后台 fetch/WSS 并在跳转/弹窗中触发请求。切换后旧流终止，下一次访问账号仍一致且只走新入口选定端口，外部 handler 无启动记录；首屏、错误页与离线页无后台泄漏。

- **T05-A3**　真实 ChatGPT/Gemini 登录、重启、流式聊天各录一次；不同认证方法分别记录成功/供应方拒绝，不存用户凭据。交替打开 20 次查看 Gecko 进程数和 RSS 趋势，单实例及目录锁无累积。

- **T05-A4**　从 :browser 打开系统选文件、返回待上传文件并由用户提交；进行二次验证 App 切换、锁屏 120 s、Wi-Fi 与移动网切换、切节点后返回。未发生系统回收时 PID、Profile、表单和页面位置保持，实际转发只用新授权，已断的流显示中断。旧实例迟到的选择结果被丢弃。另强杀浏览器，验证冷恢复登录、拒绝旧 lease。用真实 IPC 往返检查四项 BrowserLaunch 数据和非法/不一致快照拒绝。

## 检查、失败与恢复

根目录拟执行 `./gradlew :app:connectedDebugAndroidTest` 中的 BrowserProfile 和 Navigation 用例，另以真机测试账号验证登录。若 Google/站点拒绝所有可行的受限认证路径，标明对应核心用户路径阻塞并反馈，禁止跳出到系统浏览器作为通过依据。 在 [TODO](TODO.md) 记录可复现结果。改变网络边界、数据格式或调用签名时暂停受影响项，按总计划的异议规则处理。
