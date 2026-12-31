# V2.4 功能调整与全量测试报告

日期：2026-12-31（Asia/Shanghai）

## 交付物

- APK：`artifacts/app-debug-V2.4.apk`
- applicationId：`com.lan.filetransfer`
- versionName / versionCode：`2.4` / `24`
- 文件大小：2,925,504 bytes
- SHA-256：`66085dae036ce124b4580e4c1a63e308e4039e836e8f406f74bd0704d9f249b8`
- Android minSdk / targetSdk：26 / 35

## 本轮实现

1. APP 首次启动自动启动固定端口 12123 的前台服务。用户主动停止后会持久化停止意图，重新打开 APP 不会擅自启动；用户点二维码旁的服务按钮可再次开启。系统回收和网络恢复仍按既有用户启用状态处理。
2. 三点菜单只保留「运行模式」「局域网访问授权」「传输任务中心」「分享二维码」。移除导入菜单项（导入仍由「＋」完成）、网络地址选择、菜单里的停止服务、附近设备帮助、诊断日志、局域网帮助及模拟设备入口。主界面不再显示「附近设备」导航/页面。
3. 支持拖动顶部二维码区右侧空白/拖动条调整高度；紧凑布局将二维码靠左、服务控制保留在右侧；初始布局保留完整二维码、连接方式文字和服务按钮的固定空间。
4. Android 10 及以上收到电脑上传文件后，后台将完成的接收文件流式复制到公共目录 `Download/文件传输助手`；保留 APP 接收原件，列表内用状态条显示结果，不弹窗。手动重试仍在单文件菜单。Android 10 以下不能走当前无额外存储权限的静默公共下载路径，APP 会显示兼容提示并保留系统分享方式。
5. 未设置配对码时局域网访问开放；用户填入四位码后，服务器启用配对会话验证。原有非空配对码设置继续生效。
6. 点击共享项打开功能菜单；About 页内容已精简。
7. 附近设备实现不再进入 APK：Android 控制器、列表适配器、接口桥接和布局资源已移除；剩余协议纯 Java 源文件迁入 test source set，仅供保留的旧协议测试使用，不打入 APK。模拟设备注入方法已移除。

## 实际执行的验证

| 检查 | 实际结果 | 边界 |
| --- | --- | --- |
| `tools/package.ps1 -TestHost 192.168.10.127` | 成功，生成 V2.4 | 使用项目既有发布入口 |
| `gradle core:test assembleDebug lintDebug -PtestHost=192.168.10.127 --rerun-tasks --console=plain --max-workers=2` | 77 通过、1 跳过、0 失败；APK 构建成功；Lint 0 errors、40 warnings | 被跳过用例为宿主环境不支持时的 `symlinkEscapeRejectedWhenSupported` |
| `node --check app/src/main/assets/app.js` | 通过 | JavaScript 语法检查 |
| `python tools/test_browser_reliability.py` | 通过 | 9 个场景：离线资源、双并发/空文件、8 MiB 下载哈希、刷新续传、服务停启续传、取消、ZIP CRC、配对/轮换、窄屏与 JS 错误；这是桌面无头浏览器 + Java core，不代表手机 UI 真机测试 |
| APK 签名校验 | 通过 | APK v2 签名验证、1 个签名者 |
| `aapt dump badging` | 通过 | 包名、版本、app label、SDK 元信息匹配 |
| APK 内容静态检查 | 通过 | `core.jar`/APK 不含附近设备 discovery 类；未声明 `MANAGE_EXTERNAL_STORAGE`；旧附近 UI 资源未进入资源表 |
| ADB 真机安装与界面/服务操作 | 未验证 | 构建期间 ADB 设备列表变空；重启 ADB 并尝试重新枚举后仍无设备，故没有声称安装或真机流程通过 |

## Lint 警告

Lint 报告有 40 条 warning、0 error，主要为既有 `HardcodedText`、`SetTextI18n`，另有 `UsableSpace`、`Overdraw`、`NestedWeights` 等提示。完整原始报告位于 `app/build/reports/lint-results-debug.html`。本轮未把 warning 误报为零，也没有删除测试绕过失败。

## 验收状态

- **静态/自动化已通过**：菜单源码及资源清理、接口默认授权策略的 core 行为、用户主动停止策略、APK 构建/签名、JS/无头浏览器回归。
- **仅静态验证**：自动启动接到 Activity 启动、二维码拖动布局、手机端点击菜单、后台自动导出提示、About 文案、真实 Android 配对 UI。
- **未验证（需设备）**：将 V2.4 安装到手机；第一次打开时服务自动启动；用户停止后重开不自动启动；左右布局、二维码完整显示；真实电脑上传后自动出现在 MT 管理器公共目录；配对码开/关的手机-电脑端到端交互。

重新连接已授权 USB 调试设备后，可执行：

```powershell
adb devices -l
adb install -r E:\ChatGPTCODE\电脑手机文件传输助手apk\artifacts\app-debug-V2.4.apk
adb shell am force-stop com.lan.filetransfer
adb shell monkey -p com.lan.filetransfer 1
```

先确认服务页的自动启动和顶部控制，再从电脑上传无个人内容的合成文件，检查手机列表状态条与 `Download/文件传输助手`；随后分别手动停止并重开 APP、验证配对码留空与填入两种模式。