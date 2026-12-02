---
name: debugging
description: Reproduce an application defect, failing check, or regression and trace its cause before making a targeted fix.
---

# 排障分析

1. 记录预期、实际症状、环境和最小复现。输出日志前移除凭据、用户消息及敏感配置。
2. 沿[项目索引](../../../docs/ai-workflow/README.md)的调用链建立可验证的假设。聊天故障可分别检查 SSE 客户端、代理、服务端事件和模型、检索或工具响应。
3. 优先用本地、非破坏性检查定位问题。对每项结论记录证据，无法复现时说明已查范围和缺失条件。
4. 将根因、修复范围和回归条件交给郁离。授权范围内的修复应重跑原复现及相关检查。
