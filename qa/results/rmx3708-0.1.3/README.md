# RMX3708 真机验证 · 0.1.3

Android 13，ARM64。0.1.2 的原生错误页在打开 Gemini 时稳定出现，隔离检查记录一个未知继承描述符。系统审计显示对 Zygote 的 Unix 流套接字执行 getopt、getattr 被拒绝。旧实现依赖 fstat 成功，并且只接受 scm_fds 字段的制表符格式。[修复前](before.png)

0.1.3 对同一个固定描述符通过 sockfs 类型和内核 Unix 队列字段完成识别，支持空格和制表符。真机记录 fdFallback kind=2、fdSnapshot unix=3 otherOrUnknown=0 clean=1。三个线程的 IPv4/IPv6 TCP/UDP 套接字创建均返回 EPERM。独立 ARM64 描述符回归用例在同一手机通过。

同签名覆盖安装，使用已有节点和默认全代理，两次打开 Gemini 均看到中文公开首页，第二次在应用冷启动后进行。验证覆盖页面渲染、登录按钮及输入框。账号登录、对话发送及全设备 DNS 路径未在此轮测试。[冷启动后的真机截图](gemini.png)
