# 文件传输助手 2.5 测试报告

2027-01-01 · Windows · 基于 Git `234e7bf` 和本次工作区修复

**结论**　修复后，Android 8.0 和 11 的模拟器均可安装、启动和传输文件。核心测试、浏览器联调、Debug 与 Release 构建均通过。Android 15 的框架测试通过，系统镜像未能正常启动。没有连接实体手机，尚未满足[真机验收要求](../docs/真机验收.md)。

## 本次交付

- [已验证的 Debug APK](runtime/verify-20270101/LanTransfer-2.5-verified-debug.apk)　包名 `com.lan.filetransfer`，版本 2.5（25），最低 API 26，目标 API 35，2,941,176 字节。APK v2 签名和 4 字节对齐验证通过。
- SHA-256 为 `e17293cc21dff3c03c3a61e78cac5afeae1b67ee3c3955ca34cc9062d7394d68`。
- [日志、JUnit XML、脚本和截图](runtime/verify-20270101/verification-evidence.zip) 位于本地测试输出目录，和 APK 一样不纳入 Git 版本历史。
- 本机生成的 Debug 证书摘要以 `9a9dbfd2` 开头，仓库旧版 V2.5 以 `6e960f6e` 开头。两者不能直接覆盖安装。保留有数据的旧安装，升级需使用原签名重新构建。未改动仓库原 APK、发布记录或版本号，未对外发布。Release 仅验证了未签名构建。

## 发现与修复

1. **续传数据完整性。** 原实现会在临时文件丢失或变短时按旧偏移扩展文件，可能将零字节填入已确认的数据区。现有代码只打开已有文件，长度不足时返回 `409 PART_DAMAGED`，要求取消旧任务后重传。回滚只截短多余数据。新增测试覆盖删除、截短、重启、连续两次重试、禁止发布、保留残存字节和取消清理。
2. **进度重复计数。** 原分块响应在增加 `offset` 后仍带有同一块的 `inFlight` 和速度。现已在持久化和返回确认前归零。以上两项测试均在修复前失败、修复后通过。
3. **旧系统提示。** Android 10 以下的成功接收提示原来显示内部 UUID 并使用失败颜色。现显示文件名和系统分享指引，重新启动不再对历史记录重复提示。[查看 Android 8 截图](runtime/verify-20270101/fixed26.png)
4. **测试环境。** 首轮 92 项中有 11 项失败，独立 Socket 测试也出现回环连接重置，UDP 测试绑定了旧电脑的 IP。统一使用 `LAN_TEST_HOST` 后，本机通过当前网卡重跑全部通过。测试脚本不再固定旧电脑的地址或某个 JDK 补丁版本。新增[模拟器传输脚本](../tools/test_android_transfer.py)。

## 实测结果

