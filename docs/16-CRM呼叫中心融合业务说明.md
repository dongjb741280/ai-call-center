# CRM 与呼叫中心融合业务说明

## 1. 文档目的

本文说明 CRM（客户关系管理系统）与 AI 呼叫中心融合后的业务目标、用户操作、系统协作、数据归属和运维要求，供业务、产品、研发、测试及实施人员共同使用。当前集成以 CRM 内客户、联系人和线索页面为业务入口，以呼叫中心为实时通话与话单来源。

## 2. 融合目标与业务价值

- 在 CRM 客户、联系人、线索详情中直接发起电话，减少复制号码和切换系统。
- 由呼叫中心统一处理 SIP 软电话、FreeSWITCH 呼叫控制、接听/挂断、媒体和录音。
- 通话结束后自动把话单写回 CRM 对应业务记录，形成客户服务历史。
- 在 CRM 内查看通话方向、号码、坐席、接通结果、时长和时间，并按权限播放录音。
- 保持系统职责清晰：CRM 管客户数据、业务权限和跟进上下文；呼叫中心管坐席、SIP、线路、通话状态、话单和录音。

## 3. 参与角色与边界

| 角色/系统 | 主要职责 |
| --- | --- |
| CRM 用户（销售/客服） | 在有权查看的客户、联系人或线索上发起呼叫，查看该业务记录通话历史和录音 |
| CRM | 校验业务对象和 CRM 数据权限；解析拨打号码；提供软电话连接参数；保存 CRM 通话记录；控制录音查看授权 |
| 呼叫中心 | 验证坐席登录、建立 SIP/WebSocket 软电话会话、执行呼叫控制；从 FreeSWITCH 汇总 CDR 并通知 CRM |
| FreeSWITCH / SIP 网络 | 建立和处理通话信令与语音媒体，生成录音来源文件或录音对象 |
| MinIO | 保存呼叫中心录音对象；由呼叫中心签发短时预签名 URL 用于播放 |

CRM 的业务对象目前支持客户、联系人和线索。客户详情可选择客户号码，或指定该客户下的联系人号码；联系人和线索使用自身的手机/电话字段。若均无可拨号码，CRM 会阻止发起呼叫。

## 4. 端到端业务流程

### 4.1 CRM 发起外呼

1. 用户在 CRM 业务详情点击电话/拨打入口。
2. CRM 后端根据 `bizType`、`bizId`、可选 `contactId` 校验对象存在性及用户的 CRM 读取权限，并选择手机或固定电话作为目标号码。
3. CRM 后端向呼叫中心登录默认坐席，获得软电话所需的坐席令牌、SIP 分机信息等；CRM 返回号码、坐席身份和呼叫中心连接参数给前端。
4. CRM 前端初始化软电话并连接呼叫中心 WebSocket 与 SIP WebSocket，用户在软电话中发起呼叫。
5. 呼叫中心将 CRM 上下文（业务类型、业务 ID、联系人 ID、租户 ID、用户 ID）附加至本次呼叫，按已配置的坐席、网关和路由策略呼出。
6. 振铃、接通、挂断等实时状态由呼叫中心推送给软电话；音频媒体在浏览器/SIP 与 FreeSWITCH 之间传输。
7. 通话结束后，呼叫中心保存 CDR，并通过异步回调通知 CRM。
8. CRM 根据回调中的业务上下文，将记录幂等写入 `crm_call_record`，关联到原 CRM 业务对象。

### 4.2 呼入与 CRM 记录

呼叫中心软电话支持呼入提醒、接听和挂断。现有 CRM 融合记录链路以携带 CRM 业务上下文的通话为准；呼入若没有可识别的 CRM 业务对象或 CRM 上下文，不会自动归属到某个客户/线索。需要实现来电弹屏/号码匹配时，应另行定义号码匹配规则、重复号码处理、权限策略和未匹配来电队列。

### 4.3 CRM 查看通话记录与录音

1. 用户打开客户、联系人或线索详情中的通话记录区域。
2. CRM 校验该业务对象权限后查询 `crm_call_record`。
3. 页面展示通话方向、号码、坐席、接通结果、通话时长和通话时间。
4. 有录音标识时，用户点击“播放”；CRM 再次校验记录租户与业务对象读取权限。
5. CRM 服务端使用共享密钥向呼叫中心请求该 `callId` 的播放地址；呼叫中心验证密钥、查询 CDR 与 MinIO 对象后返回 5 分钟有效的预签名 URL。
6. 浏览器使用音频播放器播放录音。预签名 URL 过期后需重新点击获取。

