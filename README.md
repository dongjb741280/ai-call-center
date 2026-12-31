# AI Call Center · 开源呼叫中心系统

基于 FreeSWITCH、Spring Boot 和 Vue 3 的开源呼叫中心系统，支持多租户、人工呼入呼出、智能外呼任务、ACD 技能组路由、IVR、WebRTC 坐席与录音管理，适用于企业客服和外呼业务，也可作为 AI 语音应用的呼叫底座。

An enterprise-grade AI call center system built on FreeSwitch and Spring Boot, providing multi-tenant, multi-skill-group, and intelligent routing — a complete set of call center capabilities.

[中文](README_zh.md) | English

[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](LICENSE)
[![GitHub release](https://img.shields.io/github/v/release/dongjb741280/ai-call-center)](https://github.com/dongjb741280/ai-call-center/releases)
[![GitHub stars](https://img.shields.io/github/stars/dongjb741280/ai-call-center?style=social)](https://github.com/dongjb741280/ai-call-center)

<p align="center"><img src="docs/images/hero.png" alt="AI Call Center" width="760"></p>

> 🌟 If this project helps you, please give it a ⭐ Star! 🙏

Official site: <https://dongjb741280.github.io/ai-call-center/>

## Overview

Built on FreeSWITCH and Spring Cloud, this multi-tenant call center integrates **CRM** and the **IntelliCall-Pro AI engine**. It supports inbound and outbound calls, agent and skill group management, intelligent routing, and call reporting.

- [CRM integration](docs/16-CRM呼叫中心融合业务说明.md) lets agents dial directly from customer, contact, or lead records, review call details and recordings, schedule follow-ups, and generate call transcripts and summaries.
- [IntelliCall-Pro](https://github.com/dongjb741280/IntelliCall-Pro) runs as a separate service for speech recognition, LLM conversations, and speech synthesis. CRM call analysis uses local FunASR for WAV transcription and IntelliCall-Pro `/v1/chat` for Chinese summaries. Administrators publish bot versions and configure schedules and fallback skill groups in the call center. The platform routes callers to the designated group when they request an agent or the engine is unavailable.

To get started with AI, verify inbound agent calls first, then follow step 7 in Getting Started. See the [operator guide (Chinese)](docs/17-AI引擎与机器人接听.md).

## Screenshots

| Dashboard | Agent Management |
| --- | --- |
| ![Dashboard](docs/images/dashboard.png) | ![Agent Management](docs/images/agent-list.png) |

| IVR Management | Agent Monitor |
| --- | --- |
| ![IVR Management](docs/images/ivr.png) | ![Agent Monitor](docs/images/agent-monitor.png) |

## Demo

<p align="center"><img src="docs/images/demo.gif" alt="Demo" width="760"></p>

## Technical Architecture

```mermaid
flowchart LR
    AG[Agent Console<br/>Vue3 + JsSIP Softphone] -- WebSocket --> CALL
    CP[Caller / Customer] -- SIP/RTP --> FS[FreeSWITCH<br/>Media & Signaling]
    FS <-- "ESL events / commands" --> CALL[voxai-call<br/>Call Control :7200]
    FS -. Local recording files .-> MEDIA[Recording File Service<br/>Nginx :7430]
    CALL -- HTTP GET recordings --> MEDIA
    CALL -- HTTP --> IVR[voxai-ivr<br/>IVR Engine :7300]
    IVR -- callback --> CALL
    ADMIN[voxai-admin<br/>Admin API :7100] -- config --> CALL
    ADMIN -- "Diagnostics and bot previews" --> AI["IntelliCall-Pro :8088<br/>ASR / LLM / TTS"]
    CALL -- "Create and close sessions" --> AI
    AI -- "Transfer, end and failure events" --> CALL
    FS <-- "mod_earshot audio / WSS" --> AI
    CALL --> R[(Redis)]
    CALL --> DB[(MySQL)]
    CALL -- Upload recordings --> M[(MinIO)]
    ADMIN --> DB
    ADMIN --> N[Nacos]
    CALL --> N
    subgraph CRM["External CRM"]
        CRM_WEB["base-web<br/>CRM UI and embedded softphone"]
        CRM_API["base_server<br/>CRM API"]
        CRM_WEB -- "Business API / call setup" --> CRM_API
    end
    CRM_WEB <-- "CTI WebSocket" --> CALL
    CRM_WEB <-- "SIP over WebSocket / WebRTC audio" --> FS
    CRM_API -- "Agent login" --> CALL
    CRM_API -- "Batch tasks / recording URLs" --> ADMIN
    CALL -- "CDR callback with CRM context" --> CRM_API
    DIALER["voxai-dialer<br/>Batch scheduler"] -- "Task polling / results" --> ADMIN
    DIALER -- "Capacity / originate requests" --> CALL
```

The recording file service (Nginx) serves FreeSWITCH local recording files over HTTP on port `7430`. FreeSWITCH handles call media and generates recordings; after hangup, `voxai-call` downloads the files from Nginx and uploads them to MinIO. See [Recording Upload Flow](docs/12-录音上传MinIO.md).

### Project Structure

```text
ai-call-center/
├── voxai-common/          # Core business module (data layer)
├── voxai-admin/           # Admin API service (port 7100)
├── voxai-call/            # FreeSwitch integration service (port 7200)
├── voxai-ivr/             # IVR engine service (port 7300)
├── voxai-dialer/          # External outbound scheduler (HTTP client, disabled by default)
├── freeswitch/            # FreeSwitch configuration and Docker image
├── portal/                # Product portal (VoxHub)
├── docs/                  # Business docs (scope/flows/data model/engine interfaces)
├── .github/workflows/     # GitHub Actions (portal CI/CD)
├── .gitlab-ci.yml         # GitLab CI/CD pipeline
└── Dockerfile             # Multi-stage Docker build
```

### Tech Stack

- **Backend framework**: Spring Boot 2.3.12
- **Microservices**: Spring Cloud + Nacos
- **Database**: MySQL/PostgreSQL/Oracle/SQL Server (multi-database support)
- **Cache**: Redis
- **Message queue**: RabbitMQ (optional Kafka)
- **File storage**: MinIO
- **Call engine**: FreeSwitch
- **Build tool**: Maven + Jib (build images without a Docker Daemon)
- **Image registry**: Harbor
- **Containerization**: Docker
- **CI/CD**: GitLab CI + Watchtower auto-deploy

## Core Modules

### voxai-common (Core Business Module)

- **Entities**: company, agent, skill group, call records and other business entities
- **Data access**: MyBatis mappers
- **Utilities**: encryption, ID generation and other common utilities

### voxai-admin (Admin API Service)

- **Administration**: agent management, skill group management, company configuration
- **Auth**: Spring Security + JWT
- **Scheduled tasks**: Quartz scheduler
- **Statistics**: call statistics, agent state statistics
- **File management**: MinIO integration

### voxai-call (FreeSwitch Integration Service)

- **Call control**: inbound/outbound, transfer, hold, mute, etc.
- **Intelligent routing**: ACD (Automatic Call Distribution) algorithms
- **Agent state**: real-time state management and monitoring
- **WebSocket**: real-time communication
- **TCP service**: agent state subscription
- **Event handling**: FreeSwitch event listening and processing

### voxai-ivr (IVR Engine Service)

- **Flow engine**: parses `cc_ivr_workflow.content` into a node graph, executes by play/input/transfer
- **Interaction**: playback and digit collection via FreeSwitch `playback` / `play_and_get_digits`
- **Handoff**: calls back `voxai-call` on completion to route to skill group/agent/VDN/hangup

### voxai-dialer (Outbound Task Engine)

Independent scheduler with cruise/predictive pacing, command acknowledgements, lease recovery and CDR result submission. See [deployment and recovery](docs/15-外部拨号引擎.md) before enabling.

## Core Features

### 1. Call Management

- **Inbound handling**: automatic routing to a skill group
- **Outbound**: agent-initiated calls
- **Call transfer**: agent-to-agent transfer, skill-group transfer
- **Call hold**: hold / unhold
- **Mute control**: agent mute / unmute

### 2. Inbound Routing (VDN / IVR / AI)

- **VDN identification**: service number matches `cc_vdn_phone` → `cc_vdn_code`, selects the active route by `cc_vdn_schedule` (weekday/date/time range)
- **Route types** (`cc_vdn_config.route_type`): skill group / playback / IVR / agent / outbound / AI bot (6)
- **Digit navigation**: collect digits with `play_and_get_digits` after playback, match against `cc_vdn_dtmf` to route to skill group/IVR/route code/agent extension/hangup
- **IVR engine**: `voxai-ivr` parses the `cc_ivr_workflow` definition, executes play/input/transfer, then hands back

### 3. Intelligent Routing (ACD)

- **Multiple assignment strategies**:
  - Least answered
  - Least talk time
  - Longest ready
  - Random
  - Round-robin
  - Custom

### 4. Skill Group Management

- **Queuing strategies**: priority queue, VIP queue
- **Overflow handling**: queue timeout, skill-group overflow
- **Memory agent**: match the customer's historical agent

### 5. Agent Management

- **State management**: ready, busy, talking, offline, etc.
- **Multiple login methods**: SIP, WebRTC, phone
- **Access control**: role-based permission management

### 6. Monitoring & Statistics

- **Real-time monitoring**: agent state, call state
- **Statistics**: call volume, answer rate, average talk time
- **Report export**: Excel report export

## CRM and Call Center Integration

CRM uses customer, contact, and lead records as entry points for calling. Integrated softphone, call control, call records, and recordings support telephone conversations and subsequent follow-up.

- CRM backend repository — [base_server](https://github.com/dongjb741280/base_server)
- CRM frontend repository — [base-web](https://github.com/dongjb741280/base-web)

| Main feature | Business functionality |
| --- | --- |
| Click-to-call from business records | Start calls from customer, contact, or lead details using the record's mobile or landline number. Customer details also support selecting a related contact's number. |
| Embedded softphone and real-time status | Connect a SIP/WebSocket softphone within CRM for outbound calls, incoming call alerts, answering, and hanging up, with ringing, connected, and ended states. |
| Automatic call record synchronization | Carry CRM business context through a call and associate the final call record with the original business record through asynchronous callbacks. Display direction, number, agent, answer result, duration, and timestamps, with retries and idempotent persistence. |
| Authorized recording playback | Retrieve and play recordings from CRM call records after permission checks, using URLs issued by the call center with a five-minute validity period. |
| Batch outbound calls and owner assignment | Select customers for batch follow-up, group them by CRM owner, and map owners to call center agents. Owners without a mapping use a configured fallback skill group. `voxai-dialer` handles task execution, concurrency control, and retries. |
| Follow-up assignment and status tracking | Automatically mark new call records as pending follow-up and assign them to the CRM owner, falling back to the initiating user. Users can view their pending follow-ups and set their status to processing, completed, or failed. |
| AI transcription and summaries | Connect an HTTP recording analysis service to generate transcripts and summaries for recorded calls, track processing status, and retry failed analysis. |
| Business permissions and tenant isolation | Validate CRM record read permissions and tenant ownership for dialing, call history, and recording access. Authenticate CDR callbacks and the internal recording endpoint with a shared secret. |

The integration requires the CRM frontend and backend, the call center, and FreeSWITCH, with agent, SIP/WebSocket, CDR callback, and MinIO recording configuration. Batch calling also requires a data source, number pool, transfer target, and dialer. AI transcription and summaries require an external analysis service.

For interfaces, deployment settings, and business workflows, see the [CRM and Call Center Integration Guide (Chinese)](docs/16-CRM呼叫中心融合业务说明.md).

## IntelliCall-Pro inbound AI calls

Platform administrators manage the bot name, greeting and system prompt in **AI Engine**. After publishing, select a specific version and fallback skill group on the active route schedule. **Publishing or rolling back a version leaves existing routes unchanged.** The separate IntelliCall-Pro service manages models, voices and provider credentials.

```mermaid
flowchart TD
    A["Incoming call matches a VDN schedule"] --> B{"Route type"}
    B -- "Other" --> C["Follow the existing route"]
    B -- "6 AI bot" --> D["Load the release and create a session"]
    D -- "Creation failed" --> F{"Enabled fallback group in caller's company?"}
    D -- "Created" --> E{"Media connected within 15 seconds?"}
    E -- "Failure or timeout event" --> F
    E -- "Yes" --> G["Play greeting, then run ASR, LLM and TTS per turn"]
    G -- "Handoff request or failure event" --> F
    F -- "Yes" --> H["Route to the group through ACD"]
    F -- "No" --> I["Hang up"]
    G -- "Caller hangs up or engine requests end" --> J["End call and clean up session"]
```

AI routing applies to inbound VDN schedules. Digit navigation and outbound tasks keep their existing routes. See the [operator guide](docs/17-AI引擎与机器人接听.md), [setup guide](docs/IntelliCall-debug.md) and [integration plan](docs/IntelliCall-Pro-integration.md) in Chinese.

## Getting Started

### Requirements

- JDK 1.8+
- Maven 3.6+
- MySQL 8.0+ (the supplied schema uses MySQL 8's `utf8mb4_0900_ai_ci` collation)
- Redis 5.0+
- FreeSwitch 1.10+
- Docker & Docker Compose

### Quick path: complete your first inbound and outbound calls

> The repository does not currently provide an all-in-one Compose stack. A first deployment requires MySQL, Redis, Nacos, RabbitMQ, MinIO, and FreeSWITCH, plus the backend services and the separate [web frontend](https://github.com/dongjb741280/ai-call-center-web). Validate the system with two local SIP extensions before connecting a carrier. Calls to mobile/PSTN numbers require your own SIP trunk; this repository does not include telephone service.

#### 1. Start dependencies and FreeSWITCH

1. Start MySQL, Redis, Nacos, RabbitMQ, and MinIO.
2. Start FreeSWITCH with `freeswitch/debian/docker-compose.yml`, `freeswitch/centos/docker-compose.yml`, or an existing FreeSWITCH 1.10+ installation.
3. Expose SIP UDP `5060`, SIP over WebSocket `5066`, and ESL `8021`. If services run on different hosts, expose the configured RTP range as well.
4. Enable `mod_event_socket` and `mod_xml_curl`, and point the directory lookup to:

   ```text
   http://<voxai-admin-host>:7100/voxai-admin/freeswitch/directory
   ```

See [SIP extension registration](docs/06-SIP分机注册流程.md) for the dynamic directory configuration and verification commands.

#### 2. Initialize the database and environment

```bash
mysql -uroot -p -e 'CREATE DATABASE voxai CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;'
mysql -uroot -p voxai < docs/sql/voxai.sql
```

For AI bots, run these scripts in order on a fresh database. Run only the second script if the draft table already exists without release support. Skip both if releases are already installed.

```bash
mysql -uroot -p voxai < docs/sql/ai_bot_draft.sql
mysql -uroot -p voxai < docs/sql/ai_bot_release.sql
```

MySQL is currently the only database with a ready-to-import schema in this repository. The code contains datasource examples for PostgreSQL, Oracle, and SQL Server, but those databases require separately maintained schema and seed scripts.

Update `application-dev.properties` in both `voxai-admin` and `voxai-call`. Replace at least the database, Redis, RabbitMQ, and MinIO addresses and credentials. Nacos discovery is enabled by default; its address is configured in each module's `bootstrap.properties` and defaults to `localhost:8848`.

The SQL dump includes demo data, but its server addresses are examples. After signing in, open **System Management → Module Stations** and update the enabled FreeSWITCH station:

- `application_host` / `application_port`: ESL host and port, normally `<fs-host>:8021`;
- `pwd`: the password from FreeSWITCH `event_socket.conf.xml`;
- `ws_host` / `ws_port`: the browser-reachable SIP WebSocket endpoint, normally `<fs-host>:5066`.

#### 3. Start the backend and frontend

```bash
# Backend
mvn clean install -DskipTests
java -jar voxai-admin/target/voxai-admin-1.0.1.jar
java -jar voxai-call/target/voxai-call-1.0.1.jar

# Start the frontend in another terminal
git clone https://github.com/dongjb741280/ai-call-center-web.git ../ai-call-center-web
cd ../ai-call-center-web
npm install
npm run dev
```

Open `http://localhost:3000` and sign in with `admin / 12345678`. Verify these endpoints first:

- Admin health: `http://localhost:7100/voxai-admin/index/health`
- Call service health: `http://localhost:7200/voxai-call/index/health`
- Frontend: `http://localhost:3000`

#### 4. Prepare two test agents

The demo database includes agents `agent1001` and `agent1002` with SIP extensions `1001` and `1002`. For a clean environment, create them in this order:

1. **Service Configuration → SIP Extensions**: create two extensions and SIP passwords.
2. **Service Configuration → Skill Groups**: create and enable one skill group.
3. **Service Configuration → Agents**: create two agents, bind one extension to each, add both to the group, and make it their primary group.
4. Open **Softphone**, sign in as the first agent, and set it to Ready. Register the second extension with Zoiper, Linphone, or another SIP client.
5. Run `sofia status profile internal reg` in FreeSWITCH and confirm that both extensions are registered.

See [Agent management](docs/07-坐席管理.md) and [Skill and group configuration](docs/08-技能与技能组配置.md) for field-level details. Demo agent passwords depend on the current seed data or a password reset; do not reuse demo credentials in production.

#### 5. Complete the first outbound call

Use a local extension first so carrier routing is not part of the test:

1. Under **System Management → Gateway Management**, create a local-extension gateway with `profile=internal` and an empty `media_host`, then add it to an enabled gateway group.
2. Under **System Management → Number Routes**, create exact prefix rules for `1001` and `1002`, set the number length to 4, and route both to that gateway group.
3. Enter the other registered extension in the web softphone and click **Outbound Call**. The web agent leg answers automatically; answer the ringing SIP client manually.
4. Confirm two-way audio and verify that the reports contain the call under one `callId`.

An outbound call first originates the agent leg and then the customer leg, so both numbers need a matching prefix, gateway group, and gateway. When connecting a carrier trunk, replace the local gateway with the carrier SIP endpoint and configure number rewriting and caller ID as required. See the full [outbound flow](docs/02-业务流程.md#2-呼出流程坐席外呼).

#### 6. Complete the first inbound call

1. Under **Inbound Management → Route Codes**, create and enable a VDN and route its default schedule to the test skill group.
2. Under **Inbound Management → Access Numbers**, bind a test number such as `9999` to that VDN.
3. Dial `9999` from a SIP endpoint that is not bound to a platform agent, or from a test trunk. FreeSWITCH must park the call and emit `CHANNEL_PARK` before `voxai-call` can apply VDN routing.
4. Keep the web agent online and Ready. Confirm ringing, answer the call, verify two-way audio, and check the inbound report.

For carrier traffic, the access number must match the actual destination number delivered by the carrier to FreeSWITCH. An unmatched number is recorded as a failed call and disconnected. See the complete [inbound flow](docs/02-业务流程.md#1-呼入流程inbound与-vdn-路由) and [number configuration](docs/09-号码与号码池.md).

#### 7. Optional: answer the first call with an AI bot

Keep the working agent group from step 6. Apply the AI scripts in step 2 and load `mod_earshot` in FreeSWITCH. This example uses Python 3.10 and uv with all services on one host.

**Configure the services.** Inject two distinct random secrets through your deployment configuration. A authenticates engine requests and B authenticates callbacks. Keep both out of source control.

| Service | Local configuration |
| --- | --- |
| IntelliCall-Pro | A for `INTELLICALL_TOKEN`, B for `INTELLICALL_EVENT_TOKEN`, `INTELLICALL_MEDIA_BASE=ws://127.0.0.1:8088`, `INTELLICALL_EVENT_URL=http://127.0.0.1:7200/voxai-call/internal/ai/events` |
| voxai-admin | A for `intellicall.token`, `intellicall.url=http://127.0.0.1:8088` |
| voxai-call | A for `intellicall.token`, B for `intellicall.eventToken`, `intellicall.apiUrl=http://127.0.0.1:8088`, `intellicall.media.allowedHosts=127.0.0.1`, `intellicall.media.allowInsecure=true` |

Use plain WS only on loopback. In production use WSS, allowlist the media host and disable `allowInsecure`. Restart both Java services after configuration changes. Prepare ASR, TTS and the LLM per the engine instructions. For OpenAI-compatible chat, set `INTELLICALL_LLM_PROVIDER=openai`, `INTELLICALL_LLM_MODEL`, `INTELLICALL_GPT_BASE` (HTTPS) and `INTELLICALL_GPT_KEY` on the engine.

**Start the engine** from the call center repository root. Skip cloning if the adjacent checkout already exists.

```bash
git clone https://github.com/dongjb741280/IntelliCall-Pro.git ../IntelliCall-Pro
cd ../IntelliCall-Pro/services/orchestrator
uv run --locked python -m intellicall.debug_api
```

**Publish and test.**

1. Run `curl -i http://127.0.0.1:8088/readyz` in another terminal. Wait for HTTP 200. If 503 persists, check speech model warmup, the media address, callback URL and callback token.
2. As a platform administrator (company ID 1), open **AI Engine → IntelliCall-Pro Diagnostics** and test chat, recognition and synthesis. In **Bot Drafts**, enter a name, greeting and system prompt. Save, preview and publish the saved draft.
3. Edit the active schedule for the test VDN from step 6 under **Route Codes**. Choose **AI bot**, select the published version and set the AI fallback group to the test skill group. Save the row.
4. Set a test agent to Ready and dial `9999` again as in step 6. Check the greeting and replies, then say “转人工” (transfer to an agent). Verify two-way audio after pickup. If callbacks keep failing, restore the skill group route for subsequent calls.

#### Quick troubleshooting

- Agent login fails: check `voxai-call`, Redis, Nacos, the agent status, and the password.
- SIP registration fails: query the directory endpoint directly and inspect `sofia status profile internal reg`; see [SIP extension registration](docs/06-SIP分机注册流程.md).
- Outbound call reports no route: both the agent extension and destination must match an enabled prefix, gateway group, and gateway.
- Inbound call disconnects immediately: verify `CHANNEL_PARK` and confirm that the actual destination number is bound to an enabled VDN.
- The call connects without audio: check RTP ports, firewall/NAT, browser microphone permission, and WebRTC ICE/DTLS state.
- Calls work but recordings are missing: recording also requires the Nginx `7430` file service and MinIO; see [recording upload](docs/12-录音上传MinIO.md).

### Database Setup

1. Create the database
2. Initialize the database: table scripts and migration SQL are under `docs/sql/` (`voxai.sql` full database dump, `migration_*.sql` incremental migrations)
3. Update the database connection settings in the config file

### Configuration Files

Edit `application-dev.properties`:

```properties
# Database
spring.datasource.url=jdbc:mysql://localhost:3306/voxai
spring.datasource.username=root
spring.datasource.password=your_password

# Redis
spring.redis.host=localhost
spring.redis.port=6379
spring.redis.password=your_redis_password

# MinIO
voxai.minio.endpoint=http://localhost:9000
voxai.minio.access.key=admin
voxai.minio.secret.key=your_secret_key
```

### Build & Run

#### 1. Compile the project

```bash
# Build all modules (skip tests)
mvn clean install -DskipTests

# Build a single module
mvn clean install -pl voxai-admin -DskipTests
```

#### 2. Run locally

```bash
# voxai-admin (admin backend, port 7100)
java -jar voxai-admin/target/voxai-admin-1.0.1.jar

# voxai-call (call service, port 7200)
java -jar voxai-call/target/voxai-call-1.0.1.jar

# voxai-ivr (IVR engine, port 7300)
java -jar voxai-ivr/target/voxai-ivr-1.0.1.jar
```

#### 3. Build images with Jib (no Docker Daemon required)

```bash
# Build and push to Harbor
mvn compile jib:build -pl voxai-admin,voxai-call \
  -DsendCredentialsOverHttp=true \
  -Ddocker.repostory=localhost:8444 \
  -Djib.to.tags=latest

# Or build to the local Docker Daemon
mvn compile jib:dockerBuild -pl voxai-admin
```

#### 4. Run with Docker

```bash
# Pull from Harbor and start
docker pull localhost:8444/voxai/voxai-admin:latest
docker run -d --name voxai-admin --network host \
  localhost:8444/voxai/voxai-admin:latest
```

### API Docs (Swagger/OpenAPI)

- voxai-admin: `http://localhost:7100/voxai-admin/swagger-ui/index.html`
- voxai-call: `http://localhost:7200/voxai-call/swagger-ui/index.html`

## Deployment Architecture

### Microservice Deployment

- **voxai-admin**: admin backend service (port 7100)
- **voxai-call**: call control service (port 7200)
- **IntelliCall-Pro** (optional) serves diagnostics, bot sessions and media on port `8088` by default.
- **voxai-ivr**: IVR engine service (port 7300)
- **Recording file service (Nginx)**: HTTP port 7430, used by `voxai-call` to retrieve FreeSWITCH local recordings
- **freeswitch**: call engine (port 5060)

### Data Storage

- **MySQL**: business data storage
- **Redis**: cache and session storage
- **MinIO**: recording files and media storage

### CI/CD Pipeline

```text
Compile → Unit Tests → SonarQube → Package → Jib Build (Harbor) → Nexus Publish → 1Panel API Deploy
                                                                               ↓
                                                                    Watchtower (k8s-work-4)
                                                                    Dual safeguard, auto pull & restart
```

- **CI (GitLab)**: build, test, code scan, Jib pushes images to Harbor
- **Harbor**: local image registry (`localhost:8444`)
- **Dual CD safeguard**:
  - **Option A (1Panel API)**: CI actively triggers `images/pull` + `containers/upgrade`
  - **Option B (Watchtower)**: runs in the background on k8s-work-4, periodically checks and auto-deploys
  - Both coexist without conflict; either one succeeding is enough

#### Watchtower Deployment (k8s-work-4)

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

> Depends on the Harbor login credentials in `/root/.docker/config.json`

#### GitLab CI Variables

| Variable | Description |
| ------ | ------ |
| `HARBOR_REGISTRY` | Harbor image registry address |
| `HARBOR_REGISTRY_USER` | Harbor username |
| `HARBOR_REGISTRY_PASS` | Harbor password |
| `ONEPANEL_URL` | 1Panel panel address (Option A) |
| `ONEPANEL_API_KEY` | 1Panel API Key (Option A) |
| `SONAR_HOST_URL` | SonarQube server address |
| `SONAR_TOKEN` | SonarQube Token |
| `NEXUS_URL` / `NEXUS_USER` / `NEXUS_PASSWORD` | Nexus repository credentials |

## Configuration

### Multi-environment Support

- Development (dev)
- Production (prod)
- Nacos config center integration

### Multi-database Support

- MySQL (primary)
- PostgreSQL
- Oracle
- SQL Server

### Security Features

- JWT token authentication
- Encrypted password storage
- API permission control

## API Documentation

> Admin context path `/voxai-admin` (port 7100), call context path `/voxai-call` (port 7200).

### Main Endpoints

#### Login & Health

- `POST /voxai-admin/index/login` - admin login
- `GET /voxai-admin/index/logout` - admin logout
- `GET /voxai-admin/index/health` - admin health check
- `GET /voxai-call/index/health` - call health check

#### Agent & Skill Group (voxai-admin `/config`)

- `GET /voxai-admin/config/agent` - agent list
- `POST /voxai-admin/config/agent` - add agent
- `GET /voxai-admin/config/group` - skill group list
- `POST /voxai-admin/config/group` - add skill group
- `GET /voxai-admin/config/group/agent/{id}` - agents in a skill group

#### Call Control (voxai-call `/cti`)

- `POST /voxai-call/cti/call/makeCall` - make a call
- `POST /voxai-call/cti/call/hangup` - hang up
- `POST /voxai-call/cti/call/hold` / `cancelHold` - hold / unhold
- `POST /voxai-call/cti/call/readyMute` / `cancelMute` - mute / unmute
- `POST /voxai-call/cti/agent/ready` / `notReady` - set ready / not ready
- `POST /voxai-call/cti/agent/logout` - agent logout
- `GET /voxai-call/cti/admin/call` - call list

## Monitoring & Operations

### Health Checks

- `GET /voxai-admin/index/health` - voxai-admin health check (port 7100)
- `GET /voxai-call/index/health` - voxai-call health check (port 7200)

### Logging

- Logback logging configuration
- ELK log collection support
- Structured log output

### Performance Monitoring

- Prometheus metrics collection
- JVM performance monitoring
- Database connection pool monitoring

## Development Guide

### Code Structure

```text
src/main/java/
├── com.voxai.api/          # API service
│   ├── web/                 # Controller layer
│   ├── service/             # Service layer
│   └── configration/        # Configuration classes
├── com.voxai.core/         # Core module
│   ├── entity/              # Entities
│   ├── mapper/              # Data access layer
│   └── enums/               # Enums
└── com.voxai/              # FreeSwitch integration
    ├── cc/                  # Call control
    ├── fs/                  # FreeSwitch event handling
    └── websocket/           # WebSocket communication
```

### Development Conventions

- Follow the Alibaba Java Development Manual
- Use a unified exception handling mechanism
- Support multi-tenant data isolation
- Async processing for better performance

## FAQ

### Q: How do I configure FreeSwitch?

A: Refer to the configuration files under `freeswitch/`, which support both CentOS and Debian.

### Q: How do I add a new assignment strategy?

A: Implement a new assignment algorithm under `voxai-call/src/main/java/com/voxai/cc/acd/assign/`.

### Q: How do I integrate with third-party systems?

A: Integrate via WebHook callbacks or message queues, supporting HTTP and RabbitMQ.

### Q: How do I extend agent functionality?

A: Add new entities and interfaces in the `voxai-common` module, and implement the concrete business logic in `voxai-admin`.

## License

This project is licensed under the GNU General Public License v3.0 (GPL-3.0). See the [LICENSE](LICENSE) file for details.

## Contributing

1. Fork the repository
2. Create a feature branch (`git checkout -b feature/AmazingFeature`)
3. Commit your changes (`git commit -m 'Add some AmazingFeature'`)
4. Push to the branch (`git push origin feature/AmazingFeature`)
5. Open a Pull Request

## Contact

- Author: dongjianbin
- Email: <dongjb741280@gmail.com>
- Repository: [GitHub Repository](https://github.com/dongjb741280/ai-call-center)

## Changelog

### v1.0.1 (2026-07-31)

- Integrated Jib image builds, removing the Docker Daemon dependency
- Added GitLab CI + Harbor + Watchtower auto-deploy pipeline
- Unified Harbor environment variable naming (`HARBOR_REGISTRY` prefix)

### v1.0.0 (2024-01-01)

- Initial release
- Basic call center features
- FreeSwitch call engine integration
- Multi-tenant management
- Complete API endpoints

---

**Note**: This project is for learning and research only. For commercial use, please ensure compliance with relevant laws and regulations.
