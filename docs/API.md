# API

基址 `http://手机IPv4:12123`。JSON UTF-8；下载和 ZIP 为二进制。所有响应 `Cache-Control: no-store`；通用错误：

```json
{"success":false,"code":"明确错误码","message":"可理解的原因"}
```

## 安全

- 必须使用有效 Host（IPv4:12123，回环目的另允许 localhost 或 127.0.0.1 加 1–65535 数字端口）；拒绝伪造域名、跨源 Origin、跨站 Fetch Metadata。非 GET/HEAD API 必须 `X-Lan-Request: 1`。
- 除 `/`、`/app.js`、`/app.css`、`GET /api/health` 和 `POST /api/auth`，所有接口统一验证可选授权，包括 ZIP 一次性票据兑换。
- 新安装默认不设置配对码，可信局域网内可直接访问；设置非空4位数字后，除健康检查和配对入口外，请求需有效的 `lan_session` HttpOnly Cookie。手机配对码固定为4位ASCII数字，不能作为 Bearer 凭据或放入 URL；错误尝试按来源 IP 限制，5次失败后冷却60秒。不记访问码、会话令牌日志。
- POST `/api/auth`：JSON `{"token":"4位数字配对码"}`，返回 `{success:true}` 并设置 HttpOnly/SameSite=Strict/Path=/ Cookie。HTTP 下不能设置 Secure；只适用于可信 LAN。配对失败 401；来源 IP 触发限速返回 429；未设置配对码时该端点返回 409（AUTH_DISABLED）。配对码变更使旧 Cookie 失效。网页使用 `/api/health` 的 `authRevision` 判断会话是否已断开，并在 API 请求附带 `X-Lan-Auth-Revision`；版本不一致返回 401 `AUTH_CHANGED`。关闭配对码时，配对来源的文件和任务从公开接口隐藏，按 ID 也不能访问；重新启用后，已配对客户端可再次访问这些保留的数据。
- 不接受任意系统路径；下载和管理均使用共享项 UUID。文件名仅是单个名称，经过规范化、安全清理和同名自动编号。SAF 原文件禁止重命名/删除，只能取消共享。

## 手机接收文件导出

网页上传或分块任务完成时，手机 APP 在后台将新接收文件通过 MediaStore 流式复制至 `Download/文件传输助手`，保留原接收文件；复制结果显示于手机共享列表上方，不阻塞 HTTP 完成响应、不弹窗。单文件失败时，文件操作菜单提供再次导出。Android 10 以下无法静默写入公共 Downloads，需通过系统分享。

