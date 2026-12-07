# T05 执行清单

[实施方案与验收定义](PLAN.md) · [共享契约](../../CONTRACT.md)。采用 r2。

## 实现

- [x] 浏览器进程接收 BrowserLaunch 快照，验证进程角色和 seccomp，获取账号目录锁，写入固定 Gecko 配置，由本地 Unix SOCKS 回传随机 HTTP 挑战。主进程核对对端 PID、当前授权和策略摘要后开放目标端；只有收到 READY 的原实例加载远程站点。
- [x] 同一 GeckoRuntime 下由原页面创建弹窗并继承数据目录和代理模式。导航限制在受控 HTTP／HTTPS 和页内文档。禁用外部跳转、原生权限与凭据活动，网页下载显示本地提示。SAF 每个请求使用独立编号，回传打开同一页面并重新就绪后才交给网页；文件存入该账号的临时目录。
- [x] Activity 旋转、选择器和后台切换保留同一进程的 GeckoSession。关闭浏览器撤销原 lease、刷新会话并结束 Gecko；新实例等待原进程、Gecko 关联服务和目录锁释放。操作系统恢复已回收的 Activity 时，旧页面经私有 Activity result 请求入口流程重新取得 BrowserLaunch。账号数据按原 Profile 恢复，未提交的表单可能丢失。
- [x] ProfileFiles 清理先取得该账号自己的持久锁，然后删除该 UUID 对应目录及临时文件。账号锁文件位于独立私有目录，清理后继续使用同一锁文件。退出时回收应用所属的 Gecko crash helper，重开前仍核对进程、关联服务和目录锁。

## 验证与交接

- [ ] **T05-A1** API 36 x86_64 的 BrowserFlowTest 在同一随机 .localhost 安全上下文实际访问三个 Gecko 页面。第一个账号写入 HttpOnly Cookie、localStorage、IndexedDB 和 Service Worker CacheStorage，第二个账号读不到这些值且没有已激活的 Service Worker。跨至 RULES 后重开第一账号，五项均恢复，已激活的 Service Worker 通过 MessageChannel 读回缓存。BrowserProfileTest 验证文件锁、隔离清理及符号链接隔离。实际认证缓存与各设备的系统回收仍待验证。
- [ ] **T05-A2** BrowserFlowTest 使用 FULL、FULL、RULES 访问受控 SOCKS 上游，三个页面的 RTCPeerConnection 均不可用。自定义测试规则只将该合成域名发往本地上游，因为普通 WHITE 将 .localhost 判为私有域名。T07 已验证 Service Worker 自身的请求走代理。跨模式旧流、弹窗和站点故障反馈仍待完整回归。
- [ ] **T05-A3** 待验证 ChatGPT、Gemini 实站登录、流式聊天和账号恢复，记录站点认证路径与拒绝情况。
- [ ] **T05-A4** BrowserProfileTest 已确认拒绝错误代理路径和被篡改的 YAML。BrowserFlowTest 经真实 Binder、三份 BrowserLaunch 和每次随机探针完成三次冷开。API 36 按 Home 后两模式均暂停，浏览器 PID 保留，暂停观测窗内上游未收到新心跳。将同一 Android 任务切回前台时，两模式均取得新 epoch，同一页面的文档 UUID、PID 保留，心跳序号继续递增，主文档请求计数仍为一次。SAF 打开与取消、选择器迟到结果、切网、锁屏与 Activity 回收后重开仍待验证。

固定 GeckoView 161 的发布打包原型在 API 36 x86_64 验证了 Unix SOCKS HTTP 页面及页面脚本的请求确实来自 Gecko 父进程，单独的 isolated content 进程通过各自 fence。原型结果在 [发布形态](../../../../../spike/evidence/api36-x86_64/gecko-release.log) 和 [隔离内容进程](../../../../../spike/evidence/api36-x86_64/gecko-isolated.log)。产品测试命令为 `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.aibrowser.browser.BrowserProfileTest`。发行前仍需完成 T01/T07 的真机流量归因、生命周期和实站认证验收。

2026-12-07 在 emulator-5586 上安装最新版 :app:assembleDebug 和 :app:assembleDebugAndroidTest 的产物。使用 AndroidJUnitRunner 一次运行完整 Android 测试集，BrowserProfileTest（3）、BrowserFlowTest（1）、SubscriptionImportTest（1）、ProxyRuntimeTest（3）和 LibraryStoreTest（6）包含 Home 返回验证在内的 14 项均通过，用时 23.823 秒。测试站点和凭据均为本地合成夹具。

原始 GeckoView AAR 的 GeckoSession 有无条件输出导航 URL 的 Log.d 调用。用于上述测试的最新版调试包在构建时应用了 GeckoUriLogFilter。最终 QA 和 release 包的日志证据见 T07。
