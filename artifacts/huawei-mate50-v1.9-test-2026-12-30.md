# Huawei Mate 50 Pro / V1.9 真机验证报告

日期：2026-12-30（Asia/Shanghai）

## 设备与产物
- 设备：HUAWEI Mate 50 Pro，系统属性 `DCO-AL00`，EMUI 14.2.0，Android 12 / API 31。
- APK：`artifacts/app-debug-V1.9.apk`，versionName 1.9，versionCode 19。
- SHA-256：`8fbc551019f40e00f6711d1cc43d1a9385ec85e1bbc43e3ad44a8b2a8f9410a0`。
- 已通过 ADB 安装；PackageManager 实际回报版本 1.9 / code 19，安装时间 2026-12-30 16:45:41。
- 实机主界面截图：`artifacts/runtime/mate50-main-v19.png`。本机地址、二维码在服务运行时可显示；方式2说明完整可见。

## 本次功能与修复
- 局域网授权码为4位数字；旧长令牌在 AppState 初始化时迁移到新码；短码只用于配对，不可作为无限尝试的 Bearer 凭据。
- 按来源 IP 对错误配对尝试做冷却限制，成功配对以 HttpOnly Cookie 维持会话。
- 修复更新/异常回收后“用户启用偏好仍为真、服务实际未运行，但按钮显示停止服务”的状态矛盾。现在运行/启动按钮基于实际进程状态，未运行时可直接点启动。
- 顶部绿色区获得更多屏幕高度，连接说明不与共享列表区域重叠。
- 文件操作项提供“通过华为分享发送”，调用 Huawei Share 公开的 Android `ACTION_SEND` 内容 URI 集成路径；未使用私有 Binder。

## 自动化验证
命令：`powershell -NoProfile -ExecutionPolicy Bypass -File .\tools\package.ps1 -TestHost 192.168.10.127`
- Core JUnit：77 项，76 通过、1 跳过、0 失败。
- `assembleDebug`：通过。
- `lintDebug`：0 errors、49 warnings。
- `node --check app/src/main/assets/app.js`：通过。
- `python tools/test_browser_reliability.py`：通过。
- APK 签名校验：通过。

## Mate 50 Pro 实测
- V1.9 安装并启动主 Activity：通过。
- UI 状态恢复场景：持久化用户启用标记存在、服务实际已停止时，UI显示“服务未运行，请点击启动”和“启动服务”；点击启动后显示“服务运行中”和“停止服务”：通过。
- Android 系统分享/华为分享组件：设备安装 `com.huawei.android.instantshare`（13.0.0.065），可解析 `ACTION_SEND`。从 APP 菜单分享二维码后，华为分享界面成功显示由 APP `ShareProvider` 提供的 PNG 预览；其设备发现界面显示了附近 realme RMX8899 目标。为避免未经明确要求向另一台设备发送内容，本次未点选目标、未发起实际传输。
- HTTP 服务：在 Mate 50 Pro 上启动后，从同一局域网电脑请求 `http://192.168.10.51:12123`：
  - `GET /api/health`：HTTP 200，`authRequired=false`。
  - `GET /api/status`：HTTP 200，`running=true`，设备名 `HUAWEI DCO-AL00`，端口 12123。
  - `GET /api/files`：HTTP 200，共享列表为空，符合当前设备状态。
- 测试结束已通过 APP 停止服务；UI回到“服务未运行 / 启动服务”。
- 配对菜单实机显示“启用4位配对”；没有在用户设备上启用或更换访问码，避免改变其访问策略。4位格式、错误限制、Cookie 会话由 Core 测试和浏览器可靠性用例验证。

## 未验证及限制
- 未进行 Mate 50 Pro 到第二台 Huawei 设备的真实文件接收、哈希校验、断点续传验收；当前共享列表为空，且没有经用户指定的 Huawei 接收目标。
- 已实测 APP 的内容 URI 能由 Huawei Share 界面读取并预览二维码；文件项“通过华为分享发送”的实际二进制文件传输仍待双设备验收。
- Android/EMUI 会按系统策略显示安装来源与安全确认页；本次用户要求安装，APK最终安装成功，没有关闭设备安全设置。

## 结果
V1.9 APK构建、安装、APP启动、UI布局、服务启动/停止、局域网HTTP健康检查与 Huawei Share 内容 URI 预览均有真实证据。端到端跨设备文件传输未声称通过。
