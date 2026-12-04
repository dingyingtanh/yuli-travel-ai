---
name: software-architecture
description: Analyze this project's architecture, module boundaries, dependencies, and API contracts when designing a major feature or evaluating a structural change.
---

# 架构分析

1. 从[项目索引](../../../docs/ai-workflow/README.md)定位实际入口、配置和调用方，用源码及测试核对依赖方向。
2. 涉及聊天链路时，沿 Vue 的 SSE 请求、Vite 代理、Spring 控制器和 AI 服务追踪契约。涉及检索、模型或 MCP 时，核对外部依赖和数据流。
3. 优先延续现有模块及契约。记录方案、必要的备选、影响文件、兼容性、风险、验收与回滚，并标明待验证的假设。
4. 接口设计列出中文用途、输入输出、权限及失败语义。设计数据库结构时按[编码规范](../../../docs/ai-workflow/standards.md#sql-与业务日期时间)列出表和字段的中文备注及北京时间口径。
5. 架构分析默认只读。重大方案按[审批流程](../../../docs/ai-workflow/policy.md)交给郁离，批准后核对实现与方案的一致性。
