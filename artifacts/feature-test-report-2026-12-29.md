# 文件传输助手新增功能全面测试报告

- **测试日期**：2026-12-29（Asia/Shanghai）
- **测试对象**：当前工作区源码及 `app/build/outputs/apk/debug/app-debug.apk`
- **测试目标**：近期提出的传输速度/设备名、暂停与断点续传、重启后续传、两端传输状态同步与记录清除、手机端“方式2”布局、移除左上角“120”、读取手机全部文件等需求。
- **结论**：Android 工程构建及核心 Java HTTP 集成测试通过；但新增需求并非全部已经实现。尤其是**断点续传/暂停、设备名、对端实时传输过程、全文件访问授权**在当前源码中没有对应完整实现，因此不能判定新增功能整体验收通过。Android APK 未装到运行中的设备/模拟器，手机界面和权限流程无法做真机结论。

## 1. 测试环境与边界

| 项目 | 结果 |
|---|---|
| OS | Windows（项目目录位于 `E:\ChatGPTCODE\电脑手机文件传输助手apk`） |
| Java | `E:\LanTransferToolchain\jdk-21.0.9+10` |
| Gradle | 8.11.1 |
| Android SDK | `E:\LanTransferToolchain\android-sdk`，compile/target SDK 35 |
| 当前 IPv4 | `192.168.10.127/24` |
| ADB | SDK 内 adb 可运行；`adb devices -l` 返回设备列表为空 |
| Android 运行实例 | 无连接设备、无运行中的 emulator 进程 |
| 浏览器 | 本轮未对已运行的 Android 网页服务执行 Chrome/Edge 端到端操作 |

本轮 JVM HTTP 测试将 `TransferServer` 绑定至电脑网卡地址 `192.168.10.127:12123`。这证明桌面 JVM 中的共享核心服务器和接口行为，不等价于 APK 在 Android Service 中运行，也不证明手机 Wi-Fi 到电脑的真实链路。

## 2. 自动化测试结果

### 2.1 Gradle/JUnit

通过命令：

```powershell
$toolchain = Get-Content 'E:\LanTransferToolchain\env.json' | ConvertFrom-Json
$env:JAVA_HOME = $toolchain.java
$env:ANDROID_HOME = $toolchain.sdk
$env:PATH = "$($toolchain.java)\bin;$env:PATH"
$argsList = @(':core:test', '-PtestHost=192.168.10.127', '--no-daemon', '--console=plain')
& $toolchain.gradle @argsList
```

结果：**29 项测试中 28 项通过、1 项跳过、0 项失败**。

| 测试套件 | 总数 | 通过 | 跳过 | 失败 | 覆盖概要 |
|---|---:|---:|---:|---:|---|
| `CoreTest` | 21 | 20 | 1 | 0 | 文件名清理、中文/空格/emoji、多扩展名、自动重名、路径穿越、Range、稳定 ID、SAF 只读、取消共享不删源文件、持久化恢复、上传中断与 `.part` 清理 |
| `HttpIntegrationTest` | 7 | 7 | 0 | 0 | 首页/健康检查、上传/列表/重命名/Range/ZIP/删除、畸形路径拒绝、断连上传不发布、重复启动/停止重启/端口冲突、并发同名上传、256 MiB 流式传输和 SHA-256 |
| `SocketEnvironmentTest` | 1 | 1 | 0 | 0 | 100 次 HTTP socket 循环连接 |

`symlinkEscapeRejectedWhenSupported` 因当前 Windows/测试环境的符号链接能力检查而跳过；这不是通过证据，符号链接逃逸在本轮没有被实际覆盖。

首次未指定测试绑定地址时，测试环境对 `127.0.0.1` 的连接出现 reset，导致 5 项 socket/HTTP 用例失败。将测试目标切换为本机已确认的 `192.168.10.127` 后，29 项结果如上全部通过（含 1 项跳过）。故报告采用明确绑定地址后的有效结果，并保留该环境差异，不把首次失败隐藏成应用回归或忽略不提。

