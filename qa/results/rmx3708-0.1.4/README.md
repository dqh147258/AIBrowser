# 0.1.4 浏览器实测

RMX3708（Android 13）已从 0.1.3 同签名覆盖升级。已安装 ARM64 APK 的 SHA-256 与交付文件一致。测试沿用手机上的既有节点和 Profile，聚焦公开网页输入框，没有发送聊天消息。临时 USB 亮屏设置已恢复。

## 输入法与悬浮菜单

- 豆包输入法出现后，Gemini 和 ChatGPT 页面的 GeckoView 均缩为 1240 × 1573 像素。两站点的输入框可见，Gemini 底部输入区及说明移到了键盘上方。[Gemini 输入](keyboard-gemini.png) · [ChatGPT 输入](keyboard-chatgpt.png)
- 常驻顶部栏已移除。右侧菜单按钮视觉尺寸 34dp，触控区 48dp，支持上下拖动。展开后显示当前网站、Profile 和路由模式。实际通过菜单刷新 Gemini、关闭并返回首页，再打开 GPT。[折叠](collapsed.png) · [展开](menu.png)

## HTTP 缓存和浏览器能力

Android 模拟器中先用 Profile A 加载可缓存资源，再用 Profile B 加载相同 URL。两个 Profile 各产生一次上游请求。浏览器进程结束后，切回 A 并改用规则分流，没有为该资源产生第三次请求。对照资源发送 `Cache-Control: no-store`，三次访问均到达上游。用例还检查 Cookie、IndexedDB、localStorage、Service Worker 和 CacheStorage 的账号隔离与恢复。[真实引擎测试](../../../app/src/androidTest/java/app/aibrowser/integration/BrowserFlowTest.kt) · [14 项设备测试](emulator-instrumented.txt)

新增网页确认、文本输入、HTML 选择和用户确认后的本地下载。文件从 Gecko 已取得的响应流写入系统下载目录，不将 URL 发给外部下载器。网页全屏使用系统沉浸模式，返回键优先退出网页全屏。HTTP/3、WebRTC、系统通行密钥和需要外部应用代为联网的能力继续受限。

最终签名包在模拟器完成网页确认、预填文本回传和分组选项选择。下载请求携带 HttpOnly 会话 Cookie，经所选代理抵达受控站点一次，保存后的文件名和字节与夹具匹配。拖动菜单按钮移动了 337 像素，展开后按返回键仍停留在网页。[实际操作记录](../controls-0.1.4-release/actions.log)

两种架构的 APK 已验证签名及 16 KiB 对齐，11 项 JVM 测试通过，lint 检查 0 个错误。[APK 校验值](../../../artifacts/SHA256SUMS)