## 5. 系统交互与接口

接口前缀受部署网关/代理影响，以下路径为应用侧路径。CRM 管理端通常位于 `/admin-api`，呼叫中心服务通常通过 `/voxai-call` 与 `/voxai-admin` 对外。

| 调用方 → 接收方 | 路径 | 用途 |
| --- | --- | --- |
| CRM 前端 → CRM | `POST /admin-api/crm/call/dial` | 权限校验、解析业务号码并取得坐席/软电话参数 |
| CRM 后端 → 呼叫中心 | `POST /voxai-call/index/login` | 默认坐席登录，CRM 后端计算 SHA-256 密码摘要后发送 |
| CRM 前端 → 呼叫中心 | WebSocket（默认 `/ws`）及 SIP WebSocket（默认 `:5066`） | 软电话登录、呼叫控制和实时状态/媒体会话 |
| CRM 前端 → CRM | `GET /admin-api/crm/call/records?bizType={type}&bizId={id}` | 查询业务对象话单列表 |
| 呼叫中心 → CRM | `POST /admin-api/crm/call/cdr-callback` | 通话结束后异步回写 CDR；请求头 `X-CRM-Callback-Secret` |
| CRM 前端 → CRM | `GET /admin-api/crm/call/recording/{recordId}` | 权限校验后获取可播放地址 |
| CRM 后端 → 呼叫中心管理服务 | `GET /voxai-admin/config/crmCallRecording/{callId}` | 以 `X-CRM-Callback-Secret` 换取短时录音 URL |

CDR 回调依赖 CRM 上下文：`crmBizType`、`crmBizId`、`crmTenantId`；可选 `crmContactId`、`crmUserId`。回调至少包含 `callId`、方向、主被叫号码、坐席、时间点、通话时长和录音标识。CRM 以 `(tenant_id, call_id)` 防止重复写入。呼叫中心回调采用 outbox/重试机制，回调接收端必须保持幂等。

## 6. 核心业务数据

### 6.1 数据归属

- CRM 客户、联系人、线索及其权限仍以 CRM 数据为准。
- 坐席、坐席 SIP、呼叫路由、FreeSWITCH 通道及原始呼叫日志仍以呼叫中心为准。
- `crm_call_record` 是 CRM 侧面向业务查询的通话索引/快照，不替代呼叫中心原始 CDR。
- 录音对象由呼叫中心录音链路保管于 MinIO；CRM 保存录音标识并在授权后按需获取短时地址，不复制录音文件。

### 6.2 话单主要字段

`crm_call_record` 按租户保存业务类型/业务 ID、联系人 ID、CRM 用户 ID、呼叫中心 `call_id`、方向、号码、坐席、是否接通、拨打/接通/结束时间、通话时长、录音标识和原始 CDR JSON。通话时长单位为毫秒，前端展示时换算为秒。是否接通按 `talkTime > 0` 判断。

## 7. 权限、安全与租户隔离

- CRM 发起呼叫、读取话单、请求录音前均应校验 CRM 业务对象的读取权限；管理员遵从 CRM 管理员策略。
- CDR 回调不携带 CRM 登录态和租户请求头，因此回调端忽略 HTTP 租户过滤，但必须验证共享密钥，并只根据载荷中经校验的 `crmTenantId` 入库。
- 录音内部接口仅供 CRM 后端调用，以 `X-CRM-Callback-Secret` 验证；不能将共享密钥暴露给浏览器。
- 录音 URL 是短时凭证，应避免写入长期日志、客服工单或公开消息；录音请求需再次校验 CRM 业务权限及租户归属。
- 开发配置当前提供 `12345678` 作为默认共享密钥和坐席 `agent1001` / `12345678` 作为开发登录默认值。生产环境必须通过环境变量配置强随机密钥及正式坐席凭证，并在呼叫中心、CRM 两端保持共享密钥一致；不得把开发默认值用于生产。

## 8. 部署配置

CRM 服务支持以下环境变量（应用 YAML 中存在开发默认值）：

