# AIBrowser

Android 本地应用入口和独立账号浏览器。首页自带 GPT、Gemini，可添加其他 HTTP/HTTPS 网站。同一网址可以添加多次，每个入口独立选择账号 Profile 和网络模式。

## 在手机上使用

按下方[构建和验证](#构建和验证)中的命令生成 ARM64 测试包，再运行 `adb install -r app/build/outputs/apk/qa/app-qa.apk` 安装到手机。签名相同时可直接覆盖 0.1.5。[RMX3708 键盘与菜单实测](qa/results/rmx3708-0.1.4/README.md) · [界面与网络回归记录](qa/results/0.1.2.md)

首次进入右上角的代理管理，点 **相机扫码** 并授予相机权限，对准节点或订阅二维码即可导入。已有截图可点 **二维码图片**，也可粘贴链接或选择配置文件。代理页的「服务器」显示节点配置的 IP 或域名和远端端口。点击节点右侧的 ⋮ 可查看完整地址，多服务器配置会列出各项。选择节点后可分别查看 **全代理** 和 **规则分流** 的本机状态。首次尚无代理时，获取远程订阅前会显示将直连的服务地址。后续已有节点时，更新订阅使用全代理端口。

点击首页的 **添加应用**，填写网址、名称，选择已有 Profile 或创建新 Profile，保存后打开卡片。在首页右上角进入 **账号 Profile 管理 → 选择账号 → 代理节点**。默认跟随全局节点，也可固定一个节点；入口仍独立选择全代理或规则分流。已有账号升级后跟随原默认节点。浏览菜单显示实际节点，同一时间使用一个浏览会话。固定节点失效时需重试或改绑。[界面与出口实测](qa/results/profile-routing-0.1.6/README.md)

不同 Profile 使用独立站点数据目录；使用同一 Profile 的入口共享已保存的登录。删除入口只移除卡片，清除 Profile 数据会清除登录。只有取消所有入口引用后才可删除 Profile。

- 全代理是默认模式，网页连接经应用私有 Unix socket 送入当前节点的全代理核心。
- 规则分流使用自己的认证端口。普通节点取固定 WHITE 预设；自定义 JSON 使用可安全加载的原始路由。某一端启动失败时可以单独重试；该模式不会改走另一端。
- App 打开时启动上次选中的配置，无需 VPN 权限。网页禁用 WebRTC 和直接 UDP；实时语音、系统通行密钥和外部播放器等存在功能限制。按 Home、锁屏或切换应用时，前台服务会保留已打开的浏览会话和代理连接。Android 13 及以上首次打开浏览器时可允许通知，之后可从通知返回当前网页。网页回退到第一页后再按返回键可收起浏览器，点浏览菜单中的「关闭」可结束会话。系统回收进程、强制停止和设备省电策略仍可能中断传输。

浏览页右侧的小菜单可以上下拖动。点开可查看网站、账号和连接模式，也可刷新网页。点 **最小化** 会返回应用列表，图标右下角的绿点表示网页仍在后台运行。再次点击卡片或浏览通知即可回到原页面。切换到其他应用前，请先恢复当前应用并在菜单中点 **关闭**。关闭会话或进程退出后，绿点消失，下次从入口网址打开。

软键盘弹出时，网页会缩到键盘上方。普通浏览会话按 Profile 保存 Cookie、HTTP 磁盘缓存和站点存储，HTTP 缓存遵循网站返回的过期时间与 `no-store`。网页上传可使用系统文件选择器、照片和视频选择器或设备上支持选择文件的文件管理器。可选类型和多选由网页决定，旧设备上的照片选择器可回退到系统文件界面。网页下载时，在系统选择器中选定可写文件夹并授权保存。Android 11 及以上可选 Download 下的子文件夹，系统限制直接授权 Download 根目录。浏览器沿用当前网页的响应流，不需要交给外部下载器重新联网。

具体协议样例、自定义配置限制和验证范围见[兼容矩阵](doc/task/2026-12-07-ai-browser/tasks/T03-import/compatibility.md)和[实施记录](doc/task/2026-12-07-ai-browser/PLAN.md)。

## 构建和验证

使用 Gradle wrapper、JDK 21（Kotlin/JVM 目标 17）、Android SDK Platform 37.2、NDK 和 CMake；精确坐标见[版本清单](gradle/libs.versions.toml)与[应用构建文件](app/build.gradle.kts)。首次构建需访问依赖仓库。Gradle 会校验锁定的依赖和 geo 资源。

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
./gradlew :app:assembleQa -Paibrowser.abis=arm64-v8a
```

`qa` 是使用本机测试签名、不可调试的构建，可直接安装。私有生产签名通过构建文件列出的 `AIBROWSER_SIGNING_*` 环境变量传入。源码与上游许可证见 [licenses](licenses)。调试构建的设备测试须使用匹配的 app 与 androidTest APK：

```sh
adb -s SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
adb -s SERIAL install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s SERIAL shell am instrument -w app.aibrowser.test/androidx.test.runner.AndroidJUnitRunner
```

设备首次浏览前实际安装 socket 过滤并运行本地代理挑战；检查失败时页面无法建立正常远程会话。模拟器证据、APK 散列与未覆盖场景分别记录在[原型实验](spike/DECISION.md)和[集成验收目录](qa/results)。手机上的系统 DNS 委托、设备支持情况和真实站点账号登录需要在对应设备上验证。
