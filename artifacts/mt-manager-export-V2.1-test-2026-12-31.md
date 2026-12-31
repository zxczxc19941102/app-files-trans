# V2.1 接收文件在 MT 管理器访问验收报告

日期：2026-12-31（Asia/Shanghai）

## 结论与根因

电脑上传的接收件保存在应用专属目录：`/storage/emulated/0/Android/data/com.lan.filetransfer/files/Received`。Android 对其他应用的 `Android/data` 目录施加独立限制；给 MT 管理器或文件传输助手开启全盘访问，不保证可以打开该 app-specific 目录。因此本次没有添加或诱导开启 `MANAGE_EXTERNAL_STORAGE`，改为在 Android 10 及以上将接收件安全复制到公共下载目录 `Download/文件传输助手`。复制成功后保留原件和共享记录。

## 改动

- 新增 `app/src/main/java/com/lan/filetransfer/ReceivedFileExporter.java`：持有文件读取 lease、校验实际长度、使用 64 KiB 缓冲流式复制，通过 `MediaStore.Downloads` 和 `IS_PENDING` 防止其他应用看到未完成文件；失败或取消会清理待发布项。
- `MainActivity.java`：三点菜单增加批量导出；单个已接收文件菜单增加导出；操作前展示目标位置，结束显示成功/失败数量。SAF 原文件不能走此导出，仍可使用系统分享。
- `README.md`：说明入口、输出位置、权限边界和卸载风险。
- 未增加全盘存储权限、未改变 SAF 授权、未引入依赖。

## 真机测试（realme RMX8899，API 37）

ADB：`3B161F00JCR00000`。

| 验收 | 结果 | 实测证据 |
| --- | --- | --- |
| V2.1 安装 | 通过 | `adb install -r` 返回 Success；PackageManager 为 versionName 2.1 / versionCode 21 |
| HTTP 服务与授权 | 通过 | 手机地址 `192.168.10.154:12123`；健康接口成功；四位配对后上传 API 成功 |
| 真实接收文件 | 通过 | 上传合成文件 `lan-export-check-v21.txt`，45 bytes，进入设备共享列表 |
| 单文件导出 | 通过 | 设备 UI 选择“导出到公共下载目录”，APP 报告成功 1 个 |
| MT 管理器读取 | 通过 | MT 管理器 2.26.14 中进入 `Download/文件传输助手`，UIAutomator 确认列出该文件；点选后 MT 打开文件操作界面 |
| 内容完整性 | 通过 | 导出文件 SHA-256 `34462f18c787ec9b86ba49bf89d5d6b9160aa85ab4bb6403f789cee31962b3ca`，与测试上传内容一致 |
| 服务停止 | 通过 | 从手机 UI 停止服务，随后 HTTP 健康请求失败 |
| 测试清理 | 通过 | 删除应用中的合成接收记录及公共下载目录中的合成副本；未改动其他文件 |
| 全盘权限 | 不需要 | APK 未声明 `MANAGE_EXTERNAL_STORAGE`；公共 Downloads 通过 MediaStore 发布 |

说明：已实测 MT 管理器可查看和打开公共下载路径中的文件。本次未触发或授予 MT 管理器自身的“所有文件访问”开关；此导出路径不依赖该开关。未使用用户个人文件。

## 自动化构建和回归

执行：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/package.ps1 -TestHost 192.168.10.127`

- `core:test`：77 项，76 passed / 1 skipped / 0 failed。
- `assembleDebug`、`lintDebug`：通过；Lint 0 errors、49 warnings。
- `node --check app/src/main/assets/app.js`、`python tools/test_browser_reliability.py`：通过。浏览器回归为离线网页 + host Java core，不替代 Android exporter 真机测试。
- APK 签名与包内版本身份校验：通过。
- APK：`artifacts/app-debug-V2.1.apk`，2,968,549 bytes。
- SHA-256：`b6f5c944581bd53eaa45c274cb2897c14ed09123228f82fbec479089a1d6f6b3`。

## 限制

- Android 9 及更早版本提示使用既有系统分享出口，不调用 MediaStore Downloads 的新接口。
- 批量导出只包括当前共享列表中的 `RECEIVED` 项；取消共享后的文件和 SAF 项不在批量导出范围。
- 导出为副本，重复导出会产生额外副本并占用空间；接收源文件不会被自动删除。
- Android 对其他应用的 app-specific `Android/data` 目录限制仍有效；此改动提供公共目录导出方案，不会改变系统授权策略。