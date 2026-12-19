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

平台企业管理员在「AI 引擎 → 机器人草稿」保存后点击发布。发布仅在平台保存名称、提示词、开场白快照。选择历史版本可预览、试聊或回滚。回滚追加一条发布记录，不改草稿。试聊使用所选版本提示词及引擎当前模型，尚未接入电话路由。
