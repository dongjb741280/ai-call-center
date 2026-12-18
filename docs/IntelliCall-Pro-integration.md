# IntelliCall-Pro 与呼叫平台融合方案

基于呼叫平台 a1a47b3、IntelliCall-Pro 16d3b20 及相邻前端工作区的静态阅读。本文用于技术评审，所有 /v1 路径、表结构、阈值和阶段目标均为提案。尚未验证现场 FreeSWITCH 模块、GPU 容量或真实通话效果。本文将 asp 理解为 ASR。

## 1. 决策与首期范围

把 IntelliCall-Pro 部署为独立 Python 服务。同一服务提供整通 AI 对话和单项 ASR、LLM、TTS 能力。语音通话默认使用整通会话，平台只发起一次会话。在线调试、文本对话和单次试听走单项接口。模型调用、断句、提示词组装、工具选择、语音合成均留在 Python。

运营人员在平台创建机器人，选择模型、音色、开场白和兜底技能组，调试后发布，再把机器人绑定到呼入号码的时段路由或按键。客户要求人工时，原客户通道进入现有技能组，坐席收到脱敏对话摘要。运营人员可从通话记录追溯实际配置版本和转接原因。

首期限定一个试点企业、一个呼入号码、一组已验证的模型和一个人工技能组。先跑通正常对话、主动转人工、异常兜底和客户挂断。知识库、自动质检、业务写操作、外呼批量放量单独验收。

## 2. 源码依据与改造点

引擎路径相对于 IntelliCall-Pro/services/orchestrator/src/intellicall/。

| 现有实现 | 对融合的影响与处理 |
|---|---|
| main.py:72–99 订阅 ESL，收到 CHANNEL_ANSWER 即按 Unique-ID 建任务，启动 earshot 和录音 | 新增独立 service 入口，完全跳过 FSPool 和录音初始化。保留 standalone 供独立测试。同一 FS 集群禁用原自动接听进程，避免处理坐席腿和普通电话 |
| main.py:92–157 将 FS UUID 当 call_id，转人工执行 uuid_transfer，ended 分支仅退出循环 | 分离业务通话、客户腿、AI 会话三个 ID。引擎仅请求动作，平台负责执行及确认结果，退出循环不能当作已挂断 |
| main.py:159–185 按静音约 0.8 秒或单段 8 秒切分，整段识别、整句合成 | 首期沿用分段方式。现有 6 秒提示、30 秒结束按空识别累计，改成基于单调时钟的有效静默时长，排除推理与播放等待 |
| media.py:16 起，8087 的 native WebSocket 双向传二进制，按 3200 字节下发，未连接时返回 False | 保留分帧，新增鉴权和就绪屏障。当前 _speak 未检查返回值，连接未建立时开场白可能丢失 |
| speech_clients.py、scripts/asr_server.py、scripts/tts_server.py（后两者位于仓库根目录下） | 复用本地模型或 HTTP 副本。原 /transcribe 收单声道 16 kHz float32，/synthesize 收 text 返回 16 kHz int16。电话 PCM 需转换，不能原样送 ASR |
| adapters.py:64 起、graph.py | ClaudeLLM 已绑定转人工、挂断和查询工具，LangGraph 使用 InMemorySaver。按版本构建适配器，以 sessionId 隔离检查点，结束后清理。首期禁用未经业务授权的查询工具 |
| pii.py、rag.py、qa.py、recording.py | 复用脱敏逻辑并覆盖回复、摘要和日志。知识检索完成企业隔离前关闭。质检后续异步执行，平台统一决定录音策略 |

平台侧现有入口如下。

- voxai-common 的 AiEngine 和 AiEngineMapper.xml 读写 cc_ai_engine。前端 src/views/admin/AiEngine.vue 以 aiType=1 显示 TTS，其余显示 ASR，含 MRCP profile。保留原记录和路由，新增服务类型页签，禁止把 LLM 填入旧枚举。
- voxai-admin 的 AdminController 已有 engine 列表、保存和删除。新接口沿用登录与权限框架，企业身份取自登录上下文。读写、发布、删除都以 companyId 和资源 ID 联合校验。旧 Mapper 存在按 id 删除的语句，上线前核对服务层归属校验。
- voxai-call 的 VdnHandler 有时段和按键两条分支，已有技能组、IVR 等类型。新增命名路由 AI_BOT，核对字典后分配未占用编码，两处分支共用 AiSessionHandler。转人工复用现有 callInfo.setGroupId 和 groupHandler.hander(callInfo, groupInfo, deviceId)。
- TransferIvrHandler 经 HTTP 调用 voxai-ivr，IvrExecutor.callback 回传转接结果。后续新增 AI_BOT 转接类型，先结束 IVR 收号、放音再交给 voxai-call。TaskTransferHandler 后续增加客户接通后转机器人，沿用呼出任务的失败统计。