### 2.2 Android 编译与 Lint

通过命令：

```powershell
& $toolchain.gradle @(':app:assembleDebug', ':app:lintDebug', '--no-daemon', '--console=plain')
```

结果：`BUILD SUCCESSFUL`，Debug APK 成功生成，Lint 任务成功（没有阻断构建的错误）。Lint HTML 当前报告 **38 条 warning**，因此不能描述为“Lint 零告警”。本轮未逐条修复这些既有/非阻断告警。

APK：`E:\ChatGPTCODE\电脑手机文件传输助手apk\app\build\outputs\apk\debug\app-debug.apk`  
大小：2,888,885 bytes  
SHA-256：`3497F60136190B73B82944BFA87530A2DD62A8EDF52C29B4447F590C23E0F668`

### 2.3 Android 本地单元测试任务

通过命令：

```powershell
& $toolchain.gradle @(':app:testDebugUnitTest', '--no-daemon', '--console=plain')
```

结果：Gradle 成功；Android app 模块当前没有本地 JVM 测试源（`NO-SOURCE`），因此这不是额外的 Android 业务断言覆盖。核心逻辑测试仍由 `:core:test` 承担。
### 2.4 Web JavaScript 语法

通过命令：

```powershell
node --check app/src/main/assets/app.js
```

结果：退出码 0。该项只验证 JavaScript 语法，不验证 DOM 交互、浏览器网络请求或视觉布局。

## 3. 新增功能逐项验收

| 功能 | 当前证据/表现 | 判定 |
|---|---|---|
| 网页上传速度 | `app.js` 使用 `XMLHttpRequest.upload.onprogress` 按当前文件已传字节与耗时计算速度，并更新本地上传任务行。现有自动化用例未驱动浏览器 DOM 验证显示值。 | **静态验证；浏览器交互未验证** |
| 手机端传输速度 | 当前 Android 主界面/共享列表没有活动传输任务速度显示，也没有服务端统一传输状态模型可供手机读取。 | **未实现/未通过** |
| 对方设备名称 | 当前上传请求/API/共享记录没有对方设备名字段或识别/呈现流程。 | **未实现/未通过** |
| 暂停上传 | 网页只有等待/上传中任务取消；没有 pause/resume 控件或保留 offset 的暂停协议。 | **未实现/未通过** |
| Wi-Fi 断开后续传 | 上传走普通 `POST /api/upload`，失败时 `.part` 临时文件清理；没有上传 session、持久 offset、分块写入或恢复查询 API。 | **未实现/未通过** |
| 服务停止后重启续传 | 已验证服务器停止/端口释放/重新启动可工作，但这不是续传。上传中断测试断言残片不进入共享列表，Core 测试还明确验证失败上传清理 `.part`。 | **服务重启通过；传输续传未实现/未通过** |
| 对端实时显示传输过程 | 当前没有服务端活动传输注册表/SSE/WebSocket/长轮询事件；网页刷新列表的定时器为 3 秒，手机端周期刷新共享列表。它们只刷新文件清单，不呈现对端实时传输任务进度。 | **未实现/未通过** |
| 取消/删除后对端立即移除传输记录 | 目前没有对端传输记录可供同步清除。文件列表依靠轮询刷新，不是即时推送；列表变化可能在下一轮刷新才看到。 | **即时记录同步未实现/未通过** |
| 手机“方式2”文字布局 | XML 中该文案是 wrap-content 的独立 TextView，顶部区域处于 ScrollView，静态结构具备换行/滚动条件；没有可运行的 Android 屏幕截图或尺寸遍历。 | **仅静态验证；小屏/字体缩放/横屏未验证** |
| 左上角“120”移除 | 当前 `activity_main.xml` 中无该文案。 | **静态验证通过** |
| 选择手机全部文件 | 当前使用 `ACTION_OPEN_DOCUMENT` + `EXTRA_ALLOW_MULTIPLE`，属于系统文档选择器授权的用户选取文件；Manifest 没有 `MANAGE_EXTERNAL_STORAGE`，代码没有跳转“允许访问所有文件”设置或全盘文件访问授权流程。 | **全文件访问需求未实现；SAF 多选静态验证** |

