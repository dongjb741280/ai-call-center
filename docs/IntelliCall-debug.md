# IntelliCall-Pro 单项调试

在 IntelliCall-Pro 和 voxai-admin 的运行环境中配置相同的随机 INTELLICALL_TOKEN。不要将令牌写入前端或提交到仓库。引擎默认仅监听本机，跨主机部署需配置 INTELLICALL_BIND，并通过受控 HTTPS 地址设置平台端 INTELLICALL_URL（默认 http://127.0.0.1:8088，不带尾斜杠）。

在 IntelliCall-Pro/services/orchestrator 目录执行 `uv run --locked python -m intellicall.debug_api`。此入口不订阅 ESL，不会接管电话。启动 voxai-admin 和前端后，使用平台企业（companyId=1）账号打开 AI 引擎页面的 IntelliCall-Pro 调试。未配置令牌时平台拒绝转发。

平台 POST /voxai-admin/admin/engine/debug/{operation} 使用登录身份，转发至引擎 POST /v1/{operation} 并添加 Bearer 认证。请求和响应均为 JSON，平台响应额外包装在 CommonResponse.data 中。

| operation | 请求字段 | 响应字段 |
|---|---|---|
| chat | text，最多 500 字符 | text，单轮回复，无电话工具 |
| tts | text，最多 500 字符 | audio，Base64 WAV，可试听 |
| asr | audio，Base64 WAV，最多 20 秒 | text，脱敏转写 |

WAV 使用 16 kHz 单声道 16 位 PCM。每种能力每进程同时执行一个请求。默认使用引擎现有模型配置，语音服务可配置 INTELLICALL_ASR_URLS 和 INTELLICALL_TTS_URLS，文本对话使用 INTELLICALL_LLM_MODEL 和 Anthropic 服务配置。调试内容可能发送至配置的外部模型服务，仅使用测试数据。

本机 macOS 的 SciPy 1.15.3 加载 _spropack 失败时，可用已验证的隔离依赖启动，执行 `uv run --locked --with scipy==1.13.1 --with numpy==1.26.4 python -m intellicall.debug_api`。本地 CPU 模型首次加载可能超过一分钟，平台读取超时设为 180 秒，部署时需同步检查反向代理超时。

### 查询模型配置与忙闲状态

调试窗口打开、点击刷新状态或单次调试结束时，平台通过 GET /voxai-admin/admin/engine/debug/capabilities 请求引擎 GET /v1/capabilities。接口沿用调试权限及 Bearer 认证，返回协议版本和 chat、tts、asr 的名称及忙闲状态。远程语音副本只显示接入方式，隐藏后端地址。空闲表示当前进程没有执行该类调试请求，模型可用性仍需通过实际调试确认。

### 机器人发布与回滚

新库按顺序执行 [草稿表](sql/ai_bot_draft.sql) 和 [版本表与发布编号](sql/ai_bot_release.sql)。已建草稿表的环境只执行第二份一次，升级后端前先迁移。旧草稿默认未发布。

平台企业管理员在「AI 引擎 → 机器人草稿」保存后点击发布。发布仅在平台保存名称、提示词、开场白快照。选择历史版本可预览、试聊或回滚。回滚追加一条发布记录，不改草稿。试聊使用所选版本提示词及引擎当前模型，呼入路由需单独绑定发布版本。

### 呼入路由接入

部署后端前，先迁移机器人草稿和发布表。呼入路由子码的日程配置新增「AI 机器人」类型。选择已发布机器人版本，并指定同一企业的转人工技能组。路由值固定为 bot UUID@releaseNo，放音值字段在该路由类型下保存兜底技能组 ID。运行时从发布快照载入提示词和开场白，不能选未发布草稿。

在 voxai-call 环境安全配置 `intellicall.apiUrl`、`intellicall.token`、`intellicall.eventToken`、`intellicall.media.allowedHosts`、`intellicall.media.allowInsecure`。令牌不得提交到仓库。生产仅允许 WSS，允许主机列表只填媒体代理主机名。开发环境直连 ws 时，仅对本机 127.0.0.1 / localhost 开启 allowInsecure。

IntelliCall-Pro 配置 `INTELLICALL_TOKEN`、`INTELLICALL_MEDIA_BASE=wss://媒体代理主机`、`INTELLICALL_EVENT_URL=http://voxai-call:服务端口/voxai-call/internal/ai/events` 和独立的 `INTELLICALL_EVENT_TOKEN`。WSS 由 HTTPS 反向代理终止，代理必须支持 WebSocket Upgrade，并把根路径下的 `/m/{ticket}` 转发到引擎 8088。媒体地址主机必须与 voxai-call 白名单完全一致。

接入后 FreeSWITCH 客户腿启动 `mod_earshot`，模型运行和音频播放由 IntelliCall-Pro 处理。转人工时先断开媒体，voxai-call 再进入配置技能组。媒体失效、会话异常或引擎不可用均走同一技能组兜底。创建会话后 15 秒内媒体未接入时，引擎回调 `session.closed` 并注明 `media_timeout`，平台停止媒体流并转人工。若兜底组已停用、缺失或属于其他企业，平台挂断该通话。客户正常挂机只清理会话。

Python 回调暂时失败时，IntelliCall-Pro 会对转人工、结束、会话故障和关闭事件使用原 eventId 重试，平台按 eventId 幂等。该发件箱当前是进程内存，重启后不能保证补发。

引擎启动后会在后台预热 ASR/TTS。模型预热未完成、媒体地址未设置或平台事件回调地址 / 令牌缺失时，`/readyz` 返回 503，呼入会话创建也返回 503，voxai-call 会转入人工兜底。只有 `/readyz` 返回 200 后才应把节点加入 AI 路由。

首期限制包括单企业平台管理员管理的发布机器人、VDN 日程路由和整句 ASR/LLM/TTS。当前会话状态存于引擎进程内存，进程重启会丢失会话。首期没有承诺语音打断、跨实例续接和外呼接入。请先用测试号码完成话音、插话、转人工、挂机、引擎断开及多并发实测，再逐步放量。
