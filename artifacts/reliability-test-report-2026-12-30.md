# 持续在线与可靠传输升级：V1.3 详细测试与交付报告

日期：2026-12-30（Asia/Shanghai）  
工程：`E:\ChatGPTCODE\电脑手机文件传输助手apk`  
结论：**代码与主机自动化验证通过，APK可编译且签名有效；Android安装/运行和真机后台验收尚未通过（未执行）。不得据此直接正式发布。**

## 1. 交付身份

- 最终APK：`E:/ChatGPTCODE/电脑手机文件传输助手apk/artifacts/app-debug-V1.3.apk`
- 包名：`com.lan.filetransfer`；版本：1.3 / 13；min26 / target35 / compile35。
- 文件大小：2,916,904 字节。
- SHA-256：`621afccbcfb1e3176180f12333197f3997a27bf0f6f61e54ed954f2c728abe21`。
- 生成时间：2026-12-30T10:43:47.2033634+08:00。
- APK v2签名验证通过；debug测试签名，不是正式发布签名。
- 没有推送GitHub/创建Release。原V1.1/V1.2测试产物保留。V1.2成功打包后最后修正了长服务状态的布局，再按成功包递增策略生成V1.3；失败的构建/验收候选不消费版本。

## 2. 实际修改文件

未引入生产依赖，未变更数据库schema、CI/CD或生产环境配置；未删除已有测试。保留Java/XML、SAF、12123、离线资源、Host/Origin/X-Lan-Request及原子元数据。

| 文件 | 实际修改 |
|---|---|
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/core/src/main/java/com/lan/filetransfer/core/TransferManager.java` | 新增持久任务、分块偏移确认、恢复、过期/孤儿清理、摘要与发布日志、下载记录/速度。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/core/src/main/java/com/lan/filetransfer/core/AccessControl.java` | 新增可选随机配对码、定时会话和轮换撤销；不记录凭据。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/core/src/main/java/com/lan/filetransfer/core/ServicePolicy.java` | 新增可在JVM测试的启停/网络/持锁策略。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/core/src/main/java/com/lan/filetransfer/core/AtomicFiles.java` | 新增原子替换，Windows短暂扫描锁有限退避，不降级为非原子移动。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/core/src/main/java/com/lan/filetransfer/core/SharedRepository.java` | 增加有稳定ID、可恢复且幂等的发布流程，保留原CRC/备份/租约机制。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/core/src/main/java/com/lan/filetransfer/core/TransferServer.java` | 新续传与授权路由、旧新上传共用两并发限制、revision响应、定位Range、逐项ZIP、活动事件。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/app/src/main/java/com/lan/filetransfer/TransferService.java` | 用户意图、双模式、统一快照、网络回调/热点扫描、恢复及串行资源所有权、通知。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/app/src/main/java/com/lan/filetransfer/AppState.java` | 接入任务/授权、SAF可用性短缓存、可定位文档优先及流式降级、统一状态。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/app/src/main/java/com/lan/filetransfer/MainActivity.java` | 运行模式/厂商指引/配对/任务中心菜单，速度与设备名，停止意图与DiffUtil。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/app/src/main/AndroidManifest.xml` | 保持原权限与前台服务类型，显式排除新系统数据迁移/备份。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/app/src/main/res/xml/data_extraction_rules.xml` | 新增备份与迁移排除，避免迁出配对信息/内部状态。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/app/src/main/res/layout/activity_main.xml` | 只调整状态行的权重与自适应高度，避免长网络错误挤出启停按钮。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/app/src/main/assets/app.js` | localStorage任务、两worker分块、暂停/取消/重试/刷新续传、速度/ETA、配对和401缓存清理。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/app/src/main/assets/index.html` | 增加配对、重试失败、清理已结束与续传说明入口。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/app/src/main/assets/app.css` | 兼容任务行/总进度操作在窄屏换行，不改变两栏主题。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/core/src/test/java/com/lan/filetransfer/core/ReliabilityTest.java` | 新增13项策略、任务恢复/临时文件/确认失败/授权与限流测试。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/core/src/test/java/com/lan/filetransfer/core/ReliableHttpTest.java` | 新增5项真实HTTP测试：授权、256MiB续传/重建、Range、ZIP与revision。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/core/src/test/java/com/lan/filetransfer/core/BrowserTestHost.java` | 仅测试用Java入口，运行同一生产TransferServer，不打入APK。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/tools/test_browser_reliability.py` | 无界面浏览器/HTTP测试客户端与有界Java测试进程管理；不是Python服务器。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/tools/package.ps1` | 成功才递增版本；自动化门禁、APK身份/签名检查、失败回滚版本状态。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/candidate-version.properties` | 最终versionName1.3/versionCode13；失败不消费版本。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/README.md` | 使用、模式与可靠传输设计/限制/构建。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/docs/API.md` | 当前接口、授权、状态码与二进制例外。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/docs/真机验收.md` | 20项未执行的设备验收步骤。 |
| `E:/ChatGPTCODE/电脑手机文件传输助手apk/docs/交付说明.md` | 同步当前版本、证据与未通过的正式发布门禁。 |

