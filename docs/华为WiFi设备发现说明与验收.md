# 华为 Wi-Fi 设备发现（本地测试功能）

## 范围与限制

- App 前台打开时自动在 Wi-Fi LAN 扫描；页面离开前台（含切换应用、锁屏或打开系统文件选择器）即关闭 UDP socket、网络回调和 Wi-Fi MulticastLock，回到前台重新扫描。此功能不作为后台常驻能力，也不会改变现有 HTTP 文件服务的生命周期。
- 使用固定 HTTP 端口 `12123` 的现有服务不变；发现协议使用独立 UDP 端口 `5684`，socket 绑定 `0.0.0.0:5684`。端口占用时显示明确错误，不切换端口。
- 发现遵循附件定义的受限 CoAP 查询/响应格式，向各已识别 Wi-Fi/以太网 IPv4 子网定向广播，尽力加入 `224.0.0.1`；收到有效 CON 请求时回复空 ACK。只解析和展示对方 TCP 服务端口，不主动连接、不探测该端口。
- 不实现 HiShare/anDrop 的文件传输、BLE、Wi-Fi Direct、RSA、TCP `0xBABEFACE` 或任何华为原生传输协议。发现到的设备不能通过本 App 直接传文件。
- Wi-Fi、厂商系统、华为分享开关、接收页前台状态、AP 隔离和固件版本会影响对方是否发出兼容广播。局域网扫描没有设备应答时，列表为空不代表设备一定不存在。

## 过滤与型号分级

收到 UDP 源 IP 是网络层依据，不信任 payload 地址用于发包或连接。解析器限制 8192 字节数据报、CoAP 版本/类型/Code、最大 32 项 Option、Option 集合 `{3, 11, 12}`、URI path、Content-Format、JSON、`bType`、`type/typeEx`、mode、IPv4 子网、设备自报 WLAN IP、UDID、unsigned 32-bit capability bitmap 及唯一 `serviceData port:`。非法包按固定原因码计数；ACK/RST 等非响应消息静默忽略。手机/平板不因能力 bitmap 缺少 bit 256 而过滤，只在详情中标记设备声明情况。

型号来源分三级：词库完整名称命中（仍仅表示名称匹配）、默认名包含词库关键字（提示而非确认为硬件型号）、自定义/未知名称（不推测具体型号）。`certModel` 始终为空，不伪造认证型号。电脑/兼容广播走独立分类，不能进入手机/平板分支。列表以 UDID 优先、IP 辅助合并，15 秒 TTL、最多 64 条，依类别排序；Debug 构建可从菜单注入模拟数据，仅用于 UI 验证。

## 诊断日志隐私

三点菜单的“导出附近设备诊断日志”通过 SAF 让用户指定 JSON 文件位置。日志可能包含本机/对端 IPv4、UDID、设备名和有限长度的原始发现 JSON 样本；导出前会显示提示。文件只写到用户选定的位置，不写入 HTTP 网页、不上传网络、不记录访问令牌。分享前请先检查和脱敏。

## 自动化验证

Windows PowerShell：

```powershell
$testIp = (Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.IPAddress -notlike '169.254.*' -and $_.IPAddress -ne '127.0.0.1' } | Select-Object -First 1 -ExpandProperty IPAddress)
.\tools\gradle.ps1 core:test assembleDebug lintDebug "-PtestHost=$testIp" --max-workers=2 --console=plain
```

JUnit 覆盖 CoAP 黄金字节/Option 扩展和非法包、Harmony payload/端口/IP/设备类型/capability/中文名、型号分级、Registry TTL/去重/容量/不可变快照、FakeTransport 生命周期及使用随机 UDP 端口的 JDK socket 环回。真实手机扫描与华为设备响应不由这些测试代替。

## 真机验收步骤

1. 安装 debug APK，在同一 Wi-Fi 下打开附近设备页；确认自动开始扫描，状态区不显示伪造运行结果。
2. 华为手机保持亮屏，开启华为分享并设置“所有人可见（10 分钟）”；先保持主界面，再打开分享接收页，分别观察 15 秒以上。
3. 验证手机和平板类别、名称命中/自定义名置信度、UDP 5684 详情与能力位提示；不要点测对端 TCP 端口。
4. 关闭华为分享或切换 Wi-Fi/热点，确认 400ms 防抖后刷新列表、旧 IP 不残留；锁屏/切后台后抓包确认本 App 不继续发送；回前台确认自动重新扫描。
5. 在模拟占用环境确认 5684 冲突提示；从菜单导出诊断 JSON，验证用户选择位置、内容限量并按需要脱敏。
6. 本地 Debug 模拟数据仅验证 UI/详情，不计作真实华为互通通过。没有对应华为手机/平板与抓包证据时，必须将设备互通标为“未验证”。

## 本次执行结果（2026-12-30）

- 命令：`$testIp='192.168.10.127'; .\tools\gradle.ps1 core:test assembleDebug assembleRelease lintDebug "-PtestHost=$testIp" --max-workers=2 --console=plain`
- 结果：Gradle `BUILD SUCCESSFUL`；Core 共 75 个测试，0 失败、0错误、1个既有平台条件跳过项；Debug APK、未签名 Release APK 与 `lintDebug` 均成功。
- Lint 报告：0 error、48 warning。警告中包括历史 XML 硬编码、布局性能提示及本次设备卡片硬编码；本轮未把全项目 warning 当作阻断错误，也未删除测试。
- `node --check app/src/main/assets/app.js` 通过（网页文件逻辑本轮未改）。
- APK 新增权限经 `aapt dump permissions` 与 merged manifest 核验：仅增加普通权限 `CHANGE_WIFI_MULTICAST_STATE`；没有新增定位、蓝牙或全盘存储权限。
- Debug APK：`app/build/outputs/apk/debug/app-debug.apk`，3,040,282 bytes，SHA-256 `BDBD578C59EE43EF4B595716D3F948A47E348F0ACE581D3E2DBE027A8555068F`。
- Release APK 为未签名构建产物，不可直接安装发布。
- 模拟器启动未能完成：本机 AVD `LanTransferApi35` 是 x86_64，环境无 Android Emulator Hypervisor Driver，启动日志明确报错 `x86_64 emulation currently requires hardware acceleration`。因此没有安装/打开 APK，也没有真实华为设备互通证据；UI/Android 网络运行时与发现真实广播仍须真机验证。
- 当前项目目录没有 Git 元数据，本次不能提供 Git diff/status 作为改动审计依据。