## 查询

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/health` | `{success,port:12123,authRequired,authRevision,installId}`，不返回文件名/地址等私有信息 |
| GET | `/api/status` | 运行快照、state、mode、地址、空间、activeTasks、revision、任务恢复警告；启用配对时需授权 |
| GET | `/api/devices` | `{success,enabled,devices:[{id,deviceName,address,port,lastSeen}]}`，启用配对时需授权；发现不可用时 `enabled:false` |
| GET | `/api/files` | `{success,files:[...],revision,warning}` |
| GET | `/api/files?revision=<上次revision>` | 未改变时 `{success:true,unchanged:true,revision}`，不重复探测全部 SAF |
| GET | `/api/transfers` | `{success,tasks:[...],active}`；所有有访问授权的 LAN 客户端共享任务列表 |
| GET | `/api/transfers/{uploadId}` | `{success,task}`，获取服务端确认偏移 |

授权开启时新导入的手机文档也会持久标为配对文件，关闭授权后隐藏。未获得持久读取授权时，只允许重新选取经 MediaStore 验证为本应用导出的指定下载项。

共享项有稳定 `id,displayName,size,mimeType,sourceType,addedTime,lastModified,available,canModify`（`/api/files` 另返回 `pairedTransfer`）。任务有 `uploadId,direction,peer,name,size,offset,inFlight,speed,state,error,updated,fingerprint,sha256`。`offset` 为确认字节；`inFlight` 为当前未确认分块字节（下载时为该响应已发送字节）；`speed` 为当前块/请求平均 B/s，结束置零。设备名由手机型号或客户端自报，不能当设备身份认证。

任务状态包括 WAITING、UPLOADING、PAUSED、FAILED、VERIFYING、COMMITTING、COMPLETED、CANCELLED；下载额外 DOWNLOADING。暂停、停止、刷新后的网页任务使用 paused/failed/needs-file，不自动成功。

## 分块续传（推荐）

1. POST `/api/transfers` JSON：

```json
{"uploadId":"客户端生成的UUID","name":"中文文件.bin","size":268435456,"fingerprint":"文件身份指纹","deviceName":"Windows"}
```

创建返回 201 `{success,task}`；同 uploadId、文件名/大小/指纹一致时幂等返回已有任务；冲突 409 UPLOAD_ID_CONFLICT。非负文件大小必须是安全整数（不大于 JS 安全整数上限）。正文为 JSON，最大 128KiB。

2. GET `/api/transfers/{id}`，以 `task.offset` 为准，不以浏览器上次进度条为准。
3. POST `/api/transfers/{id}/chunk?offset=<确认偏移>`，body 是原始字节，**Content-Length 必须精确**，单块 1..4194304 字节。成功 200 `{success,task}`（更新确认 offset，inFlight 和 speed 归零）。错位 409 OFFSET_MISMATCH，不覆盖已确认字节。临时文件丢失或长度小于已确认偏移时返回 409 PART_DAMAGED，需取消旧任务并重新上传。并发配额已满时返回 429。断开的分块截回旧 offset，不删除已确认数据。
   可选参数 `&ahead=1` 允许第二路提前发送紧邻的下一块，其偏移必须等于当前已确认位置或超前恰好 4 MiB。服务端全局只暂存一个预读块（最多 4 MiB，占用一个并发名额），上一块完成持久化后才写入并确认下一块。等待前一块超时或中断时按 GET 返回的 offset 续传。旧客户端无需修改。
4. POST `/api/transfers/{id}/complete` JSON `{}` 或 `{"sha256":"完整原文件的64位十六进制SHA256"}`。确认完整长度后流式计算摘要，再原子发布、提交共享元数据。成功 200；重复 complete 幂等。未完成 409；摘要不符 422 HASH_MISMATCH，不能出现在共享列表。
5. POST `/api/transfers/{id}/pause`、`/cancel`，JSON `{}`。暂停保留 part；取消先持久化取消，再移除 part，不发布记录。正在读当前块或校验时 409 TASK_BUSY，应终止连接、等待块回滚后重试。取消确认前不能显示已取消。已经完成的文件不能通过任务取消来删除，应调用共享文件管理 API。
6. 对 FAILED/PAUSED 任务重试：再次查询 offset，再 POST chunk/complete。刷新页面之后 File 权限丢失，网页要求重选同一原文件。

服务端会在初始化/新建任务时清理 7 天过期记录和孤儿临时文件；任务不存在返回 404 TASK_NOT_FOUND，应创建新任务从零开始。损坏任务保留原文件并提示，重复 id 返回 409 TASK_CORRUPTED。

## 兼容上传、下载与管理

- POST `/api/upload?name=<UTF-8 URL编码文件名>`：旧接口，一个请求一个原始文件，必须 Content-Length。201 返回 `{success,file}`。多个文件由浏览器两个并发请求完成，不接受 multipart。旧接口断开会清理临时文件，**不支持续传**。
- GET / HEAD `/api/files/{id}/download`：200 或 Range 206；`Accept-Ranges: bytes`、正确 Content-Length、Content-Type、RFC5987 文件名。单范围 `bytes=start-end/start-/-suffix`；错误 416 + Content-Range `bytes */size`。RECEIVED FileChannel 定位；SAF 不可定位时安全顺序跳过；未知长度返回 409 UNKNOWN_SIZE。失效/授权撤销返回 410 或明确 IO 错误，不崩溃。
- POST `/api/files/{id}/rename` JSON `{"name":"新名称"}`；POST `/delete` 或 `/unshare` JSON `{}`。RECEIVED 可以改名/删除；SAF 仅 unshare。读/ZIP 租约占用期间返回 409 FILE_BUSY；取消共享不删除物理文件。
- POST `/api/files/zip` JSON `{"ids":["UUID", "UUID"],"prepare":true}`：准备成功返回 `{success,url}`，60 秒有效、同样必须授权的一次性下载链接。GET 返回 `application/zip`，HTTP chunked。省略 prepare 则直接在 POST 响应流式输出 ZIP（属于 JSON 约定的二进制例外）。最多 100 项、最多 1 个 ZIP 并发；ZIP 输入流峰值 1。准备票据最多 8 个。

## 常用状态码

400 参数/协议错误；401 AUTH_REQUIRED/AUTH_CHANGED/PAIRING_FAILED；403 来源、路径或权限禁止；404 记录不存在；405 方法不支持；409 状态冲突/文件忙/端口占用；410 文件失效；411 缺少 Content-Length；416 无效 Range；422 摘要不符；429 并发/任务数限制；500 磁盘或授权 IO 错误；507 NO_SPACE。保留至少 1MiB 可用空间保护；磁盘/文件系统仍可能在检查后耗尽，流异常不会生成完成共享项。

installId 是首次安装随机生成的 UUID，用于跨链路匹配，不是身份认证凭据。ADB 客户端始终发送 Host 127.0.0.1:12123 兼容旧版。Origin 如存在必须等于 http:// 加 Host（忽略大小写）。
