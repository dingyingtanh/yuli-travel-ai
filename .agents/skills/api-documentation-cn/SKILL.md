---
name: api-documentation-cn
description: Write and review Simplified Chinese documentation for added or changed public APIs, classes, functions, tool contracts, and important business logic. Use for SQL table or column comments, database field semantics, and business date-time changes. Skip unrelated prose and styling.
---

# 中文接口、关键逻辑与数据库备注

1. 从实际 diff、签名和调用方确认本次涉及的公开入口、公共类型、关键业务逻辑、SQL 表及字段。新建表检查全部字段。
2. 公共类注明职责和约束。公开入口用中文说明用途、输入输出和单位，按实际行为补充权限、错误、副作用、幂等和兼容性。使用语言惯用的文档注释，关键逻辑说明原因、边界及失败处理。
3. 按[编码规范](../../../docs/ai-workflow/standards.md#sql-与业务日期时间)为每张表和每个字段维护准确、非空的中文备注，覆盖主键、关联键和审计字段。使用原生元数据备注，有方言限制时按规范维护版本化数据字典。同步迁移和实际生成源。
4. 业务日期时间字段备注明确北京时间。核对 `Asia/Shanghai`、`2026-04-22 11:59:18` 这样的默认展示、实际存储精度、会话与连接池时区、默认时间和往返转换。
5. 对照代码、契约及生成结果检查缺失、占位和过时说明。有隔离数据库时核对迁移后元数据及相关时间行为。记录实际覆盖范围、存量缺口、检查结果和未验证项。
