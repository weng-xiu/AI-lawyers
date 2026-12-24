# AI-lawyers 管理端（ai-ui）

## 开发

```bash
# 在仓库根目录进入前端工程
cd ai-ui

# 安装依赖（如遇 npm 下载慢，可使用镜像源）
npm install --registry=https://registry.npmmirror.com

# 启动开发服务（默认端口见 vue.config.js，当前为 80）
npm run dev
```

浏览器访问 `http://localhost:80`；后端地址与代理配置见 `.env.development` 和 `vue.config.js`。

## 测试与构建

```bash
# 运行 Jest 单元测试
npx jest --config jest.config.js --runInBand

# 构建测试环境
npm run build:stage

# 构建生产环境
npm run build:prod
```

构建产物输出到 `dist/`，该目录已被 Git 忽略。