## 3. 关键设计与边界

### 后台和网络

- SharedPreferences只持久化用户启用意图/模式/可选配对码，不持久化伪运行标志。静态运行快照由真实绑定/网络/清理结果驱动，Activity和通知共用。
- 显式停止清除意图、NOT_STICKY、关端口/客户端、清理执行器/锁。仅用户开启状态允许sticky或网络恢复尝试，未实现开机启动、隐藏保活、强行停止后的自动恢复。
- 进程级串行控制通道协调旧服务清理与新实例绑定；网络事件合并350ms；15秒补充网卡扫描兼容热点地址变化。
- 智能省电空闲释放CPU/Wi-Fi锁；持续在线在有LAN地址时持锁，CPU锁有超时并周期续期。持续在线更耗电，系统限制仍生效。
- 通知活动数按当前HTTP连接统计（含短暂的列表/状态请求）；任务中心显示持久化文件任务。这不是精确的“正在写文件数”监控。

### 续传和事务

- 旧上传API不破坏；新协议：create(uploadId、大小、文件指纹) → 查询已确认offset → 带offset分块 → complete。
- 一个uploadId同一时刻只允许一个写者；旧新协议共享两个上传槽。网页也是两个worker；ZIP最多一个。
- 分块先顺序落.part/fsync，再原子确认任务偏移；中断/短包回滚到旧偏移；进程重建截断未确认尾部。不把流入socket的字节直接当已落盘字节。
- 完整长度后流式计算SHA-256；客户端可选给出期望摘要，不符不发布。COMMITTING日志+稳定共享ID解决移动/元数据/完成确认之间崩溃的幂等恢复；完成确认失败不能被当成取消删除。
- 过期/孤儿.part在启动或新建任务触发时清理，保留7天窗口；损坏任务保留原数据并告警，不清空整个任务中心。
- 浏览器localStorage保存任务元数据，不复制整个大文件。刷新后重新选择原文件继续；姓名/大小/mtime/首尾采样SHA-256用于匹配，不替代全文件摘要。
- 默认单块1MiB；服务端上限4MiB；流缓冲64KiB。测试中没有把数百MB文件装入堆内存。
- 下载任务记录的是HTTP响应传输，不保证浏览器已写入磁盘。下载续传由浏览器Range管理；页面关闭后不能自动恢复没有文件读取权限的上传。

### 下载、列表与访问控制

- RECEIVED用FileChannel.position定位；SAF优先定位，不能定位则重新打开并64KiB跳过前缀，远偏移可能很慢，长度未知返回明确错误。
- ZIP持租约预检，但逐项打开/复制/关闭，输入流峰值1；出错中断响应而不伪造完整ZIP。
- revision无变化时不反复全量SAF探测；SAF探测缓存30秒，修改用DiffUtil局部派发。授权/源变化可能延迟显示，实际读失败不标为完成。
- 授权默认关闭以保留可信LAN直接访问；启用后除静态页/health和配对入口外统一校验。32字节随机配对码，Cookie HttpOnly/SameSite=Strict、12小时、最多32会话；轮换撤销旧码和Cookie。进程重建Cookie会话丢失，需重新配对。
- 令牌不进URL/localStorage/日志；未把令牌塞进二维码，二维码仍是纯访问地址。HTTP不是加密，不适合公网或不可信网络；授权不主动中断已经开始的旧响应。

