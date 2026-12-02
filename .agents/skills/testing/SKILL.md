---
name: testing
description: Select and run the project's build, test, and acceptance checks for a change, then report the evidence and any blocked checks.
---

# 测试验证

1. 将验收条件映射到检查，优先采用[项目索引](../../../docs/ai-workflow/README.md)的真实命令和执行目录。
2. 按变更影响覆盖正常、异常、边界和回归。涉及 SSE 时关注事件内容、断开和错误。涉及模型、检索或 MCP 时先确认测试服务、数据和权限。
3. 记录命令、退出状态、可获得的结果数量和未覆盖场景，按[质量门禁](../../../docs/ai-workflow/policy.md)报告状态。
4. 将失败证据交给郁离。验证角色可以检查和复跑测试，业务修复由获授权的实现角色负责。
