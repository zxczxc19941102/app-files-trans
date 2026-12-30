# V2.0 文件选择提示验收

## 实测结果

| 项目 | 结果 | 证据 |
| --- | --- | --- |
| APK 安装 | 通过 | 华为 Mate 50 Pro（DCO-AL00）ADB 覆盖安装 `Success`，PackageManager 报告 `versionName=2.0` / `versionCode=20` |
| 手机“＋”入口 | 通过 | UIAutomator 确认出现“选择手机上的文件”，含两种操作按钮 |
| App 提示取消 | 通过 | 点“取消”返回空共享列表，没有启动选择器 |
| 三点菜单导入入口 | 通过 | 点“导入新文件”出现同一说明 |
| 打开系统选择器 | 通过 | 确认后系统组件 `com.android.documentsui` 接管界面，能看到“最近” |
| 取消系统选择 | 通过 | 返回 App，列表仍为空；服务保持停止 |
| 不申请全盘权限 | 通过 | Manifest 未改动；已安装包的 PackageManager 检查未发现 `MANAGE_EXTERNAL_STORAGE` |
| 多选并导入内容 | 未在本次真机测试执行 | 保留 `ACTION_OPEN_DOCUMENT`、`EXTRA_ALLOW_MULTIPLE` 和原有持久读取授权流程，未选择测试设备上的个人文件 |
| V1.9 → V2.0 | 通过 | 输出版本与包内版本一致，旧 APK 仍存在，SHA-256 与原发布记录一致 |

## 构建和回归

- `powershell -NoProfile -ExecutionPolicy Bypass -File tools/package.ps1 -TestHost 192.168.10.127`
- 打包门禁：`core:test assembleDebug lintDebug`、`node --check`、离线网页回归、`apksigner verify`、`aapt dump badging` 全部通过。
- Core：77 项，76 通过，1 跳过，0 失败。Lint：0 错误、49 警告。
- 真机命令：`adb install -r`、`adb shell dumpsys package`、`adb shell am start -W`、`adb shell uiautomator dump` 和基于控件位置的点击、返回。
- 未发布到 GitHub。
