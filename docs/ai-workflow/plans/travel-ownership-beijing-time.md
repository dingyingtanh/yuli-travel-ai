# TRAVEL-OWNERSHIP v1.2

用户回复「批准」，确认实施 v1.2。SQL 中的时间统一使用北京时间，示例为 `2026-04-22 11:59:18`。

## 字段与口径

| 数据库字段 | 使用场景 |
| --- | --- |
| `trips.created_at` | 行程创建时间 |
| `conversations.created_at` | 对话创建时间 |
| `conversations.updated_at` | 最近发起问答的时间 |
| `conversation_turns.created_at` | 问答回合发起时间 |

- MySQL 使用 `DATETIME(3)` 存北京时间，字段注释标明时区。查询和导出需要按用户示例显示时，格式化为 `YYYY-MM-DD HH:mm:ss`。保留毫秒可延续现有的排序和聊天回合先后。
- 后端用明确的 `Asia/Shanghai` 转换时间，统一 JDBC 读写。API 的毫秒时间戳和现有 JSON 数据格式沿用，行程活动的 `HH:mm` 继续表示目的地当地时刻。
- 若需求只涉及查看，另一种方式是保留现有时间戳并在查询时转换。此方案选用数据库日期列，以便直接在 MySQL 中查看和按日期查询。

## 实施和数据迁移

- 修改 MySQL 与 H2 建表脚本、行程与对话的时间读写、相关测试和数据库说明。新库初始化直接采用新的列类型。
- 为已有 MySQL 库准备独立迁移脚本。切换前确认目标库、相关表和旧列类型，备份原值，预检超出 MySQL 日期范围或因历史时区回拨无法无损转换的记录。先把旧毫秒时间戳换算成北京时间并回填，再验证记录数、对应时间和排序后切换列类型。
- MySQL 表结构切换需要维护窗口，避免旧应用与新列类型同时运行。业务库的实际迁移在确认目标与备份后执行。

## 验收与回滚

- 用独立 MySQL 8 与 H2 验证新增和已有数据的读写。核对 `2026-04-22T03:59:18Z` 对应 `2026-04-22 11:59:18`，越过北京时间零点时日期正确，改变 JVM 或数据库会话时区时存储口径一致。
- 核对同一秒内的多个对话回合按原顺序读取，原有行程、对话和账号隔离测试继续通过。
- 在隔离库验证迁移前后数据比对及回滚。回滚按备份恢复旧结构并保留迁移期间的新增数据，随后启动上一版本。

## MySQL 升级操作

有旧表的库需要在停写并完成备份后切换。用迁移账号设置当前终端的 `YULI_TRAVEL_DATABASE_URL`、`YULI_TRAVEL_DATABASE_USER` 和 `YULI_TRAVEL_DATABASE_PASSWORD`。该账号需要读取、写入、修改受影响的表及维护其索引的权限。

在后端模块目录用 JDK 17 编译并取得 JDBC 驱动路径。

```powershell
.\mvnw.cmd compile dependency:build-classpath "-DincludeScope=runtime" "-Dmdep.outputFile=target/migration-classpath.txt"
$jdbcDriver = ((Get-Content -Raw target/migration-classpath.txt).Trim() -split ';' |
    Where-Object { [IO.Path]::GetFileName($_) -like 'mysql-connector-j-*.jar' })
java "-Dfile.encoding=UTF-8" -cp "target/classes;$jdbcDriver" dbtools/BeijingTimeMigration.java check yuli_travel
```

核对 `check` 返回的数据库及列类型，确认旧后端已停止，备份保存在受控位置。然后执行切换并再次检查。

```powershell
java "-Dfile.encoding=UTF-8" -cp "target/classes;$jdbcDriver" dbtools/BeijingTimeMigration.java up yuli_travel
java "-Dfile.encoding=UTF-8" -cp "target/classes;$jdbcDriver" dbtools/BeijingTimeMigration.java check yuli_travel
```

实际数据库名与 `yuli_travel` 不同时，在每条命令末尾传入实际库名。中断后在继续停写的条件下复跑同一方向。需要切回原版本时，停写、备份并将 `up` 换成 `rollback`。迁移工具会以当前时间列为准重新换算，因此可以保留切换后新增的时间值。

查询列值时可保留毫秒精度，按秒展示时可使用以下写法。

```sql
SELECT DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s') AS created_at_beijing
FROM trips;
```

## 验证记录

- Java 17 Maven Wrapper 离线 `validate test` 退出码 0。89 项通过，10 项在线 AI 用例和 1 项显式启用的 MySQL 用例在该轮跳过。
- 独立 MySQL 8.0.22 会话时区为 `-04:00`，运行 JVM 使用 `America/Los_Angeles`。H2 和 MySQL 的定向集成用例 6 项全部通过，覆盖秒显示、北京时间跨日、同一秒内回合顺序、重启恢复、无效时间返回 400。
- 在独立旧版 MySQL 库执行 `up` 和 `rollback`，核对列类型、注释、时间索引及逐行时间值。升级后新增和编辑的记录可准确回退到毫秒时间戳。将超范围值放到最后检查的列时，迁移预检拒绝，并保留全部旧列。模拟已有一列切换、另一列只回填部分数据的情况，继续运行后正确完成全部转换。
- 只读复核本机 `3306/yuli_travel` 时，4 个列已全部是 `DATETIME(3)`。核对 1 条行程的 SQL 时间和 JSON 时间戳，差异为 0。该库无需执行迁移或停止现有服务。
