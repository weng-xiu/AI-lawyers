# AI-lawyers 管理端（ai-ui）

坐席工作台 + 管理后台前端，基于 **Vue 2.6 + Element UI 2.15 + Vuex + Vue Router**，内置 JsSIP/WebRTC 浏览器软电话。

- 开发端口：**80**（见 `vue.config.js`，可用环境变量 `port` 覆盖）
- 后端代理：`/dev-api` → 本地后端 `http://localhost:8080`（`vue.config.js` / `.env.development`）
- 公众/当事人门户在同级目录 [`../aiuser-ui`](../aiuser-ui/README.md)（端口 81）

## 快速开始

```bash
# 在仓库根目录进入前端工程
cd ai-ui

# 安装依赖（如遇 npm 下载慢，可使用镜像源）
npm install --registry=https://registry.npmmirror.com

# 启动开发服务（默认端口 80）
npm run dev
```

浏览器访问 http://localhost/ ，默认管理员 **admin/admin123**；坐席联调使用律师账号 **zhangls/123456**（工号 102、分机 1003）。

## 软电话开关（重要）

`.env.development` 中的 SIP 相关变量控制浏览器软电话行为：

| 变量 | 默认 | 说明 |
|------|------|------|
| `VUE_APP_SIP_ENABLED` | `false` | `true` 时坐席签入自动向 FreeSWITCH 注册 WebSocket 分机；**本地未启动 FreeSWITCH 时保持 `false`**，避免控制台持续报 5066 连接错误 |
| `VUE_APP_SIP_WS_URL` | `ws://localhost:5066` | FreeSWITCH WebSocket SIP 地址 |
| `VUE_APP_SIP_DOMAIN` | `198.18.0.1` | SIP 域（装了 Clash 等代理时可能是 TUN 网卡地址，详见根 README 第七章） |
| `VUE_APP_SIP_PASSWORD` | `1234` | 分机注册密码（与 `freeswitch-conf` 一致） |

> 修改环境变量后需重启 `npm run dev`。完整呼入/呼出联调链路见根目录 [README 第七章](../README.md#七本地呼入呼出调试)。

## 测试

```bash
# Jest 单元测试（全部）
npm run test:unit

# 等价的直接调用
npx jest --config jest.config.js --runInBand

# Playwright 端到端业务链路
npm run test:e2e

# 40 页截图级视觉回归（对比 tests/visual/*.snapshots 基线）
npm run test:visual

# 页面有意变更后更新视觉基线
npm run test:visual:update
```

- 单测与业务 E2E 用例位于 `tests/unit`、`tests/e2e`；视觉回归位于 `tests/visual`（含 `pages.js` 路由清单与 `NVDA-checklist.md` 人工读屏验收表）。
- 视觉基线与 NVDA 人工签字属于**发版前**验收项，日常开发只需跑相关单测。

## 构建

```bash
# 构建测试环境
npm run build:stage

# 构建生产环境
npm run build:prod
```

构建产物输出到 `dist/`（已被 Git 忽略）。生产镜像由 `deploy/docker/frontend/` 下的 Dockerfile + Nginx 配置打包，详见根目录 [README 第六章](../README.md#六快速部署)。

## 目录概览

```
ai-ui/
├── src/
│   ├── api/            # 后端接口封装（按业务域组织）
│   ├── views/          # 页面（呼叫中心、工单、质检、系统管理等）
│   ├── components/     # 通用组件（含 crudPage、错误态/骨架屏等）
│   ├── store/          # Vuex（坐席状态、权限、字典等）
│   ├── utils/          # request 拦截器、SIP/JsSIP 封装等
│   └── router/         # 静态路由 + 后端动态菜单
├── tests/              # unit / e2e / visual
├── .env.development    # 开发环境变量（含 SIP 开关）
└── vue.config.js       # 端口与 /dev-api 代理
```
