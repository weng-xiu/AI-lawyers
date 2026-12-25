# AI-lawyers 公众端（aiuser-ui）

面向当事人/公众的门户前端，基于 **Vue 2.6 + Element UI 2.15 + Vuex + Vue Router**，包含咨询提交、工单进度、消息、评价、适老专区与无障碍支持。

- 开发端口：**81**（见 `vue.config.js`，可用环境变量 `port` 覆盖）
- 后端代理：`/dev-api` → 本地后端 `http://localhost:8080`
- 坐席/管理后台在同级目录 [`../ai-ui`](../ai-ui/README.md)（端口 80）

## 快速开始

```bash
cd aiuser-ui

# 安装依赖（可选国内镜像）
npm install --registry=https://registry.npmmirror.com

# 启动开发服务（默认端口 81）
npm run dev
```

浏览器访问 http://localhost:81/ 。生产镜像由 `deploy/docker/aiuser-frontend/` 打包，Compose 中通过 **8082（HTTP）/ 8443（HTTPS）** 暴露，详见根目录 [README 第六章](../README.md#六快速部署)。

## 主要页面（`src/views/`）

| 页面 | 说明 |
|------|------|
| `Home.vue` / `ServiceNav.vue` | 首页与服务导航 |
| `SubmitQuestion.vue` / `ConsultationResult.vue` | 提交咨询与结果（AI 问答/转人工） |
| `ConsultationHistory.vue` | 咨询历史 |
| `MyTickets.vue` / `TicketProgress` | 我的工单与进度跟踪 |
| `Messages.vue` | 消息通知 |
| `EvaluationPage.vue` | 服务评价 |
| `MyChannels.vue` | 渠道绑定（含微信等渠道适配） |
| `ElderlyZone.vue` | 适老专区（关怀模式、大字号等） |
| `Login.vue` / `Register.vue` | 登录与注册 |

## 测试与无障碍

```bash
# Jest 单元测试（7 个 spec：首页、工单、消息、适老/关怀模式等）
npm run test:unit

# Playwright + axe-core 无障碍扫描
npm run test:a11y

# 无障碍门禁（CI 同款，输出报告并按阈值判定）
npm run test:a11y:gate

# 首次运行 E2E/a11y 前安装 Chromium
npm run install:chromium
```

- 单测位于 `tests/unit/`；无障碍用例与门禁脚本位于 `tests/a11y/`（`axe-scan.spec.js`、`run-gate.js`、`report.js`）。
- 无障碍以 **axe 自动门禁**为准；NVDA 等真实读屏器的人工验收清单在管理端 `ai-ui/tests/visual/NVDA-checklist.md`，发版前统一签字。

## 构建

```bash
npm run build:prod     # 生产构建 → dist/
npm run build:stage    # 预发构建
```

## 目录概览

```
aiuser-ui/
├── src/
│   ├── api/         # 公众端接口封装（/aiuser/* 等）
│   ├── views/       # 页面（见上表）
│   ├── components/  # 通用组件
│   ├── store/       # Vuex（关怀模式、用户态等）
│   ├── router/      # 路由
│   └── utils/       # request 等工具
└── tests/           # unit / a11y
```