## 3. 运行链路

```mermaid
sequenceDiagram
    participant A as web / admin
    participant C as voxai-call
    participant F as FreeSWITCH
    participant E as IntelliCall-Pro
    participant M as 模型服务
    A->>E: 校验并预加载机器人版本
    E-->>A: READY + 配置摘要
    A->>C: 发布版本指针，经平台配置缓存
    F->>C: 呼入，命中 AI 路由
    C->>E: 创建会话，锁定版本
    E-->>C: sessionId + 一次性媒体地址
    C->>F: 在客户腿启动 earshot
    F->>E: 建立双向 WebSocket
    E-->>C: media.ready
    E->>F: 开场白音频
    loop 每轮对话
        F->>E: 客户语音
        E->>M: ASR → LLM → TTS
        M-->>E: 合成音频
        E->>F: 分帧播放
        E-->>C: 脱敏轮次事件
    end
    E->>C: transfer.requested
    C->>F: 停止 AI 媒体并确认
    C->>C: 校验客户腿，进入 ACD
    C->>E: 结束 AI 会话并回传动作结果
```

### 标识和控制权

| 字段 | 来源和用途 |
|---|---|
| companyId / callId | 平台企业和业务通话，用于授权与话单关联。跨语言 ID 按字符串传输 |
| deviceId / mediaHost | 当前客户腿对应的 FS UUID 和节点。联调时比对 Unique-ID，禁止使用业务 callId 发送媒体命令 |
| sessionId / attemptId | 引擎会话 ID 和平台本次进入机器人节点的唯一 ID。同一通话再次进入生成新 attemptId，重试沿用原值 |
| botId / version / digest | 已发布的不可变快照。通话中禁止读取最新草稿 |
| eventId / seq / turnId | 回调去重、顺序恢复和取消过期合成结果 |

平台维护 PREPARING → WAIT_MEDIA → ACTIVE → DETACHING → CLOSED。CLOSED 仅代表 AI 结束，人工通话可继续。客户挂断从任意状态进入清理流程。按客户腿串行处理回调、超时与挂断，Redis 使用带版本的条件更新，数据库以唯一键保护重复提交。禁止阻塞 ESL 事件线程等待模型。

### 媒体落地

1. 使用 FsListen 对应节点连接发送与 main.py 一致的 earshot <deviceId> start <mediaUrl> codec=l16 rate=16000 proto=native vad=on vad_barge=on。地址由受信服务分配，平台限制到登记的媒体域名。先实测模块安装、停止命令、缓冲清除、字节序和 8 kHz 电话重采样。
2. 8087 收到有效一次性票据后绑定 sessionId，仅允许一个活动连接。拒绝任意路径和未授权 metadata 回退。启用 WSS 或受控内网 TLS 代理，访问日志隐藏票据。媒体连接必须回到创建会话的实例，使用实例专属地址或网关路由表。
3. 就绪后才播放开场白。保留 100 ms 分帧，增加有界收发队列、发送失败处理和播放节奏控制。vad_barge=on 只能作为模块能力，仍需验证旧音频是否清空。插话时递增 turnId，取消推理或丢弃旧结果，禁止旧回复续播。
4. 转人工前冻结输出、解除媒体、确认无残余放音，再进入队列。若停止失败，关闭引擎端连接并核验 FS 媒体状态。仍未解除时禁止桥接坐席，执行已验证的故障提示与结束策略，告警并记录原因。

## 4. 配置与发布

