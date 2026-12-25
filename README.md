# AI律师话务系统

> 基于 RuoYi-Vue 二次开发的智能法律热线话务平台（聚焦呼叫中心核心能力）

![Java 17](https://img.shields.io/badge/Java-17-orange)
![Spring Boot 3.2](https://img.shields.io/badge/Spring%20Boot-3.2-brightgreen)
![Vue 2.6](https://img.shields.io/badge/Vue-2.6-42b883)
![Element UI](https://img.shields.io/badge/Element%20UI-2.15-409eff)
![MySQL 8.0](https://img.shields.io/badge/MySQL-8.0-00758f)
![Redis 7](https://img.shields.io/badge/Redis-7-dc382d)
![FreeSWITCH](https://img.shields.io/badge/FreeSWITCH-1.10-8a2be2)
![License MIT](https://img.shields.io/badge/License-MIT-yellow)

**快速入口**：[项目简介](#一项目简介) · [技术选型](#三技术选型) · [快速部署](#六快速部署) · [本地呼入呼出调试](#七本地呼入呼出调试) · [文档索引](#十文档索引)

> 📌 业务设计与验收文档以语雀知识库为准（见[第十章](#十文档索引)）；本 README 聚焦本地开发、部署与联调。

---

## 一、项目简介

AI律师话务系统是一套面向公共法律服务热线的**专业呼叫中心系统**，以**电话语音服务**为核心，参照12348热线的话务运营标准进行设计。系统基于RuoYi-Vue快速开发框架二次开发，集成智能语音识别（ASR）、语音合成（TTS）、智能路由、实时质检等能力，为坐席人员提供高效、智能的话务工作台，实现热线电话的接听、转接、录音、工单记录与闭环管理，保障7×24小时法律咨询热线畅通。


## 二、项目背景

为提升公共法律热线服务效率，解决传统话务系统人工依赖度高、服务标准化不足、质量监管困难等问题，本项目借鉴广东法律服务网“12348”热线的成功经验，结合RuoYi-Vue成熟的后台管理能力，打造一款**轻量、智能、易运维**的话务系统。系统重点解决以下痛点：

- 电话接入后快速识别用户意图，智能分配专业坐席
- 坐席通话过程中实时获取法律知识辅助，提升应答质量
- 全量通话录音与自动质检，确保服务规范
- 工单全流程跟踪，实现咨询、转办、反馈的闭环


## 三、技术选型

### 3.1 基础框架

基于 **RuoYi-Vue** 进行二次开发，利用其成熟的权限管理、代码生成、数据权限等基础能力，快速构建话务管理后台。

### 3.2 核心组件

| 层次 | 技术选型 | 说明 |
|------|----------|------|
| 后端框架 | Spring Boot 3.2.12 + Spring Security（JDK 17） | 提供 RESTful API 与安全认证，Maven 多模块（ai-admin/framework/system/common/quartz/generator） |
| ORM | MyBatis + PageHelper + Druid（druid-spring-boot-3-starter） | 数据访问、分页与连接池监控 |
| 管理端前端 | Vue 2.6 + Element UI 2.15 + Vuex/Vue Router + JsSIP | 坐席工作台与管理后台，内置浏览器 WebRTC 软电话 |
| 公众端前端 | Vue 2.6 + Element UI（aiuser-ui） | 当事人门户，含适老专区与 axe/Playwright 无障碍门禁 |
| 工作流 | 自研状态机 + SLA 策略 + 配置化流程 DSL | 工单流转支持管理端可视化编排与发布前校验；Flowable 未引入 |
| 语音网关 | SIP 协议（FreeSWITCH 1.10 / Asterisk）+ ESL/AMI | 电话接入、呼叫控制与事件订阅 |
| 语音识别 | 流式 ASR：阿里 DashScope `paraformer-realtime-v2` / OpenAI 兼容端点 / Mock；离线质检转写走 Whisper 兼容接口 | 实时转写通话内容（科大讯飞未接入） |
| 语音合成 | 流式 TTS：DashScope `cosyvoice-v1` / 内网 CosyVoice 2（OpenAI 兼容）/ Mock | IVR 与机器人语音播报 |
| 数据库 | MySQL 8.0 + Redis 7 | 业务数据存储、缓存、分布式锁与 Stream 事件队列 |
| 实时通信 | WebSocket（含 `/ws/voice`、`/ws/call`） | 坐席状态同步、来电弹屏、实时语音 |
| 可观测性 | Actuator + Prometheus + Grafana（`deploy/monitoring`） | 进程/业务指标与语音 SLO |
| 测试 | JUnit 5 + Mockito、Jest、Playwright（E2E/视觉/无障碍）、JMeter | 后端单测、前端单测、40 页视觉回归与容量压测 |


## 四、系统架构

```
┌─────────────────────────────────────────────────────────┐
│                   电话线路接入层                         │
│     PSTN / 运营商中继  →  SIP网关（FreeSWITCH）        │
└─────────────────────────────────────────────────────────┘
                           │
┌─────────────────────────────────────────────────────────┐
│                      IVR/排队机                         │
│      欢迎语播报 → 按键导航 → 技能组路由 → 坐席分配     │
└─────────────────────────────────────────────────────────┘
                           │
┌─────────────────────────────────────────────────────────┐
│                   坐席工作台（前端）                    │
│  ┌──────────┐ ┌──────────┐ ┌──────────┐ ┌─────────┐ │
│  │ 来电弹屏  │ │ 通话控制 │ │ 知识库   │ │ 工单录入 │ │
│  └──────────┘ └──────────┘ └──────────┘ └─────────┘ │
│  ┌──────────┐ ┌──────────┐ ┌──────────┐ ┌─────────┐ │
│  │ 录音回放 │ │ 质检评分 │ │ 统计看板 │ │ 状态切换 │ │
│  └──────────┘ └──────────┘ └──────────┘ └─────────┘ │
└─────────────────────────────────────────────────────────┘
                           │
┌─────────────────────────────────────────────────────────┐
│                   后端服务层（RuoYi-Vue）              │
│  呼叫控制 │ 坐席管理 │ 录音管理 │ 工单管理 │ 质检引擎 │
└─────────────────────────────────────────────────────────┘
                           │
┌─────────────────────────────────────────────────────────┐
│                   数据存储层                           │
│    MySQL（业务表） + Redis（缓存/队列） + 对象存储（录音）│
└─────────────────────────────────────────────────────────┘
```


## 五、核心功能模块

### 5.1 呼叫控制与路由

| 功能 | 说明 |
|------|------|
| IVR导航 | 自定义语音菜单，支持按键分流（如按1转合同纠纷，按2转劳动纠纷） |
| 智能路由 | 根据主叫号码历史记录、咨询类型、坐席技能等级，自动分配最优坐席 |
| 排队管理 | 当坐席全忙时，播放等待音，支持排队位置播报与超时溢出 |
| 黑名单/白名单 | 支持骚扰电话过滤与VIP用户优先接入 |

### 5.2 坐席工作台

| 功能 | 说明 |
|------|------|
| 来电弹屏 | 自动弹出用户信息（姓名、地区、历史通话记录、未完结工单） |
| 通话控制 | 接听、挂断、保持/恢复、转接（盲转/咨询转）、三方通话 |
| 坐席状态 | 就绪/忙碌/小休/离线，状态切换自动影响路由分配 |
| 知识库速查 | 内置法律知识库，支持关键词搜索，快速获取法条、案例 |
| 通话便签 | 通话过程中快捷记录关键信息，结束后自动生成摘要 |

### 5.3 工单管理

| 功能 | 说明 |
|------|------|
| 工单创建 | 通话结束后自动生成咨询工单，包含用户信息、咨询内容、坐席处理意见 |
| 工单流转 | 支持内部转办（转其他坐席/律师）、外部转办（转12345或司法所） |
| 工单跟踪 | 待处理、处理中、已办结、已关闭多状态跟踪，支持超时提醒 |
| 工单回访 | 支持对已办结工单进行电话回访，记录满意度 |

### 5.4 录音与质检

| 功能 | 说明 |
|------|------|
| 全程录音 | 所有通话自动录音，文件加密存储，支持在线播放与下载 |
| 自动转译 | 通过ASR将录音转为文本，方便检索与复核 |
| 智能质检 | 基于规则（如是否问候、是否使用禁用词、语速、静音时长）自动打分 |
| 人工抽检 | 管理人员可随机抽取录音，进行人工复核与评分 |

### 5.5 坐席与运营管理

| 功能 | 说明 |
|------|------|
| 坐席管理 | 增删改查坐席账号，分配技能组、设置排班 |
| 技能组管理 | 按法律专业（合同、劳动、刑事、婚姻等）划分技能组 |
| 通话报表 | 呼入量、呼出量、平均通话时长、平均等待时长、放弃率等 |
| 满意度统计 | 汇总用户按键评价或回访结果 |
| 质检报告 | 按坐席、技能组、时间段生成质检合格率统计 |


## 六、快速部署

### 6.0 方式一：Docker Compose 一键部署（推荐）

仓库已提供全容器化编排 `deploy/docker-compose.yml`，一条命令拉起 **MySQL 8.0 + Redis 7 + FreeSWITCH 1.10 + 后端 + 管理端前端 + 公众端前端**，数据库由全量基线 `deploy/docker/mysql/init/01-init.sql` 自动初始化（含表结构与种子数据，无需手工导 SQL）。

前置要求：已安装并启动 **Docker** 与 **Docker Compose v2**（Windows / macOS 安装 Docker Desktop 即可）。

```powershell
# Windows（PowerShell，仓库根目录执行）
powershell -ExecutionPolicy Bypass -File deploy\deploy.ps1
```

```bash
# Linux / macOS
chmod +x deploy/deploy.sh
./deploy/deploy.sh
```

常用参数：

| 参数 | 说明 |
|------|------|
| 无参 | 用仓库基线 `01-init.sql` 初始化，构建镜像并启动 |
| `-NoBuild` / `--no-build` | 跳过镜像构建（镜像已存在时加速重启） |
| `-DumpFromLocal` / `--dump-from-local` | 从本机已有的 `ai-law` 库导出覆盖基线（迁移场景，谨慎使用） |

启动后的服务与端口：

| 服务 | 地址 / 端口 | 说明 |
|------|-------------|------|
| 管理端前端（ai-ui） | http://localhost/ （80）、https://localhost/（443） | 坐席工作台与管理后台，默认 `admin/admin123` |
| 公众端前端（aiuser-ui） | http://localhost:8082/ 、https://localhost:8443/ | 公众/当事人门户 |
| 后端 API | 容器内 8080；健康探针 8081（`/actuator/health/readiness`） | 由 Nginx 反代，宿主不直接暴露 8080 |
| MySQL | 容器内 3306（默认 root/root，仅编排内网） | 库名 `ai-law`，业务账号 `ai_law` |
| FreeSWITCH | 5060 UDP/TCP、5066 WS、8021 ESL、16384-16484 UDP（RTP） | 分机 1003～1006 |

生产部署前**务必**复制 `deploy/.env.example` 为 `deploy/.env`，替换所有 `CHANGE_ME_*` 占位密钥与域名（`APP_SECRET_KEY`、`CALL_PBX_MEDIA_AUTH_KEY`、`VUE_APP_SIP_PASSWORD`、`TLS_SERVER_NAME` 等）；`APP_SECURITY_GUARD=true` 时 `deploy/preflight-prod.sh` 会在启动前强制校验弱口令与空密钥。

> 想用裸机 / IDE 方式开发调试，继续看下面的 6.1～6.5。

### 6.1 方式二：本地裸机开发环境要求

- **JDK 17**（Spring Boot 3.2.12，最低 17，不再支持 JDK 8）
- **Maven 3.8+**
- **MySQL 8.0**（容器镜像 `mysql:8.0`；基线脚本按 MySQL 8 导出）
- **Redis 6.0+**（容器镜像 `redis:7-alpine`）
- **Node.js 16+**（前端 Vue CLI 4 / Vue 2.6；建议 16 或 18）
- **FreeSWITCH 1.10+**（或 Asterisk；仅话务联调需要，纯后台开发可暂不启动）

### 6.2 数据库初始化（裸机）

```bash
# 创建数据库（库名用连字符 ai-law，SQL 中需反引号引用；业务账号名用下划线 ai_law）
mysql -u root -p -e "CREATE DATABASE \`ai-law\` DEFAULT CHARACTER SET utf8mb4;"

# 导入 RuoYi 基础表与 Quartz 调度表
mysql -u root -p ai-law < sql/ry_20250522.sql
mysql -u root -p ai-law < sql/quartz.sql

# 裸机全新库可继续按 6.2 下方分类与脚本头部说明选择业务基线/增量脚本；
# 不要不加核对地批量重放 sql/ 下全部 ai_system_*.sql、ai_*.sql。
# 历史增量脚本含重复菜单 ID（Docker 全量基线已改号折叠），
# 全新环境优先使用 Docker 全量基线，可避免顺序与重复问题。
```

> **菜单 ID 冲突（2026-11-24 复核）**：以下 6 个增量脚本存在 34 个 `sys_menu` 主键重叠，
> 不可在同一库上全量重放：`ai_admin_call_center_menu_20260716.sql`、
> `ai_admin_call_center_v2_menu_20260314.sql`、`ai_system_call_popup_p1_1_20260801.sql`、
> `ai_system_chat_p1_1_20260810.sql`、`ai_system_missed_call_p1_2_20260801.sql`、
> `ai_system_video_p1_2_20260810.sql`（另 `ai_system_callback_p2_1`、`ai_system_paid_service_p1_3`、
> `ai_system_risk_warning_p1_5`、`ai_system_consultation_center_p1_3` 各含 1～2 个重叠）。
> 冲突段为 3500–3545、3644–3655、3670–3671；`01-init.sql` 已通过改号解决
> （图文对话 3720–3725、视频咨询 3730–3735、有偿服务 3740–3745、风险预警 3750–3755）。
> **升级库（已执行过历史脚本）与空库的菜单 ID 会存在分叉，对账以实际库为准，禁止重放。**

> Docker 部署时数据库由 `deploy/docker/mysql/init/01-init.sql`（全量基线，含种子数据）
> 自动初始化：历史 ALTER 已折叠进建表语句，其中
> `ai_call_record`/`ai_call_record_archive.agent_id` 已为可空，
> `ai_call_agent_status` 与 `sys_user` 均已内置 `sip_extension` 列，无需再手工执行上述 ALTER。

**存量库升级路径**：先备份数据库，再按下列顺序处理：

1. 查看目标库已执行过的脚本、`sys_menu` 实际菜单 ID 与表结构，以实际库为准；
2. 阅读待执行脚本头部的日期、适用版本、幂等性与“执行一次/禁止重放/回填修复”说明；
3. 先执行结构或数据修复类前置脚本，再执行功能增量；菜单 ID 冲突段不得在同一库重复导入；
4. 带 `Run once`、`执行一次`、去重回填或 DDL 变更说明的脚本，按脚本要求只执行一次；
5. 执行后核对脚本给出的校验 SQL、菜单/权限与应用启动日志；异常时用备份恢复，不要通过重复执行冲突菜单脚本尝试修复。

裸机全新库或确需手工补脚本时，`sql/` 目录按以下五类顺序处理（同类内按文件名日期先后；历史冲突脚本仍须按上文规则筛选，不能整目录批量重放）：

| 顺序 | 类别 | 文件示例 | 说明 |
|------|------|----------|------|
| 1 | 框架基础 | `ry_20250522.sql`、`quartz.sql` | RuoYi 系统表与 Quartz 调度表，必装 |
| 2 | 业务基线 | `ai_lawyers_tables_20250623.sql`、`ai_user_tables_20231119.sql`、`ai_system_call_center_20260715.sql` 等 | 建表 + 早期种子数据 |
| 3 | 功能增量 | `ai_system_*.sql`、`ai_admin_*.sql`、`ai_lawyers_*.sql` | 按日期递增的功能表/菜单/字典 |
| 4 | 修复回填 | `*_fix_*.sql`、`*_repair_*.sql`、`config_lawyer_sip_*.sql`、`add_lawyer_users_*.sql` | 仅存量库需要，按脚本头部说明执行 |
| 5 | 临时冒烟 | `_temp/temp_*.sql`、`_temp/*_smoke_data.sql`、`_temp/*_smoke_cleanup.sql` | 统一收纳在 `sql/_temp/`，**禁止在生产执行**；造数后必须成对执行 cleanup |

> 第 5 类脚本已全部移入 `sql/_temp/` 子目录，与正式增量脚本物理隔离；仅供接口联调造数，`*_data.sql` 与同名 `*_cleanup.sql` 必须配对使用。
> 全新环境推荐直接用 Docker 全量基线，避免手工顺序带来的重复菜单 ID 与漏执行问题。

### 6.3 FreeSWITCH 安装与配置

1. 安装 FreeSWITCH 1.10+（Windows 版默认安装到 `C:\Program Files\FreeSWITCH`）
2. 确认 `conf/sip_profiles/internal.xml` 中开启了 WebSocket 监听：
   ```xml
   <param name="ws-binding"  value=":5066"/>
   <param name="wss-binding" value=":7443"/>
   ```
3. 律师坐席分机配置在仓库 `freeswitch-conf/directory/default/` 下，已预置 **1003～1006**
   （注册密码取 vars.xml 的 `$${default_password}`，默认 `1234`；工号 102～105 对应四位律师）。
   Docker 部署由 compose 卷挂载自动生效；裸机可用 `freeswitch-conf/deploy-agent-extensions.ps1` 一键下发。
4. 启动 FreeSWITCH（**Windows 下建议加 `-nonat` 参数避免 NAT 检测卡死**）：
   ```bat
   cd "C:\Program Files\FreeSWITCH"
   FreeSwitchConsole.exe -nonat -conf conf -log <项目目录>\.fs\log -db <项目目录>\.fs\db -run <项目目录>\.fs\run
   ```
5. 验证端口监听：
   ```
   5060/UDP  SIP 分机注册
   5066/TCP  SIP WebSocket（浏览器网页软电话接入）
   7443/TCP  SIP WSS
   8021/TCP  ESL（后端事件订阅）
   ```

### 6.4 后端启动

```bash
# 修改 ai-admin/src/main/resources/application.yml 中数据库、Redis、FreeSWITCH ESL 配置
# FreeSWITCH ESL 默认连接 127.0.0.1:8021，密码 ClueCon

# 编译打包
mvn clean install -DskipTests

# 启动
java -jar ai-admin/target/ai-admin.jar
```

后端启动后会自动连接 FreeSWITCH ESL，订阅呼叫事件。关键配置项：

```yaml
call:
  inbound:
    default-group-id: 104   # 默认技能组ID（综合咨询组）
  freeswitch:
    host: 127.0.0.1
    port: 8021
    password: ClueCon
```

### 6.5 前端启动

仓库包含两个前端工程，按需启动：

| 工程 | 定位 | 启动端口（dev） |
|------|------|----------------|
| `ai-ui` | 坐席工作台 + 管理后台 | `http://localhost/`（端口 80） |
| `aiuser-ui` | 公众/当事人门户（含适老与无障碍） | `http://localhost:81/`（端口 81） |

```bash
# 管理端（坐席/管理员）
cd ai-ui
npm install
npm run dev
```

```bash
# 公众端（另开一个终端）
cd aiuser-ui
npm install
npm run dev
```

管理端访问 `http://localhost/`，默认账号 **admin/admin123**；坐席联调使用律师账号 **zhangls/123456**（工号 102、分机 1003，见[第七章](#七本地呼入呼出调试)）。

> 端口可通过环境变量 `port` / `npm_config_port` 覆盖；两个前端的 `/dev-api` 代理默认指向本地后端 `http://localhost:8080`，可在各自 `vue.config.js` 中调整。

### 6.6 常用构建与测试命令

```bash
# 后端全量编译打包（跳过测试）
mvn clean install -DskipTests

# 后端全量测试（JUnit5 + Mockito，含覆盖率棘轮）
mvn test

# 管理端前端
cd ai-ui
npm run dev          # 本地开发
npm run build:prod   # 生产构建
npm run test:unit    # Jest 单测

# 公众端前端
cd aiuser-ui
npm run dev
npm run test:unit
npm run test:a11y    # Playwright + axe 无障碍门禁

# 容量压测（独立压测库，禁止生产；详见 perf/jmeter 与语雀 P7 文档）
powershell -File perf/jmeter/run-loadtest.ps1 -Scenario all -Tier 1
# 语音 /ws/voice 容量基线（默认 50 路、120s，mock 引擎）
powershell -File perf/jmeter/voice-capacity.ps1 -Sessions 50 -DurationSeconds 120 -Engine mock
```

> 压测前置：关闭验证码、用 `perf/sql/p1-prep-perf-data.sql` 预置坐席与话单池、ASR/TTS 保持 mock；压测后按脚本说明清理造数并还原开关。

---

## 七、本地呼入呼出调试

### 7.1 架构说明

本系统支持两种坐席接入方式：

| 接入方式 | 说明 | 适用场景 |
|----------|------|----------|
| 桌面软电话（MicroSIP/Zoiper） | 通过 UDP 注册到 FreeSWITCH 5060 端口 | 传统坐席、生产环境 |
| 浏览器网页软电话（WebRTC + JsSIP） | 坐席签入后自动通过 WebSocket 注册到 5066 端口 | 开发调试、无客户端部署 |

浏览器网页软电话在坐席**签入时自动注册** `sip_extension` 字段对应的分机号，**签出时自动注销**，无需手动配置软电话。

### 7.2 前置准备

1. 启动 MySQL、Redis、FreeSWITCH、后端、前端（见第六章）
2. 确认 FreeSWITCH 已注册分机：
   ```bat
   "C:\Program Files\FreeSWITCH\fs_cli.exe" -x "show registrations"
   ```
3. 如使用桌面软电话测试，可注册任一律师分机（1003～1006，密码均为 `1234`），例如 1003：
   - SIP 服务器：`198.18.0.1`（或 FreeSWITCH 绑定的 IP）
   - 端口：`5060`
   - 用户名/登录名：`1003`
   - 密码：`1234`
   - 传输协议：UDP

> **注意**：若机器安装了 Clash 等代理工具，FreeSWITCH 可能绑定到 Clash TUN 网卡地址 `198.18.0.1`。浏览器访问时需确保该地址可达，或将 Clash 的 TUN 模式临时关闭。

### 7.3 坐席签入（自动注册浏览器分机）

1. 浏览器访问 `http://localhost/`，使用律师账号登录（如 **zhangls/123456**，对应工号 102、分机 1003）。
   注意：admin 账号对应坐席（工号 100）未绑定 `sip_extension`，不能注册网页软电话，仅用于后台管理。
2. 浏览器地址栏右侧弹出麦克风权限请求时，点击**允许**（WebRTC 通话必需）
3. 进入呼叫中心工作台，点击**签入**（工号 102）
4. 观察右上角坐席状态栏：
   - 🟡 `分机 1003 注册中…` → 正在通过 WebSocket 连接 FreeSWITCH
   - 🟢 `分机 1003 已就绪` → 注册成功，可接听来电
   - 🔴 `分机 1003 注册失败` → 鼠标悬停查看错误原因
5. 后端验证：
   ```bat
   fs_cli -x "show registrations"
   ```
   应看到 1003 分机通过 `network_proto=ws` 注册。

### 7.4 呼入测试（1004 拨打 1003）

1. 确保桌面软电话 1004（或另一浏览器登录 lils 签入）已注册，坐席 102（分机 1003）已签入且状态为"空闲"
2. 用软电话 1004 拨打 **1003**
3. 事件链路：

```
FreeSWITCH CHANNEL_CREATE
    → 后端 ESL 捕获（DefaultInboundCallHandler）
    → 插入话单（ai_call_record，agent_id 暂空，分配后回填）
    → ACD 分配坐席（AgentDispatchServiceImpl，策略 round_robin）
    → 桥接分机 1003（uuid_transfer → user/1003）
    → 浏览器收到来电（SipIncomingAlert 浮层 + 来电弹屏）
    → 点击"接听"（WebRTC 建立语音通道）
    → 通话中可：保持/转接/三方/挂机
    → CHANNEL_HANGUP → 话单闭环（end_time/duration/status）
```

4. 后端实时日志（`logs/sys-info.log`）关键字段：
   ```
   [ESL] 入站来话 1004 -> 1003
   [Inbound] 收到来话 caller=1004 dnis=1003
   分配成功：主叫[1004] → 坐席[张律师] 技能组[综合咨询组]
   bridgeToAssignedAgent: 桥接坐席 ext=1003 result=true
   ```

### 7.5 呼出测试

1. 坐席签入后，在工作台外呼面板输入目标号码（如另一部分机 1004）
2. 点击外呼，后端通过 ESL 向 FreeSWITCH 发送 originate 命令
3. FreeSWITCH 先呼叫坐席分机 1003，坐席接听后再呼叫被叫号码
4. 通话建立后同样支持保持、转接、挂机等操作

### 7.6 常用调试命令

```bat
# 查看已注册分机
fs_cli -x "show registrations"

# 查看当前通话通道
fs_cli -x "show channels"

# 查看 sofia profile 状态（含 WS/WSS 绑定地址）
fs_cli -x "sofia status profile internal"

# 查看 SIP 中继状态
fs_cli -x "sofia status gateway"

# 实时查看事件（类似 tcpdump）
fs_cli -x "events plain CHANNEL_CREATE CHANNEL_ANSWER CHANNEL_HANGUP"
```

### 7.7 常见问题排查

| 问题 | 原因 | 解决方法 |
|------|------|----------|
| 浏览器分机一直"注册中…" | 5 秒轮询重复注册导致连接被杀 | 已修复（agent.js 增加 Promise 守卫）；强制刷新页面 |
| FreeSWITCH 启动卡住（68MB 内存不监听端口） | NAT/UPnP 检测卡死 | 启动时加 `-nonat` 参数 |
| 话单插入失败 `Field 'agent_id' doesn't have a default value` | 来话先落单后分配坐席，而列被建成 NOT NULL | 全量基线 01-init.sql 已将两张话单表 agent_id 建为可空；存量库手工执行 `ALTER TABLE ai_call_record MODIFY COLUMN agent_id bigint DEFAULT NULL` |
| 律师分机（1003～1006）软电话未注册导致 FreeSWITCH 崩溃 | B-leg 无法建立 | 使用浏览器自动注册（坐席 sip_extension 须非空，admin 坐席无分机不可用于通话），确保 5066 端口可达 |
| 浏览器无法获取麦克风 | 非 HTTPS/localhost 访问 | 通过 `http://localhost/` 访问，或配置 HTTPS（WSS 7443） |
| ESL 连接断开 | FreeSWITCH 重启 | 后端自动重连，查看日志 `[ESL-127.0.0.1] 鉴权成功` |

---

## 八、项目特色

- ✅ **话务为核心的全渠道协同**：聚焦电话咨询与呼叫中心闭环，并配套图文对话、视频咨询等扩展渠道
- ✅ **深度集成RuoYi-Vue**：利用框架现成的权限、日志、代码生成，缩短开发周期
- ✅ **智能辅助**：ASR 实时转译、RAG 法条/知识检索、Copilot 回复与工单辅助，减轻坐席负担
- ✅ **灵活路由**：基于技能组、负载、优先级的多策略分配
- ✅ **全链路质检**：自动+人工双重保障，提升服务质量
- ✅ **工单闭环**：从咨询到回访，全程可追溯


## 九、后续规划

当前仓库已具备大模型/RAG 问答与 Copilot 辅助、robot 语音回合、实时情绪识别、仿真评测、语音 SLO 指标和容量影子压测等基础能力；后续重点是真实环境验收、效果调优与运营深化：

- 深化 RAG/Copilot 的法条与工单推荐质量、引用可核验性和评测集常态化运行
- 完善 robot 通话内 OTP 写操作、回访/短信等业务动作与语音会话链路的生产接线
- 推进预测式外呼、主动服务策略与外呼结果闭环
- 基于实时情绪识别与质检数据做预警、复核和坐席辅导运营
- 推进真实录音 ASR 金标准、真实容量基线、成本指标和生产通知渠道接入
- 支持与第三方政务平台（如 12345）工单互通


## 十、文档索引

业务设计与验收文档统一维护在**语雀知识库「HMC开源」→「AI-lawyer」目录**；仓库保留本部署/开发 README、子工程 README 和代码/脚本内必要说明，业务文档正文以语雀为准。

| 文档 | 链接 |
|---|---|
| AI律师话务系统综合文档 V2.0 | https://www.yuque.com/wengxiulin/gp6u6a/pun8a91kfh791tr0 |
| 项目操作手册 | https://www.yuque.com/wengxiulin/gp6u6a/ulk94bdsfdem7uwx |
| 优化方向调研报告 V1.0 | https://www.yuque.com/wengxiulin/gp6u6a/rqccg6dw32l9ab63 |
| 代码结构盘点与优化规划 V1.0 | https://www.yuque.com/wengxiulin/gp6u6a/mmv876ixargouhul |
| 容量基线与压测常态化 P7 | https://www.yuque.com/wengxiulin/gp6u6a/rwl70gi4qca4bh8n |
| 下一步开发计划 V1.2 | https://www.yuque.com/wengxiulin/gp6u6a/next-dev-plan-v1 |
| 7.12 待决策项材料（ASR/TTS/备案/声纹/容量） | https://www.yuque.com/wengxiulin/gp6u6a/ai-lawyer-712-decision-brief |

> 自 2026-11-11 起语雀为业务文档唯一维护源，本地 `doc/` 已移除；仓库仅保留部署开发 README、子工程说明和代码内注释，不维护独立业务文档正文。

---

## 十一、当前状态与待办边界

当前代码侧能力已基本就绪，**未完成项主要集中在真实环境验收与外部依赖，而非功能开发**。截至 2026-12 的语雀台账，与本仓库相关的开放项：

- **P1 首轮容量压测未执行**：脚本与造数 SQL 已就绪（`perf/jmeter/`、`perf/sql/p1-prep-perf-data.sql`），缺独立压测环境与 `results/` 基线产物；禁止在生产压测。
- **五项决策待确认**：ASR 路线、TTS 供应商与音色、算法备案、声纹边界、语音容量目标（见上方「7.12 待决策项材料」）。
- **P3 生产安全待预发实测签字**：回调验签、ESL/AMI 口令、短信上行/媒体 fork 密钥、默认管理员与 SIP 密码等，代码与 `preflight-prod.sh` 已就绪，需预发环境逐项验证；生产环境变量见 `deploy/.env.example`。
- **P5 质量补网**：自动化测试已收口，剩 NVDA 真实读屏人工签字与发版前 40 页视觉回归人工确认。
- **P6 现场项**：真实域名/证书、FreeSWITCH 的 vars/acl/sip_profiles/dialplan 纳管、存量库菜单 ID 对账、上线 SQL 顺序空库演练。
- **P7 外部开量**：真实 ASR/TTS/LLM 与 PBX 下行媒体、双声道录音 FreeSWITCH 改造、机器人写操作确认帧与短信通道、微信渠道凭证、信创数据库试用镜像回归。

> 详细台账以语雀「HMC开源」知识库为准；本 README 不维护逐项施工记录。