# APK 测试报告

- **测试日期：** 2026-12-29（Asia/Shanghai）
- **测试对象：** `app/build/outputs/apk/debug/app-debug.apk`
- **总体结论：** Android 工程构建、Lint、APK 静态包检查和共享 Java 核心 HTTP 集成测试通过；**APK 未安装到 Android 设备/模拟器，Android 端运行可用性未验证**。因此本报告不能作为“手机端验收通过”或发布验收通过的证明。

## 1. 被测 APK 与构建信息

| 项目 | 结果 |
|---|---|
| 应用 ID | `com.lan.filetransfer` |
| 应用名称 | 文件传输助手 |
| versionName / versionCode | `1.0` / `10` |
| minSdk / targetSdk | 26 / 35 |
| compileSdk | 35 |
| APK 文件大小 | 2,888,885 bytes |
| SHA-256 | `69b17828b345e5319dcb92caf206d3b4cadafe86ac7520559f7ca14497bebd77` |
| APK 签名 | Android Debug 签名；APK Signature Scheme v2 校验通过 |

## 2. 执行环境

- Windows 10 Pro，版本 10.0.19045；主机网卡地址为 `192.168.10.127`。
- JDK 21：`E:\LanTransferToolchain\jdk-21.0.9+10`。
- Android SDK：`E:\LanTransferToolchain\android-sdk`；Platform 35、Build Tools 35.0.0、ADB 37.0.3、Emulator 37.3.10。
- 测试 JVM heap 上限：64 MiB；大文件测试大小：256 MiB。
- Core HTTP 测试服务器绑定固定端口 `12123`，客户端经电脑物理网卡接口访问。**这仍是单机上的真实 TCP/HTTP 测试，不是手机与电脑的真实局域网联调。**

## 3. 执行命令与结果

完整门禁命令：

```powershell
$env:JAVA_HOME='E:\LanTransferToolchain\jdk-21.0.9+10'
& E:\LanTransferToolchain\gradle-8.11.1\bin\gradle.bat `
  :core:test '-PtestHost=192.168.10.127' `
  :app:assembleDebug :app:lintDebug `
  --rerun-tasks --no-daemon --console=plain