## 4. 实际执行命令

最终打包入口（后台执行，没有操作真实鼠标/剪贴板，没有可见浏览器窗口）：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/package.ps1 -TestHost 192.168.10.127
```

入口实际执行（完整路径在tools/package.ps1）：

```powershell
$env:JAVA_HOME='E:\LanTransferToolchain\jdk-21.0.9+10'
$env:ANDROID_HOME='E:\LanTransferToolchain\android-sdk'
& 'E:\LanTransferToolchain\gradle-8.11.1\bin\gradle.bat' @('core:test','assembleDebug','lintDebug','-PtestHost=192.168.10.127','--rerun-tasks','--console=plain','--max-workers=2')
node --check app/src/main/assets/app.js
python tools/test_browser_reliability.py
# aapt检查使用ASCII临时副本，规避Windows Unicode路径问题
apksigner.bat verify --verbose E:\LanTransferToolchain\release-check\app-V1.3.apk
aapt.exe dump badging E:\LanTransferToolchain\release-check\app-V1.3.apk
```

另实际执行：`adb devices -l`、`emulator -list-avds`、`emulator -accel-check`、无窗口/单guest核心/低优先级的软件模拟启动探测，以及V1.1/V1.3签名证书指纹对比（相同）。测试host使用本机真实NIC地址，因本机127.0.0.1连接曾重置；这是同机测试，不是两台实体设备互传。

## 5. JUnit实际结果

47项，46通过、1跳过、0失败。core测试JVM最大堆64MiB、测试fork1、ActiveProcessorCount2；Gradle最多2 worker，未声称CPU百分比硬限制。

| 测试类 | 总数 | 通过 | 跳过 | 失败 | 用时秒 |
|---|---:|---:|---:|---:|---:|
| CoreTest | 21 | 20 | 1 | 0 | 0.286 |
| HttpIntegrationTest | 7 | 7 | 0 | 0 | 10.301 |
| ReliabilityTest | 13 | 13 | 0 | 0 | 0.345 |
| ReliableHttpTest | 5 | 5 | 0 | 0 | 7.738 |
| SocketEnvironmentTest | 1 | 1 | 0 | 0 | 0.052 |

核心覆盖：文件名/中文/emoji/同名、路径穿越/真实路径、稳定ID、SAF只读权限、事务CRC与备份、临时文件短包回滚/清理/恢复、七天回收、双上传槽、同ID并发冲突、生命周期意图策略、持锁策略、摘要不符、发布/最终确认故障、配对轮换/过期、全部敏感路由401（含多种POST）、Range、ZIP、revision、端口占用与停止重启。

- 两个大文件场景均为**256MiB=268,435,456字节**：原上传/下载SHA对比；新分块上传在128MiB处重建仓库与任务管理器、余下续传、完整SHA验证、末段Range。
- 64MiB堆小于文件体积，构成流式处理证据。不是Android PSS/耗电/真实LAN吞吐测试。
- 符号链接实际创建用例在Windows权限受限时跳过，不能写为已实测通过；规范路径和目录穿越用例实际通过。
- 没有物理填满手机磁盘、真实SAF撤权或GB文件测试；相关代码检查不能替代实测。

## 6. Chromium实际联调

由**测试用Java入口运行同一TransferServer和TransferManager**；Python仅作客户端/浏览器驱动，不替代手机服务器。本轮最终9组通过，页面JavaScript异常0；刻意停服务/401带来的资源请求失败属于预期，已记录到结果JSON。

| 场景 | 结果 | 证据 |
|---|---|---|
| offline_assets_and_sample_sha256 | 已实测通过 | "Two-column UI and SHA-256 known-answer vector passed" |
| multi_file_two_workers | 已实测通过 | {"files": 3, "including_empty": true, "peak_simultaneous_chunk_requests": 2} |
| browser_download_sha256 | 已实测通过 | {"bytes": 8388608, "sha256": "7d212b9c884f5c77896de960ae17cc341cda43b14d6a971f34ca29ebd4badf7f"} |
| pause_refresh_reselect_resume | 已实测通过 | {"confirmed_before_refresh": 1048576, "same_upload_id": "d0a9768e-96c7-40d8-acf1-700cc433ca10", "bytes": 16777216} |
| service_stop_restart_resume | 已实测通过 | {"confirmed_before_stop": 2097152, "bytes": 16777216} |
| cancel_propagation | 已实测通过 | "Server cancellation acknowledged, part removed, never shared" |
| browser_selected_zip | 已实测通过 | "Two entries, native download, ZIP CRC verification passed" |
| pairing_and_rotation | 已实测通过 | "Unauthorized denied; HttpOnly cookie pairing worked; rotation revoked session" |
| responsive_and_runtime_errors | 已实测通过 | {"narrow_width": 390, "pageerrors": [], "expected_resource_errors_during_stop_auth": 3} |

- 上传时观测到最大同时2个分块请求；8MiB中文空格emoji文件、另一个8MiB文件和空文件均完成。
- 暂停→刷新→重选16MiB原文件，沿同uploadId从已确认偏移续传且最终SHA相同。
- Java服务停止→网页失败→同端口启动→重试16MiB，SHA相同；这是主机服务，不是Android Service场景。
- 取消等待后服务端确认为CANCELLED且.part清理，不出现完成共享项。
- 浏览器原生下载8MiB、两项ZIP原生下载与CRC验证通过。
- 授权启用/配对/轮换后401，网页清空缓存文件名；390px窄屏无页面横向溢出。
- Android状态行XML另有静态约束检查（自适应高度、status权重），**不是手机界面渲染实测**。

## 7. 构建/lint/签名

- `assembleDebug`实际成功；APK包名/版本、min26/target35/compile35与预期一致；签名v2验证成功。
- `lintDebug`实际成功：**0错误，35警告**，没有通过隐藏lint错误或删除测试制造通过。
- 警告分类：{"UseCompoundDrawables": 1, "NestedWeights": 1, "Overdraw": 2, "UsableSpace": 2, "SmallSp": 1, "SetTextI18n": 4, "HardcodedText": 23, "RtlSymmetry": 1}。以静态硬编码文案/布局可访问性等为主，保留在HTML/XML报告，不声称lint零警告。
- `node --check`成功；全部资源离线打包，不请求CDN/在线接口。

## 8. 本轮发现并修复的问题

1. NetworkRequest.Builder.clearCapabilities只在API30可用，与min26冲突：改兼容能力配置，lint重新通过。
2. Windows文件扫描可能短时占用原子备份目标：有限退避重试AccessDenied，仍坚持原子移动，不降级非原子覆盖。
3. 完成文件已发布但任务确认落盘失败：保持COMMITTING，可幂等重试，不能被误取消；故障注入测试通过。
4. 浏览器请求包装没有透传HTTP status：401时原先只提示、未清除旧缓存文件名，404重建任务分支也受影响。补充回归断言，旧代码确实失败，修复后最终浏览器门禁通过。
5. 长网络错误状态可能挤出手机启停按钮：status权重+自适应高度，保持原整体界面；静态检查通过，真机布局仍待验证。
6. 测试工具自身：Chromium CSP禁止wait_for_function内部eval，改自动化受控轮询，没有降低生产CSP；PowerShell原生命令stderr与UTF-8 XML读取问题已修复，打包失败会回滚候选版本。

## 9. 设备环境与未验证项

- `adb devices -l`实际返回无设备。
- 有API35 AVD `LanTransferApi35`，但`-accel-check`返回6：hypervisor driver未安装。
- 已静默尝试`-no-window -accel off`；模拟器约5秒退出1，明确提示当前版本不支持普通软件CPU模拟、要求硬件加速。未擅自安装系统驱动或开启特殊强制模式。实际日志见emulator-headless-probe.log。
- **APK未安装，Android Service/通知/WakeLock/WifiLock/锁屏/系统回收/Wi-Fi及热点切换/真实SAF提供方均未实测。**
- 生命周期策略的JUnit测试是纯Java状态策略；仓库重建是进程中重建对象，不能冒充Android杀进程恢复。
- APP手机端和独立电脑的真实局域网互传、手机PSS/耗电/长时间稳定性未测试。
- 仍受系统Doze、后台启动限制、OEM策略、路由器隔离和HTTP明文风险约束，不能保证“永不被杀”。
- 校验/原子发布阶段可能返回TASK_BUSY/COMMIT_IN_PROGRESS，不保证这一短暂阶段立即暂停/取消；网页以服务端最终确认状态为准，若已发布，不会伪报已取消，也不会自动删除正式文件。
- 本轮未新增建议中的SAF接收目录选择/批量导出或诊断文件导出UI；Received仍为APP专属目录，SAF用于共享源文件。没有申请MANAGE_EXTERNAL_STORAGE。

## 10. 验收清单

| 项目 | 状态 | 范围 |
|---|---|---|
| Java工程编译、固定12123、APK签名/版本 | 已实测通过 | 构建/字节码/主机服务 |
| 单/多文件、中文/空/256MiB文件与摘要 | 已实测通过 | 主机同一Java核心/浏览器 |
| 两并发上传/重复ID/偏移冲突/失败回滚 | 已实测通过 | JUnit+真实HTTP+Chromium |
| 暂停/刷新重选/服务重启续传 | 已实测通过 | 主机Java服务，非Android |
| 原子发布/最终确认失败/过期孤儿清理 | 已实测通过 | 故障注入/文件系统测试 |
| Range分段/SHA、逐项ZIP、批量下载 | 已实测通过 | 主机实际流式接口 |
| 配对、Cookie、轮换/到期、未授权路由 | 已实测通过 | Java/浏览器；不是加密链路 |
| 路径穿越与SAF/接收文件权限差异 | 已实测通过 | Java逻辑；真实SAF未验 |
| 真实符号链接逃逸创建用例 | 未验证 | Windows权限跳过；保留用例 |
| service意图/网络/持锁策略 | 已实测通过 | 纯Java策略，不代表OS回调 |
| Android前台服务/回调/模式/通知与资源释放 | 仅静态验证 | Java编译+lint；需设备 |
| 手机原生界面和二维码更新 | 仅静态验证 | 代码与XML，未安装渲染 |
| APK安装后启动/锁屏在线/ROM省电 | 未验证 | 真机门禁未通过 |
| Wi-Fi/热点切换、异常杀进程恢复 | 未验证 | 真机门禁未通过 |
| 物理磁盘耗尽/GB级/真实SAF撤权 | 未验证 | 保留具体设备步骤 |
| 手机与独立电脑局域网传输 | 未验证 | 当前只有同机真实NIC接口测试 |
| 正式发布 | 未验证 | 未发布，须补齐设备验收 |

## 11. 证据和下一步

- `artifacts/package-V1.3.log`、`artifacts/signature-V1.3.log`、`artifacts/apk-badging-V1.3.log`。
- `core/build/reports/tests/test/index.html`及JUnit XML；`app/build/reports/lint-results-debug.html`。
- `artifacts/browser-reliability/results.json`及`desktop.png`、`narrow.png`。
- `artifacts/android-environment-2026-12-30.json`、`artifacts/emulator-headless-probe.json/.log`。
- `artifacts/browser-access-revocation-regression.log`保留旧代码回归失败证据，最终通过结果以最新results.json为准。
- 安装与网络排查见README；逐项执行`docs/真机验收.md`D01-D20，记录型号/Android/ROM/时间/日志/摘要后才能讨论正式发布。

## 附录：JUnit用例逐项结果

- `CoreTest.rangeForms`：通过
- `CoreTest.corruptionWithoutBackupDoesNotSilentlyClear`：通过
- `CoreTest.interruptedTrashTransactionRestored`：通过
- `CoreTest.stableIdsPersistAndDoNotUseIndexes`：通过
- `CoreTest.invalidRanges`：通过
- `CoreTest.unshareDoesNotDeleteOriginal`：通过
- `CoreTest.leasePreventsMutation`：通过
- `CoreTest.autoRenamePreservesFinalExtension`：通过
- `CoreTest.formatSize`：通过
- `CoreTest.safReadOnlyButCanUnshare`：通过
- `CoreTest.metadataWriteFailureRollsBackFinalFile`：通过
- `CoreTest.canonicalTraversalRejected`：通过
- `CoreTest.filenameBoundPreservesEmoji`：通过
- `CoreTest.cleanChineseSpacesEmojiAndExtensions`：通过
- `CoreTest.abandonedUploadNeverPublishes`：通过
- `CoreTest.emptyFileIsARealSuccessfulFile`：通过
- `CoreTest.jsonRoundTripAndInvalidInput`：通过
- `CoreTest.cleanDangerousNames`：通过
- `CoreTest.corruptionRecoversLastValidBackup`：通过
- `CoreTest.symlinkEscapeRejectedWhenSupported`：跳过（Windows符号链接创建权限）
- `CoreTest.failedUploadCleansPart`：通过
- `HttpIntegrationTest.concurrentSafeAutoRename`：通过
- `HttpIntegrationTest.rawUploadProtocol`：通过
- `HttpIntegrationTest.connectionInterruptedUploadNeverPublished`：通过
- `HttpIntegrationTest.streaming256MiBUploadDownloadUnder64MiBHeap`：通过
- `HttpIntegrationTest.malformedAndTraversalRequestsDenied`：通过
- `HttpIntegrationTest.stopRestartDuplicateStartAndOccupiedPort`：通过
- `HttpIntegrationTest.healthHomeUploadListRenameRangeZipDelete`：通过
- `ReliabilityTest.unacknowledgedTailTruncatedOnCrashRecovery`：通过
- `ReliabilityTest.emptyPauseCancelAndExpiredCleanup`：通过
- `ReliabilityTest.corruptedTaskDoesNotEraseOtherRecords`：通过
- `ReliabilityTest.twoUploadSlotsAndSameIdCannotRace`：通过
- `ReliabilityTest.optionalAuthorizationSessionAndRotation`：通过
- `ReliabilityTest.disconnectedChunkRollsBackWithoutDiscardingConfirmedBytes`：通过
- `ReliabilityTest.crashBetweenAtomicRenameAndMetadataCommitRecovers`：通过
- `ReliabilityTest.userIntentAndNetworkRecoveryPolicy`：通过
- `ReliabilityTest.finalAcknowledgementFailureRemainsIdempotentlyRecoverable`：通过
- `ReliabilityTest.sessionExpiresWithoutLeakingAnyCredentials`：通过
- `ReliabilityTest.conflictingIdsOffsetBoundsAndFullHashValidation`：通过
- `ReliabilityTest.acknowledgedChunksSurviveRestartAndDuplicateCompletion`：通过
- `ReliabilityTest.legacyAndResumableShareTheSameTwoSlots`：通过
- `ReliableHttpTest.zipUsesOnlyOneOpenStreamAndRangeSeeksReceivedFiles`：通过
- `ReliableHttpTest.revisionPollingAndMutationsRemainOriginProtected`：通过
- `ReliableHttpTest.allSensitiveRoutesRequireAuthorizationAndRotationRevokesTickets`：通过
- `ReliableHttpTest.resumeAfterServiceStopIncludingZeroAndChineseNames`：通过
- `ReliableHttpTest.resumable256MiBAcrossRepositoryReconstructionUnder64MiBHeap`：通过
- `SocketEnvironmentTest.loopback100Connections`：通过