## 4. 已实际覆盖的传输与异常场景

1. **256 MiB 上传/下载**：通过 64 MiB 最大堆的测试 JVM 流式传输，下载字节总量正确且 SHA-256 一致；这是桌面 JVM 核心服务测试，不是 Android 手机实测。
2. **HTTP Range**：合法 Range 分段返回 206 并拼接校验；非法 Range 返回拒绝响应，覆盖在核心集成测试中。
3. **上传中断**：连接提前关闭后没有将残缺文件发布到共享列表，临时文件被清理。
4. **停止/重启与固定端口**：验证重复 start 不造成多实例；端口占用返回 `PORT_IN_USE`；服务关闭后可重启并继续使用 12123。
5. **并发同名上传**：两个并发上传获得不同稳定 ID，文件名自动区分。
6. **安全边界**：畸形/编码穿越 URL、未知 ID、错误 HTTP method 被拒绝；符号链接测试受环境限制跳过。
7. **SAF 权限差异**：纯 Java 核心模型验证 SAF 文件只读、可取消共享；没有 Android 系统 picker/权限撤销的真机验证。

## 5. 未完成的真实设备测试

由于 `adb devices -l` 没有任何设备，以下均**未验证**：

- APK 安装、首次启动、通知权限弹窗、前台 Service 通知和停止动作；
- Android 系统“允许访问所有文件”设置授权/撤销流程（当前功能本身尚未实现）；
- 实际 Wi-Fi/热点下 `http://手机IP:12123` 访问、网卡切换、锁屏/后台运行；
- 两台真实设备同时传输、对方设备名识别、暂停/恢复及停止服务后的恢复；
- Android 小屏/横屏/字体放大时“方式2”是否与共享区重叠；
- Chrome/Edge 拖拽上传、速度显示、对端同步、取消/删除即时清除及控制台错误；
- Android 设备上的 256 MiB 或更大文件传输与耗电/存储空间不足行为。

## 6. 综合结论与建议

- **通过**：工程可构建；核心 Java HTTP 服务的当前接口测试通过；64 MiB heap 下 256 MiB 流式传输校验通过；JS 语法检查通过；“120”源码已移除。
- **未通过/缺失**：用户提到的“暂停并在服务重启后续传”“对方设备名”“两端实时传输过程与取消/删除即时清除”“允许读取设备全部文件”目前没有足够代码实现，不能用已有上传进度条、定时文件列表刷新或普通服务重启用例代替验收。
- **未验证**：真实 Android 安装运行、页面视觉布局和局域网双端流程，因无 ADB 设备/模拟器而未测。
- **交付判定**：当前 APK 具备已实现的基础局域网文件传输能力，但**不满足全部新增功能验收**。若要达成新增需求，需要先补齐持久化分块上传 session/offset、恢复协议、服务端活动任务状态和设备标识模型、对端状态推送/轮询 API、Android 全文件访问授权设置流程（并保留 SAF 回退），然后再对真机/浏览器执行端到端测试。

## 7. 主要证据文件

- JUnit XML：`core/build/test-results/test/TEST-com.lan.filetransfer.core.CoreTest.xml`、`TEST-com.lan.filetransfer.core.HttpIntegrationTest.xml`、`TEST-com.lan.filetransfer.core.SocketEnvironmentTest.xml`
- Lint：`app/build/reports/lint-results-debug.html`
- APK：`app/build/outputs/apk/debug/app-debug.apk`
- 核心 HTTP 服务：`core/src/main/java/com/lan/filetransfer/core/TransferServer.java`
- 网页上传：`app/src/main/assets/app.js`
- Android 导入逻辑：`app/src/main/java/com/lan/filetransfer/MainActivity.java`
- Android 界面：`app/src/main/res/layout/activity_main.xml`