| 页面 | 平台管理项 | 引擎执行或校验 |
|---|---|---|
| 引擎服务 | 服务标识、环境、允许企业、并发额度、健康状态 | 报告协议版本、可用模型、媒体格式、剩余容量 |
| ASR | 模型、语言、热词集、断句参数 | FunASR 或远程副本，校验热词生效范围 |
| LLM | 模型、温度、输出上限、超时、凭据引用 | 首期 Claude 适配器，按配置构造客户端 |
| TTS | 模型、音色、语速、试听 | CosyVoice 合成和重采样 |
| 机器人 | 三个模型配置、提示词、开场白、静默策略、最大轮数、允许动作 | 运行对话图，返回受限动作 |
| 路由与兜底 | 号码、时段、按键、技能组、非工作时间分支 | 仅收到允许的动作名称，无权指定分机 |
| 会话记录 | 企业、话单、轮次、耗时、结束原因、人工结果 | 生成脱敏事件和实际可得的用量 |

当前远程 TTS 只传 text，ASR 只传采样数据。首期仅开放能力查询确认的选项。需要不同音色或热词时先按独立预配置副本路由，后续扩展副本协议。禁止每通修改进程环境变量。API Key 由平台写入密钥服务，引擎通过受限身份解析 secretRef，前端只显示掩码。

建议新增以下逻辑表，均按现有 MyBatis 风格实现，发布前补齐目标数据库迁移与回退脚本。

| 表 | 关键字段与约束 |
|---|---|
| cc_ai_service | company_id, service_code, endpoint_ref, protocol_version, max_sessions, status，企业内编码唯一 |
| cc_ai_profile | company_id, kind, provider, model, params_json, secret_ref, revision，乐观锁更新 |
| cc_ai_bot | company_id, name, draft_json, active_version, status，草稿和生效版本分离 |
| cc_ai_bot_version | company_id, bot_id, version, snapshot_json, digest, publish_status, publisher，企业、机器人、版本唯一 |
| cc_ai_session | company_id, call_id, device_id, attempt_id, session_id, bot_id, version, owner, state, end_reason, started_at, ended_at，attempt_id 唯一，按企业和话单索引 |
| cc_ai_turn | session_id, turn_id, masked_input, masked_reply, asr_ms, llm_ms, tts_ms, usage_json, interrupted，按会话和轮次唯一 |
| cc_ai_event_inbox | session_id, event_id, seq, action_status, retry_at，事件唯一，待处理任务可恢复 |

发布时解析所有模型引用并固化非敏感参数，平台单独保留技能组映射。引擎校验模型、密钥、音色与容量，返回相同摘要和 READY 后平台事务切换 active_version 并刷新缓存。失败保留旧版。仅向已加载对应摘要的实例分配会话。新实例从受控配置接口恢复版本。旧版本待引用归零后释放。回滚复用同一发布流程，紧急停用时单独决定是否终止存量会话。

## 5. 服务契约草案

采用内网 HTTPS 和服务身份认证。首期使用 HTTP 回调传低频业务事件，音频专用 WebSocket。Java 和 Python 共享 OpenAPI 与事件 JSON Schema，禁止跨项目直接写业务表。

| 方向 | 路径 | 语义 |
|---|---|---|
| admin → 引擎 | GET /v1/capabilities，GET /readyz | 能力列表、依赖可用性和接单状态 |
| admin → 引擎 | PUT /v1/companies/{companyId}/bots/{botId}/versions/{version} | 相同摘要重试幂等，不同摘要返回 409 |
| admin → 引擎 | POST /v1/asr，/v1/chat，/v1/tts | 分别接收受限时长 WAV、消息数组、文本，返回文本 JSON、回复 JSON、WAV。携带授权配置引用，调试禁用电话动作 |
| call → 引擎 | POST /v1/sessions | 以 attemptId 为幂等键，首次 201，重试返回原会话，超额 429，未就绪 503 |
| call → 引擎 | GET /v1/sessions/{id}，DELETE /v1/sessions/{id} | 查询状态与幂等结束。释放缓冲、任务、检查点及媒体连接 |
| 引擎 → call | POST /internal/ai/events | 持久化后确认接收，重复事件返回成功。回调目标由服务端预配置 |
| call → 引擎 | PUT /v1/sessions/{id}/actions/{eventId} | 回传 accepted、completed、rejected 及原因，区分收到请求和实际执行 |

创建会话示例

```json
{"companyId":"17","callId":"90001","deviceId":"fs-uuid-example","attemptId":"attempt-01","botId":"42","version":7,"digest":"sha256:example","allowedActions":["transfer","end"]}
```

响应示例

