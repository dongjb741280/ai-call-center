# AI呼叫中心系统

[English](README.md) | 中文

基于FreeSwitch和Spring Boot构建的企业级AI呼叫中心系统，支持多租户、多技能组、智能路由等完整呼叫中心功能。

[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](LICENSE)
[![GitHub release](https://img.shields.io/github/v/release/dongjb741280/ai-call-center)](https://github.com/dongjb741280/ai-call-center/releases)
[![GitHub stars](https://img.shields.io/github/stars/dongjb741280/ai-call-center?style=social)](https://github.com/dongjb741280/ai-call-center)

<p align="center"><img src="docs/images/hero.png" alt="AI 呼叫中心" width="760"></p>

> 🌟 如果这个项目对你有帮助，恳请点个 ⭐ Star 支持！🙏

官网：<https://dongjb741280.github.io/ai-call-center/>

## 项目概述

这是一个基于 FreeSWITCH 和 Spring Cloud 的多企业呼叫中心平台，集成 **CRM** 和 **IntelliCall-Pro AI 引擎**，支持呼入呼出、坐席与技能组管理、智能路由和通话统计。

- [CRM 融合](docs/16-CRM呼叫中心融合业务说明.md)让坐席可以从客户、联系人或线索页面直接拨号，通话后查看话单和录音，安排后续回访。
- [IntelliCall-Pro](https://github.com/dongjb741280/IntelliCall-Pro) 作为独立 AI 引擎，负责语音识别、大模型对话和语音合成。管理员在呼叫平台发布机器人版本、配置接听时段和兜底技能组。客户要求转人工或引擎不可用时，平台将来电转入指定技能组。

首次接入 AI 时，先按快速开始验证人工呼入，再完成第 7 步。详见[机器人接听与验收](docs/17-AI引擎与机器人接听.md)。

## 产品截图

| 控制台 | 坐席管理 |
| --- | --- |
| ![控制台](docs/images/dashboard.png) | ![坐席管理](docs/images/agent-list.png) |

| IVR 管理 | 坐席监控 |
| --- | --- |
| ![IVR 管理](docs/images/ivr.png) | ![坐席监控](docs/images/agent-monitor.png) |

## 演示

<p align="center"><img src="docs/images/demo.gif" alt="演示" width="760"></p>

## 技术架构

```mermaid
flowchart LR
    AG[坐席前端<br/>Vue3 + JsSIP 软电话] -- WebSocket --> CALL
    CP[客户话机] -- SIP/RTP --> FS[FreeSWITCH<br/>媒体/信令]
    FS <-- "ESL 事件/命令" --> CALL[voxai-call<br/>呼叫控制 :7200]
    FS -. 本地录音文件 .-> MEDIA[录音文件服务<br/>Nginx :7430]
    CALL -- HTTP GET 拉取录音 --> MEDIA
    CALL -- HTTP --> IVR[voxai-ivr<br/>IVR 引擎 :7300]
    IVR -- 回控 --> CALL
    ADMIN[voxai-admin<br/>管理 API :7100] -- 配置 --> CALL
    ADMIN -- "单项调试与试聊" --> AI["IntelliCall-Pro :8088<br/>ASR / LLM / TTS"]
    CALL -- "创建与关闭会话" --> AI
    AI -- "转人工、结束与故障回调" --> CALL
    FS <-- "mod_earshot 双向音频 / WSS" --> AI
    CALL --> R[(Redis)]
    CALL --> DB[(MySQL)]
    CALL -- 上传录音 --> M[(MinIO)]
    ADMIN --> DB
    ADMIN --> N[Nacos]
    CALL --> N
    subgraph CRM["外部 CRM"]
        CRM_WEB["base-web<br/>CRM 页面与内嵌软电话"]
        CRM_API["base_server<br/>CRM 后端 API"]
        CRM_WEB -- "业务 API / 拨号准备" --> CRM_API
    end
    CRM_WEB <-- "CTI WebSocket" --> CALL
    CRM_WEB <-- "SIP over WebSocket / WebRTC 音频" --> FS
    CRM_API -- "坐席登录" --> CALL
    CRM_API -- "批量任务 / 录音地址" --> ADMIN
    CALL -- "携带 CRM 业务上下文的话单回调" --> CRM_API
    DIALER["voxai-dialer<br/>批量外呼调度"] -- "任务轮询 / 结果回传" --> ADMIN
    DIALER -- "容量查询 / 发起呼叫" --> CALL
```

录音文件服务（Nginx）在 `7430` 端口通过 HTTP 提供 FreeSWITCH 本地录音文件。FreeSWITCH 负责通话媒体处理并生成录音；挂机后，`voxai-call` 从 Nginx 拉取文件，再上传至 MinIO。详见[录音上传流程](docs/12-录音上传MinIO.md)。

### 项目结构

```text
ai-call-center/
├── voxai-common/          # 核心业务模块（数据层）
├── voxai-admin/           # 管理API服务（端口 7100）
├── voxai-call/            # FreeSwitch集成服务（端口 7200）
├── voxai-ivr/             # IVR 引擎服务（端口 7300）
├── freeswitch/            # FreeSwitch配置和Docker镜像
├── portal/                # 产品门户（声枢 VoxHub）
├── docs/                  # 业务文档（范围/流程/数据模型/引擎接口）
├── .github/workflows/     # GitHub Actions（portal CI/CD）
├── .gitlab-ci.yml         # GitLab CI/CD 流水线
└── Dockerfile             # 多阶段Docker构建
```

### 技术栈

- **后端框架**: Spring Boot 2.3.12
- **微服务**: Spring Cloud + Nacos
- **数据库**: MySQL/PostgreSQL/Oracle/SQL Server（多数据库支持）
- **缓存**: Redis
- **消息队列**: RabbitMQ（可选Kafka）
- **文件存储**: MinIO
- **呼叫引擎**: FreeSwitch
- **构建工具**: Maven + Jib（无需 Docker Daemon 构建镜像）
- **镜像仓库**: Harbor
- **容器化**: Docker
- **CI/CD**: GitLab CI + Watchtower 自动部署

## 核心模块

### voxai-common（核心业务模块）

- **实体类**: 企业、坐席、技能组、通话记录等业务实体
- **数据访问**: MyBatis映射器
- **工具类**: 加密、ID生成等通用工具

### voxai-admin（管理API服务）

- **管理功能**: 坐席管理、技能组管理、企业配置
- **认证授权**: Spring Security + JWT
- **定时任务**: Quartz调度器
- **数据统计**: 通话统计、坐席状态统计
- **文件管理**: MinIO集成

### voxai-call（FreeSwitch集成服务）

- **呼叫控制**: 呼入/呼出、转接、保持、静音等
- **智能路由**: ACD（自动呼叫分配）算法
- **坐席状态**: 实时状态管理和监控
- **WebSocket**: 实时通信
- **TCP服务**: 坐席状态订阅
- **事件处理**: FreeSwitch事件监听和处理

### voxai-ivr（IVR 引擎服务）

- **流程引擎**: 解析 `cc_ivr_workflow.content` 为节点图，按 play/input/transfer 执行
- **交互**: 通过 FreeSwitch `playback` / `play_and_get_digits` 放音与收键
- **回控**: 完成后回调 `voxai-call` 转技能组/坐席/VDN/挂机

## 核心功能

### 1. 呼叫管理

- **呼入处理**: 自动路由到技能组
- **呼出功能**: 坐席主动外呼
- **呼叫转接**: 坐席间转接、技能组转接
- **呼叫保持**: 保持/取消保持
- **静音控制**: 坐席静音/取消静音

### 2. 呼入路由（VDN / IVR / AI）

- **VDN 识别**: 特服号匹配 `cc_vdn_phone` → `cc_vdn_code`，按 `cc_vdn_schedule` 日程（星期/日期/时间段）选生效路由
- **路由类型**（`cc_vdn_config.route_type`）: 技能组 / 放音 / IVR / 坐席 / 外呼 / AI 机器人（6）
- **按键导航**: 放音后 `play_and_get_digits` 收键，按 `cc_vdn_dtmf` 按键匹配转技能组/IVR/路由字码/坐席分机/挂机
- **IVR 引擎**: `voxai-ivr` 解析 `cc_ivr_workflow` 流程定义，按 play/input/transfer 执行后回控

### 3. 智能路由（ACD）

- **多种分配策略**:
  - 最少接听次数
  - 最少通话时长
  - 最长就绪时间
  - 随机分配
  - 轮询分配
  - 自定义分配

### 4. 技能组管理

- **排队策略**: 优先级排队、VIP排队
- **溢出处理**: 排队超时、技能组溢出
- **记忆坐席**: 客户历史坐席匹配

### 5. 坐席管理

- **状态管理**: 就绪、忙碌、通话中、离线等
- **多登录方式**: SIP、WebRTC、电话
- **权限控制**: 基于角色的权限管理

### 6. 监控统计

- **实时监控**: 坐席状态、通话状态
- **数据统计**: 通话量、接通率、平均通话时长
- **报表导出**: Excel报表导出

## CRM 呼叫中心融合业务

CRM 以客户、联系人和线索为业务入口，结合呼叫中心的软电话、通话控制、话单和录音能力，支持从电话沟通到后续回访的业务流程。

- CRM 后端项目 — [base_server](https://github.com/dongjb741280/base_server)
- CRM 前端项目 — [base-web](https://github.com/dongjb741280/base-web)

| 主要功能 | 业务说明 |
| --- | --- |
| 业务记录一键外呼 | 在客户、联系人或线索详情中发起电话，自动读取手机或固定电话；客户详情支持选择所属联系人号码。 |
| 内嵌软电话与实时状态 | 在 CRM 中连接 SIP/WebSocket 软电话，支持外呼、呼入提醒、接听和挂断，并展示振铃、接通、结束等状态。 |
| 话单自动回写与查询 | 携带 CRM 业务上下文发起通话，结束后通过异步回调将话单关联至原业务记录，展示方向、号码、坐席、接通结果、时长和时间；支持重试及幂等入库。 |
| 授权录音播放 | 在 CRM 通话记录中按权限获取并播放录音，使用呼叫中心签发的 5 分钟有效地址。 |
| 批量外呼与负责人分配 | 勾选客户创建批量回访，按负责人分组并映射至呼叫中心坐席，未映射负责人进入配置的兜底技能组；通过 `voxai-dialer` 执行任务、并发控制与重拨。 |
| 待回访与处理状态 | 话单写入后自动生成待回访状态，优先分配给 CRM 负责人，缺失时分配给拨号发起人；支持查询个人待回访及更新处理中、已完成、失败状态。 |
| AI 转写与摘要 | 接入录音分析 HTTP 服务后，可在有录音的话单上生成转写文本和通话摘要，并查看处理状态、失败后重新生成。 |
| 业务权限与租户隔离 | 拨号、话单查询和录音访问校验 CRM 业务读取权限与租户归属；CDR 回调及内部录音接口使用共享密钥验证。 |

集成需部署 CRM 前后端、呼叫中心及 FreeSWITCH，并配置坐席、SIP/WebSocket、话单回调和 MinIO 录音链路。批量外呼还需配置数据源、号码池、转接目标及拨号执行器，AI 转写与摘要需配置外部分析服务。

接口、部署参数和业务流程见 [CRM 与呼叫中心融合业务说明](docs/16-CRM呼叫中心融合业务说明.md)。

## IntelliCall-Pro AI 机器人接听

平台企业管理员在「AI 引擎」维护名称、开场白和系统提示词。发布后，在「路由子码」的生效日程中选择具体版本和兜底技能组。**发布或回滚不会自动切换已绑定的路由。** 模型、音色和服务凭据由独立部署的 IntelliCall-Pro 管理。

```mermaid
flowchart TD
    A["来电命中 VDN 日程"] --> B{"路由类型"}
    B -- "其他类型" --> C["按原有路由处理"]
    B -- "6 AI 机器人" --> D["读取发布版本并创建会话"]
    D -- "创建失败" --> F{"本企业兜底组已启用？"}
    D -- "创建成功" --> E{"15 秒内接入媒体？"}
    E -- "失败或收到超时回调" --> F
    E -- "是" --> G["播放开场白，逐轮识别、对话、合成语音"]
    G -- "转人工请求或故障回调" --> F
    F -- "是" --> H["进入技能组，按 ACD 规则分配"]
    F -- "否" --> I["挂机"]
    G -- "客户挂机或请求结束" --> J["结束通话并清理会话"]
```

当前支持 VDN 子码日程呼入。按键导航和外呼任务沿用原有路由。参阅[业务操作与验收](docs/17-AI引擎与机器人接听.md)、[部署与调试](docs/IntelliCall-debug.md)和[后续融合方案](docs/IntelliCall-Pro-integration.md)。

## 快速开始

### 环境要求

- JDK 1.8+
- Maven 3.6+
- MySQL 8.0+（仓库提供的初始化脚本使用 MySQL 8 的 `utf8mb4_0900_ai_ci` 排序规则）
- Redis 5.0+
- FreeSwitch 1.10+
- Docker & Docker Compose

### 快捷使用：完成第一通呼入和呼出

> 本项目目前没有覆盖所有依赖的一键 Docker Compose。首次部署需要准备 MySQL、Redis、Nacos、RabbitMQ、MinIO 和 FreeSWITCH，并分别启动后端与[前端项目](https://github.com/dongjb741280/ai-call-center-web)。建议先用两个本地 SIP 分机完成闭环，再接运营商线路。拨打手机或接听公网号码必须另行申请 SIP 中继；仓库本身不提供电话线路。

#### 1. 启动基础服务和 FreeSWITCH

1. 启动 MySQL、Redis、Nacos、RabbitMQ 和 MinIO。
2. 使用 `freeswitch/debian/docker-compose.yml` 或 `freeswitch/centos/docker-compose.yml` 启动 FreeSWITCH，或者使用已有的 FreeSWITCH 1.10+。
3. 确认 FreeSWITCH 已开放 SIP UDP `5060`、SIP over WebSocket `5066` 和 ESL `8021`。如果服务不在同一台主机，还需开放 RTP 端口范围。
4. 启用 `mod_event_socket` 和 `mod_xml_curl`，将目录查询指向：

   ```text
   http://<voxai-admin-host>:7100/voxai-admin/freeswitch/directory
   ```

动态 SIP 目录的配置和验证方式见 [SIP 分机注册流程](docs/06-SIP分机注册流程.md)。

#### 2. 初始化数据库并修改环境配置

```bash
mysql -uroot -p -e 'CREATE DATABASE voxai CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;'
mysql -uroot -p voxai < docs/sql/voxai.sql
```

仅启用 AI 机器人时，在新库按顺序执行以下脚本。已有草稿表但尚未升级的库只执行第二条。已完成发布表迁移的库跳过两条。

```bash
mysql -uroot -p voxai < docs/sql/ai_bot_draft.sql
mysql -uroot -p voxai < docs/sql/ai_bot_release.sql
```

当前仓库只提供可直接导入的 MySQL 初始化脚本。代码中保留了 PostgreSQL、Oracle 和 SQL Server 的数据源配置示例，但使用这些数据库前需要自行准备对应的建表与初始化脚本。

修改 `voxai-admin` 和 `voxai-call` 的 `application-dev.properties`，至少替换数据库、Redis、RabbitMQ 和 MinIO 地址与凭据。默认启用 Nacos 服务发现，地址在各模块的 `bootstrap.properties` 中，默认为 `localhost:8848`。

初始化脚本包含演示数据，但其中的服务器地址仅是示例。登录后台后，在“系统管理 → 模块站点”中把启用的 FreeSWITCH 站点改成当前环境：

- `application_host` / `application_port`：ESL 地址和端口，通常为 `<fs-host>:8021`；
- `pwd`：FreeSWITCH `event_socket.conf.xml` 中的密码；
- `ws_host` / `ws_port`：浏览器可访问的 SIP WebSocket 地址，通常为 `<fs-host>:5066`。

#### 3. 构建并启动后端和前端

```bash
# 后端
mvn clean install -DskipTests
java -jar voxai-admin/target/voxai-admin-1.0.1.jar
java -jar voxai-call/target/voxai-call-1.0.1.jar

# 另一个终端启动前端
git clone https://github.com/dongjb741280/ai-call-center-web.git ../ai-call-center-web
cd ../ai-call-center-web
npm install
npm run dev
```

打开 `http://localhost:3000`，使用 `admin / 12345678` 登录。先确认以下地址可访问：

- 管理服务健康检查：`http://localhost:7100/voxai-admin/index/health`
- 呼叫服务健康检查：`http://localhost:7200/voxai-call/index/health`
- 前端：`http://localhost:3000`

#### 4. 准备两个测试坐席

演示库已包含 `agent1001`、`agent1002` 以及 SIP 分机 `1001`、`1002`。新环境也可以在后台按以下顺序创建：

1. “服务配置 → SIP 分机”：创建两个分机及 SIP 密码。
2. “服务配置 → 技能组”：创建并启用一个技能组。
3. “服务配置 → 坐席管理”：创建两个坐席，分别绑定分机，并加入同一个技能组；将该组设为主技能组。
4. 打开“软电话”，用第一个坐席登录并切换为空闲；用 Zoiper、Linphone 等软电话注册第二个分机。
5. 在 FreeSWITCH 执行 `sofia status profile internal reg`，确认两个分机均已注册。

坐席、分机和技能组的详细字段见[坐席管理](docs/07-坐席管理.md)和[技能与技能组配置](docs/08-技能与技能组配置.md)。演示坐席密码以当前初始化数据或后台重置结果为准，不要在生产环境沿用演示密码。

#### 5. 完成第一通呼出

首次验证建议呼叫本地分机，排除运营商线路因素：

1. 在“系统管理 → 网关管理”创建本地分机出口：`profile=internal`，`media_host` 留空，并加入一个启用的网关组。
2. 在“系统管理 → 号码路由”分别为 `1001`、`1002` 创建精确字冠规则，号码长度设为 4，并指向该网关组。
3. 在网页软电话中输入另一个已注册分机并点击“外呼”。网页坐席腿会自动应答，另一个软电话响铃后手动接听。
4. 确认双方可通话，并在“统计报表”中查到同一个 `callId` 的话单。

呼出实际会先呼叫坐席腿，再呼叫客户腿，因此两段号码都必须命中字冠和可用网关。接入运营商 SIP 中继后，将媒体网关改为线路商提供的 SIP 地址，并按线路要求配置号码改写和显号。完整选路过程见[呼出流程](docs/02-业务流程.md#2-呼出流程坐席外呼)。

#### 6. 完成第一通呼入

1. 在“呼入管理 → 路由子码”创建并启用一个 VDN，把默认路由设置为上一步的技能组。
2. 在“呼入管理 → 接入号码”把测试号码（例如 `9999`）绑定到该 VDN。
3. 从未绑定平台坐席的 SIP 终端或测试中继拨打 `9999`。FreeSWITCH 必须让该呼叫进入 `park()` 并产生 `CHANNEL_PARK`，`voxai-call` 才会按 VDN 处理。
4. 保持网页坐席在线且为空闲，确认坐席振铃；接听后检查双向音频和呼入话单。

公网呼入时，“接入号码”必须填写运营商送到 FreeSWITCH 的真实被叫号码。若号码未匹配 VDN，平台会记录失败并挂机。VDN、ACD 和拨号计划的完整链路见[呼入流程](docs/02-业务流程.md#1-呼入流程inbound与-vdn-路由)和[号码与号码池](docs/09-号码与号码池.md)。

#### 7. 可选：让机器人接听第一通电话

先完成第 6 步，保留可用的人工技能组。确认已执行第 2 步的 AI 脚本，FreeSWITCH 已加载 `mod_earshot`。以下示例假设所有服务运行在同一台主机，使用 Python 3.10 和 uv。

**配置服务。** 使用安全配置注入两枚不同的随机令牌。下表中的 A 用于调用引擎，B 仅用于回调。不要把实际密钥写入仓库。

| 服务 | 本机配置 |
| --- | --- |
| IntelliCall-Pro | `INTELLICALL_TOKEN` 用 A，`INTELLICALL_EVENT_TOKEN` 用 B，`INTELLICALL_MEDIA_BASE=ws://127.0.0.1:8088`，`INTELLICALL_EVENT_URL=http://127.0.0.1:7200/voxai-call/internal/ai/events` |
| voxai-admin | `intellicall.token` 用 A，`intellicall.url=http://127.0.0.1:8088` |
| voxai-call | `intellicall.token` 用 A，`intellicall.eventToken` 用 B，`intellicall.apiUrl=http://127.0.0.1:8088`，`intellicall.media.allowedHosts=127.0.0.1`，`intellicall.media.allowInsecure=true` |

明文 WS 仅限本机测试。生产使用 WSS，配置媒体主机白名单并关闭 `allowInsecure`。修改配置后重启两个 Java 服务。按引擎说明准备 ASR/TTS 和大模型。使用 OpenAI 兼容服务时，在引擎设置 `INTELLICALL_LLM_PROVIDER=openai`、`INTELLICALL_LLM_MODEL`、`INTELLICALL_GPT_BASE`（HTTPS）和 `INTELLICALL_GPT_KEY`。

**启动引擎。** 在呼叫平台仓库根目录执行。已有相邻仓库时跳过克隆。

```bash
git clone https://github.com/dongjb741280/IntelliCall-Pro.git ../IntelliCall-Pro
cd ../IntelliCall-Pro/services/orchestrator
uv run --locked python -m intellicall.debug_api
```

**发布并拨测。**

1. 在另一终端运行 `curl -i http://127.0.0.1:8088/readyz`。等待 HTTP 200。持续返回 503 时，检查语音模型预热、媒体地址、回调地址和回调令牌。
2. 用平台企业（ID 为 1）管理员账号打开「AI 引擎 → IntelliCall-Pro 调试」，验证对话、语音识别和合成。打开「机器人草稿」，填写名称、开场白和系统提示词，保存、试聊并点击「发布已保存草稿」。
3. 编辑第 6 步测试号码对应的「路由子码 → 子码日程配置」。路由类型选「AI 机器人」，路由值选发布版本，「放音值 / AI 兜底组」选测试技能组，保存该行。
4. 让测试坐席就绪，按第 6 步再次拨打 `9999`。核对开场白和问答，再说“转人工”，确认坐席接听后双方能通话。若回调持续失败，将日程改回「技能组」恢复人工接听。

#### 快速排错

- 坐席无法登录：检查 `voxai-call`、Redis、Nacos，以及坐席状态和密码。
- SIP 注册失败：直接调用目录接口并检查 `sofia status profile internal reg`，详见 [SIP 分机注册流程](docs/06-SIP分机注册流程.md)。
- 外呼提示无路由：坐席分机和被叫号码都必须匹配启用的字冠、网关组和媒体网关。
- 呼入后立即挂机：检查 FreeSWITCH 是否产生 `CHANNEL_PARK`，以及实际被叫号码是否绑定到启用的 VDN。
- 已接通但无声：检查 RTP 端口、防火墙、NAT、浏览器麦克风权限及 WebRTC ICE/DTLS 状态。
- 通话成功但没有录音：录音还依赖 Nginx `7430` 文件服务和 MinIO，见[录音上传 MinIO](docs/12-录音上传MinIO.md)。

### 数据库配置

1. 创建数据库
2. 初始化数据库：建表脚本与迁移 SQL 见 `docs/sql/`（`voxai.sql` 全量库导出、`migration_*.sql` 增量迁移）
3. 修改配置文件中的数据库连接信息

### 配置文件

修改 `application-dev.properties` 中的配置：

```properties
# 数据库配置
spring.datasource.url=jdbc:mysql://localhost:3306/voxai
spring.datasource.username=root
spring.datasource.password=your_password

# Redis配置
spring.redis.host=localhost
spring.redis.port=6379
spring.redis.password=your_redis_password

# MinIO配置
voxai.minio.endpoint=http://localhost:9000
voxai.minio.access.key=admin
voxai.minio.secret.key=your_secret_key
```

### 构建和运行

#### 1. 编译项目

```bash
# 编译全部模块（跳过测试）
mvn clean install -DskipTests

# 编译单个模块
mvn clean install -pl voxai-admin -DskipTests
```

#### 2. 本地启动

```bash
# voxai-admin（管理后台，端口 7100）
java -jar voxai-admin/target/voxai-admin-1.0.1.jar

# voxai-call（呼叫服务，端口 7200）
java -jar voxai-call/target/voxai-call-1.0.1.jar

# voxai-ivr（IVR 引擎，端口 7300）
java -jar voxai-ivr/target/voxai-ivr-1.0.1.jar
```

#### 3. Jib 构建镜像（无需 Docker Daemon）

```bash
# 构建并推送到 Harbor
mvn compile jib:build -pl voxai-admin,voxai-call \
  -DsendCredentialsOverHttp=true \
  -Ddocker.repostory=localhost:8444 \
  -Djib.to.tags=latest

# 或构建到本地 Docker Daemon
mvn compile jib:dockerBuild -pl voxai-admin
```

#### 4. Docker 运行

```bash
# 从 Harbor 拉取并启动
docker pull localhost:8444/voxai/voxai-admin:latest
docker run -d --name voxai-admin --network host \
  localhost:8444/voxai/voxai-admin:latest
```

### 接口文档（Swagger/OpenAPI）

- voxai-admin：`http://localhost:7100/voxai-admin/swagger-ui/index.html`
- voxai-call：`http://localhost:7200/voxai-call/swagger-ui/index.html`

## 部署架构

### 微服务部署

- **voxai-admin**: 管理后台服务（端口：7100）
- **voxai-call**: 呼叫控制服务（端口：7200）
- **IntelliCall-Pro**（可选）提供调试、机器人会话与媒体接入，默认端口 `8088`。
- **voxai-ivr**: IVR 引擎服务（端口：7300）
- **录音文件服务（Nginx）**: HTTP 端口 7430，供 `voxai-call` 拉取 FreeSWITCH 本地录音
- **freeswitch**: 呼叫引擎（端口：5060）

### 数据存储

- **MySQL**: 业务数据存储
- **Redis**: 缓存和会话存储
- **MinIO**: 录音文件和媒体存储

### CI/CD 流水线

```text
编译 → 单元测试 → SonarQube → 打包 → Jib 构建(Harbor) → Nexus 发布 → 1Panel API 部署
                                                                         ↓
                                                              Watchtower(k8s-work-4)
                                                              双重保障，自动拉取重启
```

- **CI（GitLab）**：构建、测试、代码扫描，Jib 推送镜像到 Harbor
- **Harbor**：本地镜像仓库（`localhost:8444`）
- **CD 双重保障**：
  - **方案 A（1Panel API）**：CI 主动触发 `images/pull` + `containers/upgrade`
  - **方案 B（Watchtower）**：k8s-work-4 后台运行，定时检测自动部署
  - 两者并存互不冲突，任一成功即可

#### Watchtower 部署（k8s-work-4）

```bash
docker run -d \
  --name watchtower --restart unless-stopped \
  -v /var/run/docker.sock:/var/run/docker.sock \
  -v /root/.docker/config.json:/config.json \
  -e DOCKER_CONFIG=/ \
  containrrr/watchtower \
  --interval 30 --cleanup \
  voxai-admin voxai-call
```

> 依赖 `/root/.docker/config.json` 中的 Harbor 登录凭据

#### GitLab CI Variables 配置

| 变量 | 说明 |
| ------ | ------ |
| `HARBOR_REGISTRY` | Harbor 镜像仓库地址 |
| `HARBOR_REGISTRY_USER` | Harbor 用户名 |
| `HARBOR_REGISTRY_PASS` | Harbor 密码 |
| `ONEPANEL_URL` | 1Panel 面板地址（方案 A） |
| `ONEPANEL_API_KEY` | 1Panel API Key（方案 A） |
| `SONAR_HOST_URL` | SonarQube 服务地址 |
| `SONAR_TOKEN` | SonarQube Token |
| `NEXUS_URL` / `NEXUS_USER` / `NEXUS_PASSWORD` | Nexus 仓库认证 |

## 配置说明

### 多环境支持

- 开发环境（dev）
- 生产环境（prod）
- Nacos配置中心集成

### 多数据库支持

- MySQL（主要）
- PostgreSQL
- Oracle
- SQL Server

### 安全特性

- JWT Token认证
- 密码加密存储
- 接口权限控制

## API文档

> 管理端上下文 `/voxai-admin`（端口 7100），呼叫端上下文 `/voxai-call`（端口 7200）。

### 主要接口

#### 登录与探活

- `POST /voxai-admin/index/login` - 管理员登录
- `GET /voxai-admin/index/logout` - 管理员退出
- `GET /voxai-admin/index/health` - 管理端健康检查
- `GET /voxai-call/index/health` - 呼叫端健康检查

#### 坐席与技能组（voxai-admin `/config`）

- `GET /voxai-admin/config/agent` - 坐席列表
- `POST /voxai-admin/config/agent` - 添加坐席
- `GET /voxai-admin/config/group` - 技能组列表
- `POST /voxai-admin/config/group` - 添加技能组
- `GET /voxai-admin/config/group/agent/{id}` - 技能组坐席

#### 呼叫控制（voxai-call `/cti`）

- `POST /voxai-call/cti/call/makeCall` - 发起呼叫
- `POST /voxai-call/cti/call/hangup` - 挂断
- `POST /voxai-call/cti/call/hold` / `cancelHold` - 保持 / 取消保持
- `POST /voxai-call/cti/call/readyMute` / `cancelMute` - 静音 / 取消静音
- `POST /voxai-call/cti/agent/ready` / `notReady` - 置闲 / 置忙
- `POST /voxai-call/cti/agent/logout` - 坐席登出
- `GET /voxai-call/cti/admin/call` - 通话列表

## 监控和运维

### 健康检查

- `GET /voxai-admin/index/health` - voxai-admin 健康检查（端口 7100）
- `GET /voxai-call/index/health` - voxai-call 健康检查（端口 7200）

### 日志管理

- 支持Logback日志配置
- 支持ELK日志收集
- 结构化日志输出

### 性能监控

- Prometheus指标收集
- JVM性能监控
- 数据库连接池监控

## 开发指南

### 代码结构

```text
src/main/java/
├── com.voxai.api/          # API服务
│   ├── web/                 # 控制器层
│   ├── service/             # 服务层
│   └── configration/        # 配置类
├── com.voxai.core/         # 核心模块
│   ├── entity/              # 实体类
│   ├── mapper/              # 数据访问层
│   └── enums/               # 枚举类
└── com.voxai/              # FreeSwitch集成
    ├── cc/                  # 呼叫控制
    ├── fs/                  # FreeSwitch事件处理
    └── websocket/           # WebSocket通信
```

### 开发规范

- 遵循阿里巴巴Java开发手册
- 使用统一的异常处理机制
- 支持多租户数据隔离
- 异步处理提升性能

## 常见问题

### Q: 如何配置FreeSwitch？

A: 参考 `freeswitch/` 目录下的配置文件，支持CentOS和Debian两种系统。

### Q: 如何添加新的分配策略？

A: 在 `voxai-call/src/main/java/com/voxai/cc/acd/assign/` 目录下实现新的分配算法。

### Q: 如何集成第三方系统？

A: 通过WebHook回调或消息队列进行集成，支持HTTP和RabbitMQ。

### Q: 如何扩展坐席功能？

A: 在 `voxai-common` 模块中添加新的实体和接口，在 `voxai-admin` 中实现具体业务逻辑。

## 许可证

本项目采用 GNU 通用公共许可证第 3 版（GPL-3.0），详情请参阅 [LICENSE](LICENSE) 文件。

## 贡献指南

1. Fork 本仓库
2. 创建特性分支 (`git checkout -b feature/AmazingFeature`)
3. 提交更改 (`git commit -m 'Add some AmazingFeature'`)
4. 推送到分支 (`git push origin feature/AmazingFeature`)
5. 打开 Pull Request

## 联系方式

- 作者: dongjianbin
- 邮箱: <dongjb741280@gmail.com>
- 项目地址: [GitHub Repository](https://github.com/dongjb741280/ai-call-center)

## 更新日志

### v1.0.1 (2026-07-31)

- 集成 Jib 构建镜像，免除 Docker Daemon 依赖
- 接入 GitLab CI + Harbor + Watchtower 自动部署流水线
- 统一 Harbor 环境变量命名（`HARBOR_REGISTRY` 前缀）

### v1.0.0 (2024-01-01)

- 初始版本发布
- 支持基本的呼叫中心功能
- 集成FreeSwitch呼叫引擎
- 支持多租户管理
- 提供完整的API接口

---

**注意**: 本项目仅供学习和研究使用，商业使用请确保遵守相关法律法规。