| 范围 | 结果与证据 |
| --- | --- |
| 构建和检查 | JDK 21.0.9、Gradle 8.11.1、AGP 8.9.2、SDK 35。Debug 和 Release 构建通过。两种配置的 Lint 各为 0 错误、43 警告，主要是硬编码文案、国际化和布局。网页 JS 语法检查通过。 |
| Java 核心 | 13 个测试类，94 项通过，0 失败、0 跳过。覆盖 Socket、HTTP、Range、并发、授权切换、发现协议、存储恢复、文件读写及 256 MiB 流式传输等。 |
| Chromium 与 Java 服务 | 9 组通过。含两路并发、零字节、中文和表情文件名、下载校验、暂停刷新后重选、服务重启、取消清理、ZIP、配对变更和窄屏。无网页脚本异常。主动停服和授权切换时出现预期请求失败。 |
| 额外大文件测试 | 在 64 MiB Java 堆下上传 1,073,741,841 字节，确认 419,430,400 字节后终止服务进程并重建，从同一任务恢复。两段 Range 拼接后 SHA-256 与源文件一致，摘要为 `0a66a9fec82ad424bfec96640945d6e4f02dc4245965b57cb33ccb3e984fa952`。100 个同名上传文件打包后条目名唯一，内容和 CRC 正确，101 项返回预期错误。 |
| Android 8 和 11 模拟器 | 实际安装新 APK，经 ADB 转发访问手机服务。两台均通过首页、服务状态、分块、暂停续传、错位拒绝、完整摘要校验、零字节、全文下载、Range 206/416、ZIP、重命名和删除。1,048,587 字节样本与原数据逐字节一致。 |
| Android 8 | Chromium 直接打开 APK 所提供的网页，上传再下载 2,099,200 字节，内容一致，无网页脚本异常。[浏览器截图](runtime/verify-20270101/browser-android26.png)。20 轮界面启停均验证停服后不可达、重启后只有一个前台服务，手动停服后重开应用保持停止。二维码正常态及展开态均解码成功。 |
| Android 11 | [公共目录导出](runtime/verify-20270101/home30.png)内容与源文件一致，删除接收原件后导出件保持完整。通过[系统选择器导入文档](runtime/verify-20270101/saf30.png)，全文与区间读取正确，进程重启后 ID 和读取权限保留，取消共享后原文档不变。模拟器关闭 Wi-Fi 和移动数据后显示[等待网络](runtime/verify-20270101/offline30.png)，恢复后同一进程[自动重新提供服务](runtime/verify-20270101/recovered30.png)，二维码地址与服务一致。 |
| Android 15 框架 | 对同一修复版源码的隔离副本使用 Robolectric 4.14.1，4 项通过。验证通知权限允许、拒绝后的启动请求、明确停服后的页面恢复和二维码绘制。未向正式项目新增 Robolectric 依赖。 |

## 环境和未验证项

本机未识别到实体手机。使用独立工具链及无窗口软件模拟器完成测试。系统自动审批拦截了下载和检查 Android 模拟器虚拟化驱动的组合命令，只提示策略限制。未安装内核驱动或更改系统虚拟化设置。Android 8 启动时系统进程曾异常并自行恢复，Android 11 的系统界面曾超时。两项发生在安装测试应用前，复查事件未见应用自身崩溃或无响应。

Android 15 的标准和自动化测试镜像在启动阶段无法就绪，图形服务 `SurfaceFlingerAIDL` 无响应，包管理器不可用，无法完成 APK 安装测试。模拟器经 ADB 转发验证的结果不能推断真实 Wi-Fi、热点、双机 UDP 发现或厂商锁屏省电行为。长时间锁屏、磁盘接近耗尽、第三方文档提供方撤权、原签名真机升级等仍需对应设备环境。

## 复测

在项目根目录用 PowerShell 执行以下命令。请将地址换成当前测试机的局域网 IPv4，测试用 TCP 12123 端口须空闲。本机的独立 Python 环境位于 `E:\LanTransferToolchain\venv`。

```powershell
$env:LAN_TEST_HOST = '192.168.1.100'
.\tools\gradle.ps1 core:test assembleDebug lintDebug assembleRelease lintRelease --rerun-tasks --max-workers=2 --console=plain --continue
node --check .\app\src\main\assets\app.js
& 'E:\LanTransferToolchain\venv\Scripts\python.exe' .\tools\test_browser_reliability.py
```

已启动的专用模拟器可按 [README](../README.md) 运行 APK 传输脚本。证据包里的其他脚本保留了本轮专用端口、测试文件和屏幕坐标，仅用于核对过程。

## Android 15 补测

后续启用 AEHD 后，已有 API 35 模拟器成功冷启动。二维码解码与拖动、取消配对设置、20 轮启停、停止后重新打开、断网后清除二维码与联网恢复均通过。tools/test_android_transfer.py 在 emulator-5554 上通过，传输 1048587 字节并验证公共导出。以上记录对应 USB 补丁前的版本。