| 环境变量 | 示例/用途 |
| --- | --- |
| `CRM_CALL_BASE_URL` | 呼叫中心登录 API，例如 `http://call-host:7200/voxai-call` |
| `CRM_CALL_RECORDING_BASE_URL` | 呼叫中心管理 API，例如 `http://admin-host:7100/voxai-admin` |
| `CRM_CALL_DEFAULT_AGENT_KEY` / `CRM_CALL_DEFAULT_AGENT_PASSWORD` | CRM 集成使用的呼叫中心坐席凭证 |
| `CRM_CALL_WS_URL` / `CRM_CALL_HTTP_BASE` | 呼叫中心 WebSocket 与 HTTP 呼叫控制地址 |
| `CRM_CALL_SIP_WS_URL` | 浏览器 SIP WebSocket 地址；须满足浏览器网络可达和 HTTPS/WSS 安全要求 |
| `CRM_CALLBACK_SECRET` | CRM 与呼叫中心共用的回调及内部录音接口密钥 |
| `CRM_CDR_CALLBACK_URL` | 呼叫中心向 CRM 发送 CDR 的完整 URL |

发布前检查 DNS/网络连通、代理转发前缀、CORS 与 WebSocket Upgrade、浏览器麦克风权限、HTTPS/WSS、坐席 SIP 注册、FreeSWITCH 到 CRM 回调网络和 MinIO 录音对象可读性。配置修改后重启对应服务。

## 9. 异常处理与运维验收

| 现象 | 业务影响 | 优先检查 |
| --- | --- | --- |
| 拨号入口不可用/返回无权限 | 无法发起或查看该业务通话 | CRM 登录用户、租户、客户/联系人/线索权限及 `bizType/bizId` |
| 坐席登录或软电话初始化失败 | 呼叫无法建立 | `CRM_CALL_*` 地址和凭证、呼叫中心服务可用性、SIP 分机注册、浏览器麦克风及 WSS/CORS |
| 通话完成但 CRM 无话单 | 历史记录缺失 | `crmBiz*` 上下文、`CRM_CDR_CALLBACK_URL`、共享密钥、回调 outbox 状态、CRM 日志/租户载荷 |
| 话单存在但无录音 | 不能播放 | CDR `record` 字段、录音上传和 MinIO 对象、呼叫中心录音接口、共享密钥 |
| 地址获取成功但播放失败 | 录音不可听 | 预签名地址是否过期、浏览器到对象存储网络/CORS、音频格式和 HTTPS 混合内容 |
| 记录出现重复 | 用户看到重复通话 | CRM `(tenant_id, call_id)` 唯一/幂等约束及回调实现 |

建议端到端验收：选择一个有权访问且有号码的 CRM 业务记录，发起呼叫；分别验证未接通及接通场景；接通后确认双方音频，正常挂断；等待回调并检查 CRM 记录及号码、坐席、接通状态、时长；存在录音时在 CRM 点击播放，并确认过期地址重新获取正常；最后验证无权限用户无法拨号、查看记录或获取录音。

## 10. 当前范围与后续业务决策

当前目标是让 CRM 业务上下文贯穿外呼、通话控制、CDR 回写和录音播放。以下不应被误认为已经自动完成：

- 来电按号码自动匹配客户并弹出 CRM 详情；
- 无 CRM 上下文的呼入话单自动关联 CRM 对象；
- CRM 的完整通话工作台（通话备注、结果标签/销售阶段自动推进）；
- AI 质检、情绪分析以及 CRM 跟进内容自动生成；
- 跨设备持续登录和正式生产凭证治理。

上述能力需由业务明确匹配优先级、权限、审计和数据保留要求后规划，避免将号码碰撞或错误归属记录写入客户档案。

## 11. 高级能力（2026-12-16）

### 11.1 CRM 批量外呼

CRM 客户列表支持勾选客户并创建批量回访。CRM 后端逐条校验业务读取权限和可拨号码，按 CRM 负责人分组，在呼叫中心创建外呼任务、分批导入名单并发出启动命令。名单的 `customData` 携带 `crmBizType`、`crmBizId`、`crmContactId`、`crmOwnerUserId`、`crmUserId` 和 `crmTenantId`；呼叫中心将其写入 `followData`，识别为 CRM 任务后使用 CRM 专用 CDR 回调地址。

负责人到呼叫中心坐席的映射由 `CRM_CALL_BATCH_OWNER_AGENT_MAP` 配置，格式为 JSON，例如 `{"1001":21,"1002":22}`，键是 CRM 用户 ID，值是呼叫中心 `cc_agent.id`。已映射负责人创建坐席目标任务；未映射负责人进入 `CRM_CALL_BATCH_FALLBACK_GROUP_ID` 指定的技能组。

