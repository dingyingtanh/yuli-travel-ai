# 星空舰队项目工作流

在 Codex 中打开 `yuli-travel-ai` 根目录。根目录的 [AGENTS.md](../../AGENTS.md) 是统一规则入口。本项目按《郁离｜星空舰队 AI 软件开发工作流 · 最终统一版》（FINAL-2026.12，2026-12-03）接入，项目内以[工作流政策](policy.md)和[编码规范](standards.md)为准。

项目级规则覆盖工作区内全部目录，包括 `yuli-travel-server` 和 `yuli-travel-web`。在本工作区的子目录启动会话时，Codex 按项目根目录到当前目录的路径发现规则。跨目录任务还需主动读取目标目录已有的规则。 [Codex 项目规则发现](https://learn.chatgpt.com/docs/agent-configuration/agents-md) · [Skills 作用域](https://learn.chatgpt.com/docs/build-skills)

## 架构索引

郁离·智旅提供流式聊天页面，由 Vue 前端调用 Spring Boot 后端，后端通过 LangChain4j 接入模型、检索和业务 MCP 工具。

| 目录 | 技术栈与入口 |
| --- | --- |
| `yuli-travel-web` | Vue 3、JavaScript、Vite 5。依赖和脚本见 `package.json`，解析版本见 `package-lock.json`。应用入口为 `src/main.js`，聊天组件为 `src/components/ChatRoom.vue`。 |
| `yuli-travel-server` | Java 17、Spring Boot 3.4.5、Maven Wrapper。LangChain4j 各组件版本以 `pom.xml` 为准。启动入口为 `AiCodeHelperApplication`。 |
| `yuli-travel-agent` | 预留目录，目前 AI 编排在后端的 `cn.huke.xingji.aicodehelper.ai` 包。 |
| `yuli-travel-ai-brand` | 图标与品牌资料见[品牌说明](../../yuli-travel-ai-brand/README.md)。 |

本地开发时，`vite.config.js` 将端口 `3000` 下的 `/api` 请求代理到后端 `8081`。前端通过 `/api/auth` 注册、登录与退出。已登录页面使用与会话绑定的令牌访问行程和对话。聊天通过 `POST /api/ai/conversations/{id}/turns` 提交正文，由 `AiController` 返回 SSE。后端将完整回复保存后发送完成事件。

`AiCodeHelperServiceFactory` 组装流式模型，并通过 `RagConfig` 和 `McpConfig` 配置 RAG 检索和 MCP 工具。知识库资源位于后端的 `src/main/resources/docs`。修改流式接口前，核对前端事件处理、会话归属及外部服务失败行为。

## Git 版本管理

根仓库跟踪 `yuli-travel-server`、`yuli-travel-web` 的源码和测试，以及工作区规则、文档和品牌源文件。克隆根仓库即可获取前后端源码。开发前按下方验证入口准备依赖和本地运行配置。Git 忽略本地运行配置、依赖目录、构建产物和品牌压缩包。

从根目录检查跟踪和忽略状态。

```powershell
git status --short
git ls-files -- yuli-travel-server/pom.xml yuli-travel-web/package.json
git check-ignore -v -- yuli-travel-server/.env yuli-travel-server/src/main/resources/application-local.yml yuli-travel-web/dist/
```

## 项目技能

| 技能 | 使用情形 |
| --- | --- |
| [software-architecture](../../.agents/skills/software-architecture/SKILL.md) | 架构、边界、接口和技术方案 |
| [api-documentation-cn](../../.agents/skills/api-documentation-cn/SKILL.md) | 公开契约与关键逻辑的中文说明、SQL 表和字段备注、北京时间 |
| [debugging](../../.agents/skills/debugging/SKILL.md) | 故障复现、调用链和根因分析 |
| [code-review](../../.agents/skills/code-review/SKILL.md) | 审查变更、兼容性与漏测 |
| [testing](../../.agents/skills/testing/SKILL.md) | 验收条件、构建、测试与证据 |

以上为项目自定义技能。技能未被客户端发现时，可显式读取相应 `SKILL.md`。舰船代号与英文角色映射见[舰队协作](policy.md#舰队协作)，实际委派以当前会话权限及可用角色为准。

## 验证入口

| 工作目录 | 命令 | 用途与前置条件 |
| --- | --- | --- |
| `yuli-travel-ai` | `pwsh -NoProfile -File ./docs/ai-workflow/verify.ps1` | 在 PowerShell 7 中只读检查规则入口、工作流文档链接、UTF-8 与项目技能元数据。 [检查脚本](verify.ps1) |
| `yuli-travel-web` | `npm ci`、`npm run build` | 使用 Node.js 24 和 npm 11，按锁文件准备依赖。开发时用 `npm run dev`，本地预览用 `npm run preview`。 |
| `yuli-travel-server` | `./mvnw.cmd validate` | 将当前终端的 `JAVA_HOME` 指向 JDK 17。项目 Maven Wrapper 固定为 Maven 3.9.16。 |
| `yuli-travel-server` | `./mvnw.cmd test` | 默认用替身验证流式聊天和日志脱敏。真实模型、RAG 和 MCP 联调需显式设置 `YULI_RUN_LIVE_AI_TESTS=true`，运行前确认测试账号、网络和预算。 |
| `yuli-travel-server` | `./mvnw.cmd spring-boot:run` | 使用 Java 17、Maven 构建依赖和项目本地服务配置启动。 |

后端的 `src/test/java` 中已有集成测试。Maven 依赖已缓存时可用 `./mvnw.cmd -o validate` 做离线基线。若 Windows Wrapper 初始化失败，可使用已安装的同版本 Maven 执行 `mvn -o validate`，Wrapper 版本见后端的 `.mvn/wrapper/maven-wrapper.properties`。测试输出按[质量门禁](policy.md#质量门禁)保留命令、状态及实际限制。

### 运行配置

账号、行程和对话历史使用 MySQL 8，默认连接 `127.0.0.1:3306/yuli_travel`。在 MySQL 中准备独立数据库及有该库建表和读写权限的账号。从 `yuli-travel-server` 目录启动时，Spring Boot 会读取该目录的 `.env`。可从 `.env.example` 复制并填写 `YULI_TRAVEL_DATABASE_URL`、`YULI_TRAVEL_DATABASE_USER` 和 `YULI_TRAVEL_DATABASE_PASSWORD`。每行写 `KEY=VALUE`，值外不加引号。值里的反斜杠写作 `\\`，非 ASCII 字符用 `\uXXXX` 转义。运行环境中同名变量的优先级更高。若本机 YAML 中已有直接设置的 `spring.datasource`，移除这部分旧设置后再使用 `.env`。

应用启动时在目标库执行版本化建表脚本。现有 H2 文件 `data/yuli-travel.mv.db` 和旧版浏览器草稿仍保存在原处，使用新库时需注册账号。默认离线测试使用独立 H2 库。

行程创建时间、对话创建及更新时间和问答回合时间以北京时间存入 MySQL `DATETIME(3)`。升级已有的毫秒时间戳列前，按[北京时间升级说明](plans/travel-ownership-beijing-time.md#mysql-升级操作)迁移。接口的时间戳继续以毫秒为单位。

MySQL 实库验收使用专用测试库。将 `YULI_TRAVEL_MYSQL_TEST_URL` 指向本机的 `yuli_travel_test` 或同前缀的隔离库，并在本机设置 `YULI_TRAVEL_MYSQL_TEST_USER` 和 `YULI_TRAVEL_MYSQL_TEST_PASSWORD`，然后运行 `./mvnw.cmd "-Dtest=MySqlOwnershipIntegrationTest" test`。

从后端模块目录启动时，默认 `local` profile 仍可读取已有的 `src/main/resources/application-local.yml`。构建资源和新打包的 JAR 会排除该私有文件。已有旧产物按原配置的敏感级别保管。

使用环境注入启动时，设置 `SPRING_PROFILES_ACTIVE=env`，通过运行环境提供以下参数。

| 用途 | 环境变量 |
| --- | --- |
| 对话模型 | `YULI_CHAT_BASE_URL`、`YULI_CHAT_MODEL`、`YULI_CHAT_API_KEY` |
| DashScope 嵌入模型 | `YULI_EMBEDDING_MODEL`、`YULI_EMBEDDING_API_KEY` |
| MCP | `YULI_MCP_API_KEY` |

### Codex 会话自检

在本项目根目录新开 Codex 聊天时，可用下面的提示核对实际发现情况。

> 请保持只读。列出当前规则来源、实际可用的项目 Skills 和子 Agent、项目验证命令，以及英文命名、中文接口说明、SQL 表和字段备注、北京时间格式和重要方案审批的要求。区分文档声明、实际发现和已执行的检查。
