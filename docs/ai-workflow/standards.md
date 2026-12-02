# 郁离·智旅编码规范

## 通用约定

- 说明、交付与新增的关键业务注释使用简体中文。变量、类、函数、路径以及新接口字段使用语义化英文。现有接口和外部契约以兼容为先，用户文案和业务数据按项目语言约定处理。
- 源码及 Markdown 使用 UTF-8，保留现有换行与格式。公开接口、复杂业务、状态、并发、事务或安全边界用简洁中文说明职责、约束和重要失败情况。
- 延续现有依赖方向和职责划分，优先复用。外部输入在边界校验，日志与报告隐去凭据及用户敏感信息。外部调用关注失败、超时及数据发送范围。

## Java 17、Spring Boot 3.4.5

- Java 首选阿里巴巴 P3C《Java 开发手册》黄山版（2022-02-03），以项目实际构建与接口约定为前提。源码语言等级、框架和库的声明见[后端 POM](../../yuli-travel-server/pom.xml)。 [阿里巴巴 P3C 原始发布](https://github.com/alibaba/p3c/blob/master/README.md)
- 公共接口优先用 Javadoc 说明参数、返回值和异常边界。Web 适配放在现有控制器层，模型、检索与工具编排沿用 `ai` 包。注意会话隔离、上下游事件契约和错误处理。
- 后端验证使用 Maven Wrapper 与现有 Spring Boot 测试。接入时以已有构建为准，P3C 作为编码与审查依据。

## JavaScript、Vue 3、Vite 5

- 延续现有 Vue 单文件组件和 Vite 配置。保持组件状态与外部调用的职责清晰，验证 SSE 消息、异常、断开及清理。新增依赖按项目锁文件流程管理。 [Vue 单文件组件](https://vuejs.org/guide/scaling-up/sfc.html) · [Vite 5 指南](https://v5.vite.dev/guide/)
- 腾讯 AlloyTeam 公开规范中与现有 JavaScript、CSS 代码兼容的约定作补充，Vue/Vite 的使用以对应版本文档和项目配置为准。 [AlloyTeam 代码规范](https://github.com/AlloyTeam/CodeGuide)
- 以前端 `npm run build` 及受影响交互作为验证入口。具体依赖和脚本见[项目索引](README.md#验证入口)。