批量外呼复用 `voxai-dialer` 的名单租约、并发、重拨、任务命令和结果回写机制。部署时必须启用 dialer，并准备呼叫中心数据源、有效号码字段、号码池和转接目标。CRM 侧必填配置：

- `CRM_CALL_BATCH_SOURCE_ID`：已启用且绑定号码字段的数据源 ID；
- `CRM_CALL_BATCH_FALLBACK_GROUP_ID`：负责人未映射时的兜底技能组 ID；
- `CRM_CALL_BATCH_NUMBER_POOL_ID`：启用的外显号码池 ID；
- `CRM_CALL_BATCH_DISPLAY_NUMBER`：可选固定外显号码，设置时必须属于号码池；
- `CRM_CALL_BATCH_OWNER_AGENT_MAP`：CRM 负责人到呼叫中心坐席 ID 的 JSON 映射；
- `CRM_CALL_ADMIN_USERNAME` / `CRM_CALL_ADMIN_PASSWORD`：CRM 调用呼叫中心任务管理 API 的企业管理员凭据。

### 11.2 自动分配回访

CDR 写入 `crm_call_record` 时自动创建待回访状态。优先使用拨号上下文中的 `crmOwnerUserId` 作为 `follow_up_user_id`；旧客户端或缺失负责人时回退到发起拨号的 `crmUserId`。CRM 提供当前用户待回访查询和 `processing/completed/failed` 状态更新接口，通话记录页面可以直接更新状态。

数据库升级前执行 CRM 后端仓库中的 `sql/mysql/migration_20261216_crm_call_advanced.sql`。该迁移增加回访负责人/状态、转写状态/文本和摘要状态/文本字段及待回访索引。

### 11.3 AI 转写与摘要

用户在 CRM 通话记录中点击“生成”后，CRM 服务端按以下顺序处理：

1. 通过共享密钥调用呼叫中心的 WAV 下载接口，读取 MinIO 中的录音内容。CRM 不把预签名 URL 交给 FunASR，因此 MinIO 外部地址变化不会影响分析。
2. 将 WAV 解码为 16 kHz、单声道、16 bit PCM，再转换为 little-endian float32 原始采样，POST 到 FunASR 的 `/transcribe` 接口。默认地址为 `http://127.0.0.1:8001/transcribe`。
3. 将转写文本分段发送到 IntelliCall-Pro 的 `/v1/chat` 接口。每段最多 500 个字符，使用 IntelliCall-Pro 的执行令牌调用 `/v1/chat`，并把平台 AI 引擎页面 `aiParams` 中的 provider、model、baseUrl 和 apiKey 作为 `modelConfig` 随请求传入。模型选择和模型凭据由页面配置决定，IntelliCall-Pro 不承担业务模型配置。
4. 先保存已完成的转写，再保存摘要。摘要服务不可用时，转写结果仍保留，记录状态为 `transcriptStatus=completed`、`summaryStatus=failed`，便于恢复服务后重试摘要。

CRM 后端配置示例：

```yaml
yudao:
  crm-call:
    asr-url: ${CRM_CALL_ASR_URL:http://127.0.0.1:8001/transcribe}
    intellicall-url: ${INTELLICALL_URL:http://127.0.0.1:8088}
    intellicall-token: ${INTELLICALL_TOKEN:}
```

IntelliCall-Pro 的 `.env` 仅配置执行服务令牌、监听地址和运行依赖。业务模型配置保存在平台 AI 引擎页面的 `aiParams`，调用 `/v1/chat` 时以 `modelConfig` 传入。生产环境应通过 HTTPS 传输请求，并限制执行令牌和模型密钥的访问范围。

处理状态使用 `pending/processing/completed/failed`。数据库字段由 `sql/mysql/migration_20261216_crm_call_advanced.sql` 提供。验证链路时，需要先启动 FunASR 服务，再启动 IntelliCall-Pro 编排服务，最后重启 CRM 服务使配置生效。

旧的 `CRM_CALL_AI_ANALYSIS_URL` 兼容已有外部分析适配器。未配置该地址时使用上述 FunASR + IntelliCall-Pro 流程。


CRM 需要配置 `CRM_CALL_AI_ENGINE_ID` 指向呼叫中心 AI 引擎页面中的启用记录。CRM 会通过内部鉴权接口读取该记录的 `aiParams`，并将其作为 IntelliCall-Pro 的 `modelConfig`。
