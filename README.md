# 文件传输助手（app-files-trans）

Android Java 局域网文件传输应用源码。服务在手机进程内运行，固定 HTTP 端口为 12123，网页静态资源离线打包。

## 构建

需要 Android SDK Platform 35、Build Tools 35.0.0、JDK 21 和可联网的 Gradle 依赖缓存/仓库访问。

```powershell
.\gradlew.bat :app:assembleDebug :app:lintDebug
```

核心测试（Windows 可通过真实网卡地址运行）：

```powershell
.\gradlew.bat :core:test -PtestHost=<本机IPv4地址>
```

## 本包内容

- `app/`：Android Java/XML、前台服务、SAF、二维码和离线网页。
- `core/`：纯 Java HTTP 服务、共享文件仓库及 JUnit 测试。
- `artifacts/app-files-trans-debug.apk`：本轮构建的 debug APK（debug 签名）。
- `artifacts/apk-test-report-2026-12-29.md`：详细测试报告。
- `artifacts/apk-test-run-2026-12-29.log`：Gradle 测试、构建及 lint 执行日志。

**验收边界：** 核心 HTTP/JVM 测试和 APK 构建通过；测试环境没有在线 Android 设备，模拟器启动失败，因此本包中的 APK 尚未完成 Android 安装和设备运行验证。它不是生产签名版，也不应标记为完整设备验收通过。
