# 单 APK 产品网络黑盒复验

## 运行

使用可丢弃的 Android SDK AVD、Python 3.9+、ADB、OpenSSL 和 tcpdump。每次只对指定序列号操作。脚本走非调试 APK 的正常 Activity、Compose 表单和卡片；会添加 QA 节点、入口并切换当前选择。首次执行可从干净的只读 AVD 启动。输出目录须全新。

```sh
python3 qa/fixtures/blackbox.py --serial emulator-5584 \
  --apk app/build/outputs/apk/qa/app-qa.apk --sha256 <实际签名APK散列> \
  --output qa/results/my-ordinary --modes full,rules,local,repeat --capture

python3 qa/fixtures/blackbox.py --serial emulator-5584 \
  --sha256 <已安装APK散列> --output qa/results/my-custom \
  --custom --modes full,rules --capture
```

普通节点配置为 AVD 可访问的 `10.0.2.2:<A端口>`。显式自定义节点 B 将随机合成域名送往指定 SOCKS5 出站，阻断另一个固定合成主机，指定 10.0.2.2/32 允许直连。两节点仅绑定宿主回环。夹具每轮生成新域名和记录目录。指定 `--reuse-node-port <端口>` 可在同一 QA AVD 复用先前导入的测试节点；需要保持该节点处于选中状态。使用 `--public-sites` 时，只有 chatgpt.com 和 gemini.google.com 的 443 端口会被转发到实际站点，仅打开内置入口，不输入凭据。其余目的地仅累计拒绝数。未接受外部流量的本地 TLS/WSS 服务使用临时自签证书，仅宿主对照显式信任它；Android 信任存储保持原配置。

`--modes repeat` 在文档内持续发送编号 GET，夹具切断所选上游及活动流约六秒再恢复。它模拟上游断开。应用内部撤销授权、单独停止本地另一 Xray 进程与系统切网需要相应的独立用例。上游每次处理请求只记受控事件、时间、节点、请求类型和可选序号。

## 如何读证据

| 文件 | 能核对什么 |
|---|---|
| actions.log | 安装包 SHA-256、系统指纹及非调试标志、真实 UI 操作、冷启动/重试、可观察错误 |
| traffic.jsonl | 宿主时间、SOCKS CONNECT 目标类型、实际独立入口 A/B 或直接端点、页面及二次回执。受控 WebSocket 的 ws-open 和 SSE 的 sse-message 均由页面收到数据后发回 |
| summary.json | 每个页面模式中，哪些资源确实到达哪个观察端点 |
| *-wire.json | AVD 网络接口在每一阶段对指定端点发起的 SYN、哨兵 UDP、所有 UID 合计的 DNS/DoT/IPv6 等计数 |
| *-fixture-syn.pcap | 目标为本轮三个受控 TCP 端口的 IPv4 初始 SYN；用于独立核对目的地和时间。临时整段 pcap 在统计后销毁 |

完整可回放流程依赖 SDK 模拟器宿主别名 10.0.2.2。量产真机须使用受控网络上的独立出口和目标，配置可到达测试机的专用地址并在网关抓包。QA 固定目标和正常发行包应分别计算安装散列。两站真实认证、账号重启与消息流式响应由持有测试账号的人在目标设备上进行。

网页 DNS 的观测范围要单独保留。合成域名以 ATYP=3 出现在上游，表示上游看到域名。网关 TCP/853、DoH 等加密链路无法从报文恢复查询域名或发起 UID。无明文查询的阶段不能据此签发网页 DNS 零泄漏保证。宿主读取外部测试域名、Android OS 自身流量与应用内网页需要分别归因。

普通 WHITE 内置规则将 `.invalid` 和 `.localhost` 收入私有域名。普通 RULES 的直接目标用 10.0.2.2 的专用接收端点；要按确定顺序比较合成域名的 proxy/direct/block，使用 `--custom`。判定时 FULL 的 private sentinel 请求应由 A/B 观察到，网关专用直达端口 SYN 为零；RULES 允许直达时应出现直接端点以及同阶段的直达 SYN。不同模式的时序、规则和端点可以证明路径差异，系统级同 UID 内的具体出站 PID 仍需独立核心自报。

[夹具与正常 UI 驱动](fixtures/) · [运行记录](results/) · [T01 原生及引擎自检](../spike/DECISION.md)