```

结果：`BUILD SUCCESSFUL`，48 个 Gradle actionable tasks 执行/检查完成。

另行执行：

```powershell
E:\LanTransferToolchain\android-sdk\build-tools\35.0.0\apksigner.bat verify --verbose --print-certs app\build\outputs\apk\debug\app-debug.apk
node --check app\src\main\assets\app.js
E:\LanTransferToolchain\android-sdk\build-tools\35.0.0\aapt.exe dump badging app\build\outputs\apk\debug\app-debug.apk
```

- APK 签名检查通过（v2）。
- 网页 JavaScript 语法检查通过。
- `aapt dump badging` 识别出正确包名、应用名称和 SDK 范围。

## 4. 自动化测试明细

JUnit 汇总：**29 项，28 项通过、0 项失败、1 项跳过**。

### `CoreTest`：21 项，20 通过、1 跳过

通过项覆盖：Range 有效/无效解析；大小格式化；中文、emoji、危险文件名清理及扩展名保留；同名文件自动重命名；稳定 ID 和持久化；SAF 只读与取消共享语义；上传中断/失败临时文件清理；0 字节文件；元数据提交失败恢复；目录穿越；存储损坏恢复；下载租约阻止冲突操作。

跳过：`symlinkEscapeRejectedWhenSupported`。当前 Windows 测试目录环境不支持该测试要求的符号链接能力，因此没有把它记作通过。

### `HttpIntegrationTest`：7 项，7 通过

- 首页、健康检查、文件列表、上传、重命名、Range 分段下载拼接、ZIP 下载、取消共享及删除。
- 中文/空格/emoji 文件名和 0 字节文件。
- 非法路径、编码穿越路径、非法 ID 和错误 HTTP 方法拒绝。
- 并发同名上传安全自动改名。
- 上传连接中断不会发布为成功文件，临时文件被清理。
- 服务重复启动、停止后重启、12123 端口被占用时拒绝启动。
- **256 MiB 文件流式上传与下载**：测试 JVM heap 为 64 MiB；比较上传前后 SHA-256，校验下载完整性和长度。

### `SocketEnvironmentTest`：1 项，1 通过

- 在主机网卡地址 `192.168.10.127` 上对原始 HTTP/TCP 做 100 次连接探测，验证当前测试机可通过该接口正常收发并关闭连接。
- 前期诊断确认 `127.0.0.1` 在本机出现 `WinError 10054` reset；最终测试明确切换到了真实网卡接口，而非忽略失败或把失败伪报成通过。

## 5. Lint 与静态检查

`lintDebug` 成功，没有阻断构建的错误；报告中有 **39 条 warning**。主要类别包括：硬编码界面文字、`allowBackup` 兼容性提醒、WakeLock 未指定超时、`notifyDataSetChanged` 性能提醒、界面文本拼接及小字号提醒。这些警告未导致本次构建失败，但应在发布前评估并清理。

报告位置：`app/build/reports/lint-results-debug.html` 与 `app/build/reports/lint-results-debug.txt`。

## 6. Android 安装/运行实测阻塞

- `adb devices -l` 返回没有连接设备或在线模拟器。
- 实际执行 `adb install -r ...app-debug.apk`，ADB 返回 `no devices/emulators found`；因此**没有发生安装**。
- 已配置 Android 35 x86_64 AVD。主机 CPU 虚拟化/SLAT 可用，但 `emulator -accel-check` 报告 Android Emulator hypervisor driver 未安装。
- 在不安装驱动、使用软件加速的后台启动尝试中，模拟器 QEMU 进程退出码为 `3221225477`（`0xC0000005`）；没有启动出 ADB 设备。
- 未进行 Android Activity 冷启动、通知权限、前台 Service、二维码显示/解码、SAF 文件选择、多文件导入、锁屏后台运行或手机端 12123 HTTP 请求测试。
- 未进行真实手机与电脑跨设备 Wi-Fi/热点互传，也未进行 Chrome/Edge 对 APK 实际托管页面的浏览器验收。

**下一步解除方式：** 连接一台开启 USB 调试的 Android 手机，或在获得管理员 UAC 授权后安装 Android 模拟器加速驱动并启动 AVD。之后应继续执行安装、启动 Activity、启动/停止 Service、健康检查、文件上传下载与设备日志检查。

## 7. 验收状态

| 验收项 | 状态 | 证据/边界 |
|---|---|---|
| Android Java 工程编译 | **已实测通过** | Gradle `assembleDebug` 成功 |
| Android Lint | **已实测通过（带警告）** | `lintDebug` 成功，39 warnings |
| APK 身份/SDK 元数据 | **已实测通过** | `aapt dump badging` |
| APK 签名/完整性 | **已实测通过** | `apksigner` v2 验证 |
| APK 安装 | **未验证** | ADB 无设备，安装命令明确失败 |
| APK Android 启动与手机 UI | **未验证** | 模拟器在系统启动前崩溃 |
| Android 前台 Service 与端口 12123 | **未验证** | 没有 Android runtime 实例 |
| Core HTTP 服务和接口行为 | **已实测通过（电脑 JVM）** | 7 项 HTTP 集成测试通过，绑定 12123 |
| 256 MiB 流式传输及哈希 | **已实测通过（电脑 JVM）** | 64 MiB heap 下上传下载 SHA-256 一致 |
| SAF/通知/锁屏后台 | **未验证** | 需设备或成功启动的 AVD |
| 同 Wi-Fi 手机到电脑联调 | **未验证** | 当前仅主机网卡接口测试 |
| Chrome/Edge 端到端页面 | **未验证** | 未连接可运行的 Android 服务 |

## 8. 版本元数据注意事项

仓库里既有的 `artifacts/release-V1.0.json` 与 `artifacts/app-debug-V1.0.apk` 指向 13:22 构建的旧 APK，旧 SHA-256 为 `a242db0749d5c101095dacb4ad176ab35b32fd00e58a46010ff5a153f81c89b0`；本轮实际重新构建的 APK SHA-256 为 `69b17828b345e5319dcb92caf206d3b4cadafe86ac7520559f7ca14497bebd77`。旧文件本身哈希仍匹配其自身元数据，但它不是本轮被测 APK。因 Android 安装/运行验收未完成，本轮没有把候选构建登记成成功发布版本，也没有覆盖既有版本元数据。请以本报告第 1 节的 APK 路径和哈希识别本轮被测文件。

## 9. 相关产物

- 本报告：`artifacts/apk-test-report-2026-12-29.md`
- 完整 Gradle 输出：`artifacts/apk-test-run-2026-12-29.log`
- 最终 APK：`app/build/outputs/apk/debug/app-debug.apk`
- Lint HTML：`app/build/reports/lint-results-debug.html`

**最终判定：** APK 文件本身构建完成、包元数据可读且签名校验通过；共享核心 HTTP/JVM 自动化测试通过。由于没有 Android 设备运行证据，**“APK 安装后可用”仍不能判定为通过**。
