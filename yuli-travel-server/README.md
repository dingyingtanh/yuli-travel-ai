# 郁离·智旅后端

基于 Java 17、Spring Boot 和 LangChain4j，为旅行助手提供账号与会话、行程管理、AI 行程规划和流式问答。旅行知识库通过 RAG 参与回答，并可通过 MCP 调用联网搜索工具。账号、行程和对话历史保存在 MySQL。

![郁离·智旅后端架构图。Vue 前端连接 Spring Boot 服务，后端使用 MySQL 持久化数据，并接入对话模型、RAG 和 MCP 工具。](../docs/images/backend-overview.png)

## 本地运行

### 1. 准备运行环境

- 安装 JDK 17，将 `JAVA_HOME` 指向 JDK 安装目录。Maven Wrapper 首次运行会下载项目固定的 Maven 版本。
- 在本地 MySQL 8 创建 `yuli_travel` 数据库，准备拥有该库建表和读写权限的专用账号。后端启动时初始化表结构。
- 准备 OpenAI 兼容对话服务、DashScope 嵌入模型和智谱 MCP 搜索的配置与密钥。

### 2. 配置后端

在 `yuli-travel-server` 目录中将 [.env.example](.env.example) 复制为 `.env`，填写 MySQL 参数，并追加模型与工具变量。下面的模型地址与值均为占位符。

```properties
YULI_TRAVEL_DATABASE_URL=jdbc:mysql://127.0.0.1:3306/yuli_travel
YULI_TRAVEL_DATABASE_USER=yuli_travel
YULI_TRAVEL_DATABASE_PASSWORD=your_database_password
YULI_CHAT_BASE_URL=https://provider.example/v1
YULI_CHAT_MODEL=your_chat_model
YULI_CHAT_API_KEY=your_chat_api_key
YULI_EMBEDDING_MODEL=your_dashscope_embedding_model
YULI_EMBEDDING_API_KEY=your_dashscope_api_key
YULI_MCP_API_KEY=your_zhipu_api_key
```

`.env` 每行采用 `KEY=VALUE`，值外无需加引号。带反斜杠或非 ASCII 字符的值按[运行配置约定](../docs/ai-workflow/README.md#运行配置)转义。真实密钥保存在本机的 `.env` 或环境变量中，`.env` 已被 Git 忽略。

### 3. 启动和使用

在 `yuli-travel-server` 目录执行，应用会从该目录读取 `.env`，并从类路径载入项目内置的旅行知识库。

Windows PowerShell

```powershell
$env:SPRING_PROFILES_ACTIVE = 'env'
.\mvnw.cmd spring-boot:run
```

macOS 或 Linux

```bash
SPRING_PROFILES_ACTIVE=env ./mvnw spring-boot:run
```

访问 `http://localhost:8081/api/auth/session`，服务会返回当前登录信息和 CSRF 令牌。按[前端运行说明](../yuli-travel-web/README.md)启动 Web 项目后，在浏览器中注册或登录，即可开始问答和保存行程。

## 代码入口

| 内容 | 路径或接口 |
| --- | --- |
| 启动入口 | `AiCodeHelperApplication` |
| 账号会话 | `/api/auth` |
| 流式问答 | `POST /api/ai/conversations/{id}/turns`，通过 SSE 返回文本和完成事件 |
| 行程管理与规划 | `/api/trips` 和 `/api/ai/itineraries` |
| RAG 旅行知识库 | [`src/main/resources/docs`](src/main/resources/docs) |

## 验证

在后端目录执行 `./mvnw.cmd validate test`（Windows）或 `./mvnw validate test`（macOS/Linux）。默认测试通过 H2 和模型替身验证业务行为。真实模型和 MySQL 实库验收的配置见[项目验证入口](../docs/ai-workflow/README.md#验证入口)。
