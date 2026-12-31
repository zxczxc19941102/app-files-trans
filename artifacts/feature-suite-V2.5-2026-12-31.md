# 文件传输助手 V2.5 测试报告

- 日期：2026-12-31（Asia/Shanghai）
- APK：`app-debug-V2.5.apk`，`versionName=2.5`，`versionCode=25`，2,940,572 字节；Android debug 签名已验证。未发布 GitHub Release。
- APK SHA-256：`7bdf0d8588c9261d7eb149edde110af3c84f9c5cb29bdbbf87d64ed8826a193b`
- 结论：构建及电脑端自动化通过；**真机覆盖安装未确认，真机验收未通过门禁（设备连接阻塞）**。

## 自动化与静态检查

| 项目 | 环境 | 结果 |
|---|---|---|
| `core:test` | Windows Java/JUnit，完整重跑 | 92 项：通过 91，失败 0，跳过 1（Windows 未提供支持测试所需的符号链接条件） |
| `assembleDebug`、`lintDebug` | Gradle Android 工程 | 构建成功；lint 0 错误、43 警告 |
| `node --check` | Node.js | 离线网页脚本语法通过 |
| `tools/test_browser_reliability.py` | 无头 Chromium + 实际 Java core HTTP 服务，**不是真机** | 9 组通过：本地资源、中文/空格/emoji 文件名、3 文件批量含零字节、峰值 2 并发、8 MiB 下载 SHA-256、16 MiB 刷新和停服续传、取消传播、ZIP CRC、配对轮换断开和窄屏；无 JS 运行异常 |
| 大文件、分片与中断 | Java core 集成测试 | 256 MiB 上传/下载以及服务重建后的 256 MiB 分块恢复，使用 64 MiB JVM 堆；Range、异常范围、断线未确认字节回滚均通过 |
| 配对开关和文件可见性 | Java core 实际 HTTP | 已配对上传标记；关闭后旧网页代次失效、公开列表只留下普通文件，按 ID 访问配对文件、任务和 ZIP 被拒；重新开启并配对后恢复访问，并能继续确认过的任务 |
| 删除语义 | Java core JUnit | 取消共享保留本地原件；显式删除同时移除记录与接收原件；SAF 不允许删除原件。已导出的公共下载副本独立保留 |
| 在线发现 | Java core JUnit + Android 静态检查 | 广播报文解析、过滤自身、拒绝无效包以及 TTL 过期通过；Android 底栏及每秒刷新仅静态验证，未进行双机联调 |
| Android 界面 | XML/Java 静态检查 | 二维码与启停按钮共同行布局、方式 2 按文字换行测量、动画与地址隐藏接线、配对取消、文件菜单及长按已检查；无真机屏幕证据 |

## 真机连接证据

1. 开始时 `adb devices -l` 识别到 realme `RMX8899`，状态 `device`；当时 Wi-Fi 有 IPv4 `192.168.10.154`，查询到手机安装的是 `2.1 / 21`。
2. `adb install -r artifacts/app-debug-V2.5.apk` 无成功回执并超时。随后查询包版本同样失去响应，不能将其解释为签名失败或 APK 不兼容。
3. 重启 PC 上 ADB daemon 后，手机先显示 `offline`；`adb reconnect offline` 后多次查询均为空。Windows 一度仍列出 `ADB Interface`，但 ADB 未建立可用会话。向先前手机地址的 TCP 12123 健康请求未连接。
4. 未卸载、未清空 App 数据；没有证据证明 V2.5 已安装或已在手机上启动。

## 恢复连接后的真机验收顺序

1. 解锁并重新插拔数据线，确认 USB 调试授权提示（如出现），待 `adb devices -l` 返回 `device` 后再以 `adb install -r` 覆盖。核对 `dumpsys package` 为 `2.5 / 25`。
2. 打开 App，验证自动启动、二维码内容/地址、启停按钮以及无 Wi-Fi 提示；断开并恢复 Wi-Fi 后检查状态和地址。用同一局域网电脑打开实际手机网页，不以 USB 转发代替 Wi-Fi 连通性。
3. 双向拖动顶部：检查动画、二维码扫描与留白、展开隐藏链接、按钮不触发拖动、方式 2 不重叠；用测试文件长按并验证删除复选框的两条分支，同时核对磁盘与共享列表。
4. 设置测试配对码；验证取消弹窗不变更设置、授权上传有标记。关闭时验证旧网页断开、无配对的新网页无法访问配对文件；重新启用并配对后恢复。仅测试自建文件，不操作用户已有文件，不把测试码写入报告。
5. 真机传输验证：零字节、中文名、数百 MiB、浏览器刷新和停服恢复、Range 和 ZIP、文件实际摘要以及公共目录导出；另测锁屏、后台与热点切换。
6. 接入第二台同 Wi-Fi、运行支持此功能版本的 Android 设备，确认型号出现、主动停止后过期消失。UDP 广播被路由器或手机系统过滤时，发现可能失败，HTTP 传输独立运行。

## 构建命令与日志

- `./tools/package.ps1 -TestHost 192.168.10.127`
- 脚本运行 `gradle core:test assembleDebug lintDebug -PtestHost=192.168.10.127 --rerun-tasks --console=plain --max-workers=2`、`node --check app/src/main/assets/app.js`、`python tools/test_browser_reliability.py`、`apksigner verify --verbose`、`aapt dump badging`。
- 证据：`package-V2.5.log`、`browser-V2.5.log`、`signature-V2.5.log`、`apk-badging-V2.5.log`、`release-V2.5.json`。
