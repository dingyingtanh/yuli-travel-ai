---
name: code-review
description: Review a proposed or completed change for correctness, compatibility, security regressions, and missing verification before delivery.
---

# 代码审查

1. 确认用户要求、批准范围和受影响的仓库。阅读实际 diff、调用方和相关测试，应用[编码规范](../../../docs/ai-workflow/standards.md)。
2. 按影响检查输入、异常、并发、兼容性和测试覆盖。聊天链路变更尤其关注会话隔离、SSE 事件、错误处理和外部工具权限。
3. 核对本次公开契约及关键逻辑的中文说明与真实行为。涉及 SQL 时检查表和字段中文备注、迁移保留情况及北京时间语义。需要运行证据时核对迁移后元数据和实际读写结果。
4. 每项发现给出严重度、文件与行号、触发条件、影响和修复建议。重点报告可验证且影响交付的问题。
5. 默认只读，向郁离返回审查范围、发现和未覆盖事项。单会话代行时标明审查是否独立。
