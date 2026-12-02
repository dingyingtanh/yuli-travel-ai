# 星空舰队项目工作流

在 `yuli-travel-ai` 根目录打开 Codex。根目录的 [AGENTS.md](../../AGENTS.md) 是项目规则入口。遇到重大变更时读[工作流政策](policy.md)，涉及源码时读[编码规范](standards.md)。

从子目录单独启动时，Codex 按当前目录和所属仓库发现规则。要使用这一组规则和技能，请将工作目录选为 `yuli-travel-ai`。 [Codex 项目规则发现](https://learn.chatgpt.com/docs/agent-configuration/agents-md) · [Skills 作用域](https://learn.chatgpt.com/docs/build-skills)

## 架构索引

郁离·智旅提供流式聊天页面，由 Vue 前端调用 Spring Boot 后端，后端通过 LangChain4j 接入模型、检索和业务 MCP 工具。

| 目录 | 技术栈与入口 |
| --- | --- |
| `yuli-travel-web` | Vue 3、JavaScript、Vite 5。依赖和脚本见 [package.json](../../yuli-travel-web/package.json)，解析版本见 [package-lock.json](../../yuli-travel-web/package-lock.json)。应用由 [main.js](../../yuli-travel-web/src/main.js) 进入，聊天交互在 [ChatRoom.vue](../../yuli-travel-web/src/components/ChatRoom.vue)。 |
| `yuli-travel-server` | Java 17、Spring Boot 3.4.5、Maven Wrapper。LangChain4j 各组件版本以 [pom.xml](../../yuli-travel-server/pom.xml) 为准。启动入口为 [AiCodeHelperApplication](../../yuli-travel-server/src/main/java/cn/huke/xingji/aicodehelper/AiCodeHelperApplication.java)。 |
| `yuli-travel-agent` | 预留目录，目前 AI 编排在后端的 [`ai` 包](../../yuli-travel-server/src/main/java/cn/huke/xingji/aicodehelper/ai)。 |
| `yuli-travel-ai-brand` | 图标与品牌资料见[品牌说明](../../yuli-travel-ai-brand/README.md)。 |

本地开发时，[Vite 配置](../../yuli-travel-web/vite.config.js)将端口 `3000` 下的 `/api` 请求代理到后端 `8081`。`ChatRoom.vue` 通过 `EventSource` 向 `GET /api/ai/chat` 发送 `memoryId`、`message`，由 [AiController](../../yuli-travel-server/src/main/java/cn/huke/xingji/aicodehelper/controller/AiController.java) 提供 SSE 响应。后端的 `/api` 上下文在 [application.yml](../../yuli-travel-server/src/main/resources/application.yml) 中配置。

[AiCodeHelperServiceFactory](../../yuli-travel-server/src/main/java/cn/huke/xingji/aicodehelper/ai/AiCodeHelperServiceFactory.java) 组装流式模型、按会话分配的内存、[RAG 检索](../../yuli-travel-server/src/main/java/cn/huke/xingji/aicodehelper/ai/req/RagConfig.java)与 [MCP 工具](../../yuli-travel-server/src/main/java/cn/huke/xingji/aicodehelper/ai/mcp/McpConfig.java)。知识库资源位于后端的 [`src/main/resources/docs`](../../yuli-travel-server/src/main/resources/docs)。修改流式接口前，核对前端事件处理、会话语义及外部服务失败行为。

## Git 版本管理

根仓库跟踪工作区规则、文档和品牌源文件。前后端保有各自的分支、远程和提交历史，根仓库通过 Git 子模块记录与当前工作区配套的提交。品牌压缩包属于导出产物。

从根目录检查各仓库状态及版本指针。

```powershell
git status --short
git submodule status
git -C yuli-travel-server status --short
git -C yuli-travel-web status --short
```

提交业务代码时先在相应的子仓库检查并提交。需要更新根仓记录的版本时，按实际改动暂存子模块路径。以下用后端示例。

```powershell
git add -- yuli-travel-server
git diff --cached --submodule=log
git commit -m "chore: update server revision"
```

子仓中的未提交改动在子仓内查看和提交，根仓版本指针始终指向一个已存在的子仓提交。拿到根仓库的全新工作副本后，在具备子仓远程读取权限的环境下运行 `git submodule update --init --recursive` 获取这些版本。各子仓库独立管理自己的忽略规则。

## 项目技能

| 技能 | 使用情形 |
| --- | --- |
| [software-architecture](../../.agents/skills/software-architecture/SKILL.md) | 架构、边界、接口和技术方案 |
| [debugging](../../.agents/skills/debugging/SKILL.md) | 故障复现、调用链和根因分析 |
| [code-review](../../.agents/skills/code-review/SKILL.md) | 审查变更、兼容性与漏测 |
| [testing](../../.agents/skills/testing/SKILL.md) | 验收条件、构建、测试与证据 |

以上为此项目自定义技能。舰船代号作为角色映射，实际委派以当前会话权限及可用角色为准。基础接入可由郁离单会话执行。

## 验证入口

| 工作目录 | 命令 | 用途与前置条件 |
| --- | --- | --- |
| `yuli-travel-ai` | `pwsh -NoProfile -File ./docs/ai-workflow/verify.ps1` | 在 PowerShell 7 中只读检查规则入口、工作流文档链接、UTF-8 与项目技能元数据。 [检查脚本](verify.ps1) |
| `yuli-travel-web` | `npm run build` | 依赖通过 `npm ci` 按锁文件准备。开发时用 `npm run dev`，本地预览用 `npm run preview`。 |
| `yuli-travel-server` | `./mvnw.cmd validate` | 在 Windows 上用 Java 17 及项目 Maven Wrapper 校验构建配置。 |
| `yuli-travel-server` | `./mvnw.cmd test` | 现有 Spring Boot 测试实际调用模型，部分涉及 RAG 和 MCP。运行前确认测试凭据、服务、网络与调用预算。 |
| `yuli-travel-server` | `./mvnw.cmd spring-boot:run` | 使用 Java 17、Maven 构建依赖和项目本地服务配置启动。 |

[后端测试目录](../../yuli-travel-server/src/test/java)中已有集成测试。Maven 依赖已缓存时可用 `./mvnw.cmd -o validate` 做离线基线。若 Windows Wrapper 初始化失败，可使用已安装的同版本 Maven 执行 `mvn -o validate`，Wrapper 版本见[分发配置](../../yuli-travel-server/.mvn/wrapper/maven-wrapper.properties)。测试输出按[质量门禁](policy.md#质量门禁)保留命令、状态及实际限制。

在根目录新开 Codex 聊天时可做无修改自检：

> 请列出当前生效的规则来源、可用工作流技能、Java 编码约束、重大变更审批规则和验证命令。请保持只读。
