# realme NEO8 / OShare 适配验证（2026-12-30）

## 实现
- 手机共享文件条目新增“通过真我互传发送”，保留“通过系统分享”。
- 使用 Android `ACTION_SEND`、`EXTRA_STREAM`、`ClipData` 和只读 URI grant；SAF 文件继续使用原持久化授权，接收文件继续由 APP 的只读 `ShareProvider` 提供。
- 当前 RMX8899 优先启动 `com.coloros.oshare/com.oplus.oshare.ui.ShareActivity`；组件不可用时回退到限定 OShare 包的标准 ACTION_SEND。未调用私有 Binder。
- 本 APP 不实现 realme 私有发现协议；附近设备选择和实际传输由系统 OShare 界面负责。

## 构建测试
- 命令：`powershell -NoProfile -ExecutionPolicy Bypass -File .\tools\package.ps1 -TestHost 192.168.10.127`
- Core：75 项，74 通过、1 跳过、0 失败。
- `assembleDebug`：通过；APK 签名及包名/版本检查：通过。
- `lintDebug`：0 errors，48 warnings。
- `node --check app/src/main/assets/app.js`：通过。
- `python tools/test_browser_reliability.py`：通过（headless 浏览器 + Java core，不代表 Android 互传实测）。

## 真机证据
- ADB 真机 RMX8899 / Android 17；OShare 包 `com.coloros.oshare` 版本 17.20.0。
- V1.6 APK 已安装，versionCode 16；主界面实际显示。
- 通过 UIAutomator dump 实际打开文件操作菜单，确认新增“通过真我互传发送”项可见。
- 设备 Package Manager 对 `application/octet-stream`、图片、视频、文本和 PDF 的 ACTION_SEND 均列出 OShare Activity。
- 通过 ADB 对当前设备已验证的 `ShareActivity` 发起 ACTION_SEND smoke test，Activity 成功成为前台。此项验证系统入口能启动，不等于 APK 菜单项完成文件发送。

## 未验证与风险
- 没有第二台接收设备完成端到端传输、接收端落盘和哈希校验，因此不宣称文件发送成功。
- 为避免把手机上的用户文件授权给 OShare 或误发，本次只检查菜单并单独启动 OShare，不从 APK 实际点选文件菜单项。
- ADB shell 直接携带 APP 私有 `content://` URI 的探针被系统拒绝，因为 shell UID 没有 APP 的 URI grant；这不等同于 APK 发起分享失败。仍需通过 APK 菜单使用测试文件验证 URI 读取。
- realme/ColorOS 版本可能更改 OShare 包名或 Activity 类名。该 OEM 组件不是公开稳定 SDK；标准系统分享入口仍保留为回退。
- 此版本实现“把文件交给 realme OShare”，不实现 APP 内附近设备列表或实时互传进度。

## 产物
- APK：`artifacts/app-debug-V1.6.apk`
- Version：V1.6 / versionCode 16
- SHA-256：`c68952dddde77e1f4c55ac3e6ccd1b61bb49d3483d03b4653b1b873957f9b725`