```json
{"sessionId":"s-01","state":"WAIT_MEDIA","mediaUrl":"wss://media.example.invalid/m/ONE_TIME_TICKET","expiresInSeconds":15}
```

转人工请求示例

```json
{"sessionId":"s-01","eventId":"e-19","seq":19,"turnId":4,"type":"transfer.requested","data":{"reason":"customer_request","summary":"客户要求人工核对订单进度"}}
```

其他事件包括 media.ready、turn.completed、speech.interrupted、end.requested、session.failed、session.closed。引擎为关键动作设置可重试发件箱，平台按 sessionId 反查企业与当前客户腿，校验状态和允许动作。乱序轮次允许补写，晚到的控制事件不得重新激活已结束会话。若已入队但确认丢失，先核对平台队列与通话状态再恢复，禁止盲目重复入队。

## 6. 失败处理与运维

| 场景 | 建议初值及行为 |
|---|---|
| 创建超时或满载 | 创建预算 2 秒，预算内仅用同一幂等键重试。无容量直接走预设技能组或 IVR。未绑定媒体的会话 15 秒自动回收 |
| 媒体未连接或中断 | 启动后 3 秒未就绪即清理并兜底。活动连接用心跳判断，禁止将无语音当断网 |
| 模型慢或失败 | 单轮先设 8 秒总预算，超时丢弃旧结果，播放平台预录提示并转人工。模型失败与客户静默分别计数 |
| 企业技能组不可用 | 走营业时间和溢出策略，禁止再次回到同一机器人，限制路由跳数 |
| 引擎进程退出 | 平台看门狗接管，解除媒体后兜底。InMemorySaver 无法保证跨实例续聊，首期不承诺无损迁移 |
| 客户先挂断 | FsHangupCompleteHandler 标记终态，取消待执行转接，异步删除会话。删除失败由租约回收 |
| 多实例升级 | 先停止接新会话，等待现有会话结束，再替换实例。模型副本单独扩缩容 |

每通记录模型版本、媒体就绪时间、断句耗时、ASR/LLM/TTS 分项耗时、首帧发送时间、转人工原因和入队结果。首帧发送和客户实际听到的时间分开测量。监控 P50/P95/P99、在途请求、GPU 显存、队列长度、断流率、回调积压和孤儿会话数。模型无用量数据时记录未知。默认不保留原始 PCM，脱敏文本按企业留存策略清理。对外部模型发送前核对数据授权。

## 7. 实施顺序和验收

| 阶段 | 交付 | 放行条件 |
|---|---|---|
| P0 媒体验证 | Python service 最小入口、Java 客户腿启动与停止、固定语音回放 | 实机验证开场白完整、双向可听、插话停止、转人工无残音、普通呼叫不接入。模块不满足时先解决媒体适配 |
| P1 管理与单项服务 | 新表、前端配置页、能力发现、单项调试、版本发布 | 两家企业相同名称配置互不影响，跨企业访问拒绝，失败发布不影响旧版本，试听参数确实生效 |
| P2 呼入闭环 | VDN 时段和按键、会话接口、回调、ACD、话单与坐席摘要 | 连续多轮、客户要求人工、静默、主动结束均有可核对结果。重复回调只入队一次，挂断后无残留任务 |
| P3 灰度 | 限流、告警、故障演练、开关和回滚 | 注入断网、模型超时、进程退出、重复与乱序事件。验证旧 MRCP、普通 IVR 和人工路由无回归 |
| P4 扩展 | IVR 节点、外呼、企业知识库、质检 | 逐项验证 IVR 控制权交接、仅客户接通后建会话、知识隔离和质检失败不影响挂断 |

建议先用 1、5、10 并发逐档压测，再按目标并发递增。首轮体验目标为客户说完至听到回复 P95 ≤ 3 秒，插话至旧音停止 P95 ≤ 500 毫秒。现有整段处理可能无法达标，依据分项测量决定是否引入流式 ASR、LLM 分句和增量合成。正确性门槛为测试中零串音、零重复入队、零跨企业读取，结束后两个租约周期内活动会话归零。

上线先绑定测试号码，再按企业和号码灰度。回退时关闭新建会话开关，恢复原 VDN 路由，保留存量版本直至排空。上线前需现场确认 FS 模块版本及停止语义、模型部署资源、允许使用的外部模型、目标并发、录音留存和无人接听策略。
