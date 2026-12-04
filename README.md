# 郁离·智旅 · Yuli Travel AI

郁离·智旅是一款 AI 旅行规划工具。你可以按目的地、天数、人数和预算生成每日行程，也可以在旅行问答中先讨论路线，再把合适的回复保存到「我的旅行」。

![郁离·智旅的杭州三日行程，展示每日安排、预算和路线入口](docs/images/trip-planner.png)

*行程规划界面，图中使用演示数据。*

## 可以做什么

- **规划行程**。生成每日安排，比较省钱、轻松和亲子方案，编辑活动或重新编排单日路线。
- **咨询旅行助手**。进行流式问答，查看历史对话，将完整回复整理为可编辑行程。
- **管理出行准备**。记录预算和清单，查看路线，下载行程 PDF。

## 项目组成

| 项目 | 职责 |
| --- | --- |
| [旅行前端](yuli-travel-web/README.md) | Vue 3 和 Vite 构建的行程规划、旅行问答与账号界面 |
| [应用后端](yuli-travel-server/README.md) | Spring Boot 提供账号、行程和对话接口，使用 LangChain4j 接入模型、检索和 MCP |
| [品牌资源](yuli-travel-ai-brand/README.md) | 原始标识、不同尺寸的 PNG 图标和浏览器标签页图标 |

## 快速开始

准备 JDK 17、MySQL 8、Node.js 24 和 npm 11，以及对话模型、DashScope 嵌入模型和 MCP 所需的本地配置。

1. 克隆仓库并进入项目目录。

   ```bash
   git clone https://github.com/dingyingtanh/yuli-travel-ai.git
   cd yuli-travel-ai
   ```

2. 按[后端使用说明](yuli-travel-server/README.md)创建数据库、配置本地 `.env` 并启动后端。默认监听 `8081`，接口以 `/api` 开头。
3. 另开终端，从仓库根目录启动前端。

   ```bash
   cd yuli-travel-web
   npm ci
   npm run dev
   ```

4. 打开 [http://localhost:3000](http://localhost:3000)，创建账号并登录。在「行程规划」里生成第一份行程，或在「旅行问答」里咨询助手。

开发和验证入口见[项目工作流](docs/ai-workflow/README.md)。
