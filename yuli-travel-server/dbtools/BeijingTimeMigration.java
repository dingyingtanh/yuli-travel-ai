import cn.huke.xingji.aicodehelper.persistence.BeijingDatabaseTime;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MySQL 8 离线维护工具。check 只读；up 和 rollback 均要求停写、备份且保持停写直至全部检查通过。
 * 每个字段的换名、约束与索引切换在一条 InnoDB ALTER 中完成。中断后用原方向命令重新执行。
 * 另一个类型的值保留在可空备份列中。反向切换时按当前权威列重新回填，以涵盖后来新增或修改的记录。
 */
public class BeijingTimeMigration {
    private static final String MARKER = "TRAVEL-OWNERSHIP v1.2 迁移暂存或备份列";
    private static final int BATCH = 500;

    private enum Format {
        MILLIS("BIGINT", "_v11_ms"), BEIJING("DATETIME(3)", "_v12_bj");
        final String sql;
        final String suffix;

        Format(String sql, String suffix) {
            this.sql = sql;
            this.suffix = suffix;
        }

        Format other() {
            return this == MILLIS ? BEIJING : MILLIS;
        }

        Object read(ResultSet rows, int position) throws SQLException {
            return this == MILLIS ? rows.getObject(position, Long.class) : rows.getObject(position, LocalDateTime.class);
        }
    }

    private record Index(String name, String columns) {}
    private record Field(String table, String name, List<String> keys, Index index, String description) {
        String label() { return table + "." + name; }
        String shadow(Format kind) { return name + kind.suffix; }
        String comment(Format kind) {
            if (kind == Format.MILLIS) return description + "，Unix 时间戳（毫秒）";
            if ("updated_at".equals(name)) return "最近发起问答的北京时间（Asia/Shanghai），空对话使用创建时间，毫秒精度";
            return description + "，北京时间（Asia/Shanghai），毫秒精度";
        }
    }

    private static final List<Field> FIELDS = List.of(
            new Field("trips", "created_at", List.of("owner_id", "trip_id"),
                    new Index("ix_trips_owner_created", "owner_id,created_at,trip_id"), "行程创建时间"),
            new Field("conversations", "created_at", List.of("id"), null, "对话创建时间"),
            new Field("conversations", "updated_at", List.of("id"),
                    new Index("ix_conversations_owner", "owner_id,updated_at,id"), "最近发起问答的时间，空对话使用创建时间"),
            new Field("conversation_turns", "created_at", List.of("id"),
                    new Index("ix_turns_conversation", "conversation_id,created_at"), "问答回合的发起时间"));

    private record Column(Format format, boolean nullable, String comment) {}
    private record State(Format active, boolean shadowExists) {}
    private enum Pass { PREFLIGHT, FILL, VERIFY }

    public static void main(String[] args) {
        try {
            if (args.length != 2 || !List.of("check", "up", "rollback").contains(args[0]) || args[1].isBlank()) {
                throw new IllegalArgumentException("用法：BeijingTimeMigration.java check|up|rollback <目标数据库名>");
            }
            String url = System.getenv("YULI_TRAVEL_DATABASE_URL");
            String user = System.getenv("YULI_TRAVEL_DATABASE_USER");
            String password = System.getenv("YULI_TRAVEL_DATABASE_PASSWORD");
            if (url == null || !url.startsWith("jdbc:mysql://") || user == null || user.isBlank() || password == null) {
                throw new IllegalArgumentException("请显式设置 MySQL JDBC 地址、用户名和密码的 YULI_TRAVEL_DATABASE_* 环境变量。");
            }
            Format desired = switch (args[0]) {
                case "up" -> Format.BEIJING;
                case "rollback" -> Format.MILLIS;
                default -> null;
            };
            try (Connection reader = DriverManager.getConnection(url, user, password);
                 Connection writer = desired == null ? null : DriverManager.getConnection(url, user, password)) {
                String uuid = identity(reader, args[1]);
                if (writer != null && !uuid.equals(identity(writer, args[1]))) {
                    throw new IllegalStateException("读写连接指向不同的实例。");
                }
                // 关闭连接时自动释放。业务停写由运维维护窗口保证。
                try (var st = reader.createStatement();
                     var rows = st.executeQuery("SELECT GET_LOCK(CONCAT('yuli_time_',LEFT(SHA2(DATABASE(),256),48)),0)")) {
                    if (!rows.next() || rows.getInt(1) != 1) throw new IllegalStateException("此库正在执行时间列检查或迁移。");
                }
                migrate(reader, writer, desired);
            }
            System.out.println("完成，已核对全部四个时间列。");
        } catch (SQLException e) {
            System.err.printf("数据库操作未完成（SQLState=%s，错误码=%d）。保持停写，排除原因后重跑相同命令。%n",
                    e.getSQLState(), e.getErrorCode());
            System.exit(1);
        } catch (IllegalArgumentException | IllegalStateException e) {
            System.err.println(e.getMessage());
            System.exit(1);
        }
    }

    private static String identity(Connection db, String expectedName) throws SQLException {
        try (var st = db.createStatement(); var rows = st.executeQuery("SELECT DATABASE(), VERSION(), @@server_uuid")) {
            if (!rows.next() || !expectedName.equals(rows.getString(1)) || !rows.getString(2).startsWith("8.")) {
                throw new IllegalStateException("已连接的库名或 MySQL 主版本与预期不符。");
            }
            return rows.getString(3);
        }
    }

    private static void migrate(Connection reader, Connection writer, Format desired) throws SQLException {
        var initial = new LinkedHashMap<Field, State>();
        var counts = new LinkedHashMap<Field, Long>();
        // 任何一列、数值或索引不兼容时，在第一次 DDL 前中止。
        for (Field f : FIELDS) {
            State state = inspect(reader, f);
            initial.put(f, state);
            long count = scan(reader, null, f, state.active, Pass.PREFLIGHT);
            counts.put(f, count);
            System.out.printf("%s：当前 %s，已校验 %d 行，迁移备用列%s。%n",
                    f.label(), state.active.sql, count, state.shadowExists ? "存在" : "不存在");
        }
        if (desired == null) return;
        writer.setAutoCommit(false);
        for (Field f : FIELDS) {
            State state = initial.get(f);
            if (state.active == desired) continue;
            String shadow = f.shadow(desired);
            if (!state.shadowExists) {
                ddl(writer, "ALTER TABLE " + f.table + " ADD COLUMN " + shadow + " " + desired.sql + " NULL COMMENT '" + MARKER + "'");
            }
            requireCount(f, counts.get(f), scan(reader, writer, f, state.active, Pass.FILL));
            requireCount(f, counts.get(f), scan(reader, null, f, state.active, Pass.VERIFY));
            String change = "ALTER TABLE " + f.table + " CHANGE COLUMN " + f.name + " " + f.shadow(state.active)
                    + " " + state.active.sql + " NULL COMMENT '" + MARKER + "', CHANGE COLUMN " + shadow + " " + f.name
                    + " " + desired.sql + " NOT NULL COMMENT '" + f.comment(desired) + "'";
            if (f.index != null) {
                change += ", DROP INDEX " + f.index.name + ", ADD INDEX " + f.index.name + " (" + f.index.columns + ")";
            }
            ddl(writer, change);
            State current = inspect(reader, f);
            if (current.active != desired || !current.shadowExists) throw new IllegalStateException(f.label() + " 切换结果不符。");
            requireCount(f, counts.get(f), scan(reader, null, f, desired, Pass.VERIFY));
            System.out.println(f.label() + " 已切换为 " + desired.sql);
        }
    }

    private static void requireCount(Field f, long expected, long actual) {
        if (expected != actual) throw new IllegalStateException(f.label() + " 行数发生变化，请核对停写状态。");
    }

    private static void ddl(Connection db, String sql) throws SQLException {
        try (Statement st = db.createStatement()) { st.executeUpdate(sql); }
    }

    private static State inspect(Connection db, Field f) throws SQLException {
        var columns = new LinkedHashMap<String, Column>();
        try (var st = db.prepareStatement("""
                SELECT c.column_name, c.column_type, c.is_nullable, c.column_comment, t.engine
                  FROM information_schema.columns c JOIN information_schema.tables t
                    ON t.table_schema=c.table_schema AND t.table_name=c.table_name
                 WHERE c.table_schema=DATABASE() AND c.table_name=? AND c.column_name IN (?,?,?)
                """)) {
            st.setString(1, f.table);
            st.setString(2, f.name);
            st.setString(3, f.shadow(Format.MILLIS));
            st.setString(4, f.shadow(Format.BEIJING));
            try (var rows = st.executeQuery()) {
                while (rows.next()) {
                    String type = rows.getString(2);
                    Format kind = type.matches("bigint(?:\\([0-9]+\\))?") ? Format.MILLIS :
                            "datetime(3)".equals(type) ? Format.BEIJING : null;
                    if (kind == null || !"InnoDB".equalsIgnoreCase(rows.getString(5))) {
                        throw new IllegalStateException(f.label() + " 类型或存储引擎不符。");
                    }
                    columns.put(rows.getString(1), new Column(kind, "YES".equals(rows.getString(3)), rows.getString(4)));
                }
            }
        }
        Column active = columns.get(f.name);
        if (active == null || active.nullable || columns.containsKey(f.shadow(active.format))) {
            throw new IllegalStateException(f.label() + " 当前列缺失、允许空值或有意外的同类型备用列。");
        }
        Column shadow = columns.get(f.shadow(active.format.other()));
        if (shadow != null && (shadow.format == active.format || !shadow.nullable || !MARKER.equals(shadow.comment))) {
            throw new IllegalStateException(f.label() + " 备用列与迁移标记不符，请核对后再处理。");
        }
        checkIndexes(db, f);
        return new State(active.format, shadow != null);
    }

    private static void checkIndexes(Connection db, Field f) throws SQLException {
        Map<String, List<String>> indexes = new LinkedHashMap<>();
        try (var st = db.prepareStatement("""
                SELECT index_name, column_name, non_unique, collation, sub_part, index_type, is_visible
                  FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name=?
                 ORDER BY index_name, seq_in_index
                """)) {
            st.setString(1, f.table);
            try (var rows = st.executeQuery()) {
                while (rows.next()) {
                    String name = rows.getString(1), column = rows.getString(2);
                    indexes.computeIfAbsent(name, k -> new ArrayList<>()).add(column);
                    boolean trackedIndex = f.index != null && f.index.name.equals(name);
                    if (trackedIndex && (rows.getInt(3) != 1 || !"A".equals(rows.getString(4))
                            || rows.getObject(5) != null || !"BTREE".equals(rows.getString(6)) || !"YES".equals(rows.getString(7)))) {
                        throw new IllegalStateException(f.label() + " 关联索引定义不符。");
                    }
                    if ((!trackedIndex && f.name.equals(column)) || f.shadow(Format.MILLIS).equals(column)
                            || f.shadow(Format.BEIJING).equals(column)) {
                        throw new IllegalStateException(f.label() + " 存在额外的时间索引，需先制定保留方案。");
                    }
                }
            }
        }
        if (!f.keys.equals(indexes.get("PRIMARY")) || f.index != null && !List.of(f.index.columns.split(",")).equals(indexes.get(f.index.name))) {
            throw new IllegalStateException(f.label() + " 的主键或时间索引列顺序不符。");
        }
    }

    /** 流式扫描权威列，校验无损转换及时间顺序。回填用第二个连接按主键分批提交。 */
    private static long scan(Connection reader, Connection writer, Field f, Format source, Pass pass) throws SQLException {
        String keys = String.join(",", f.keys);
        String shadow = f.shadow(source.other());
        String select = "SELECT " + keys + "," + f.name + (pass == Pass.PREFLIGHT ? "" : "," + shadow)
                + " FROM " + f.table + " ORDER BY " + f.name + "," + keys;
        String where = String.join("=? AND ", f.keys) + "=?";
        long count = 0;
        long previousMillis = Long.MIN_VALUE;
        LocalDateTime previousTime = LocalDateTime.MIN;
        try (Statement read = reader.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
             PreparedStatement update = writer == null ? null :
                     writer.prepareStatement("UPDATE " + f.table + " SET " + shadow + "=? WHERE " + where)) {
            read.setFetchSize(Integer.MIN_VALUE);
            try (ResultSet rows = read.executeQuery(select)) {
                while (rows.next()) {
                    count++;
                    int pos = f.keys.size() + 1;
                    long millis;
                    LocalDateTime wall;
                    try {
                        Object raw = source.read(rows, pos);
                        if (raw == null) throw new DateTimeException("缺少时间");
                        millis = source == Format.MILLIS ? (Long) raw : BeijingDatabaseTime.toEpochMillis((LocalDateTime) raw);
                        wall = BeijingDatabaseTime.toDatabase(millis);
                        if (BeijingDatabaseTime.toEpochMillis(wall) != millis || source == Format.BEIJING && !wall.equals(raw)) {
                            throw new DateTimeException("不能还原时间");
                        }
                    } catch (DateTimeException | ArithmeticException invalid) {
                        throw new IllegalStateException(f.label() + " 的第 " + count + " 个排序值不能无损转换，未覆盖该值。");
                    }
                    if (millis < previousMillis || wall.isBefore(previousTime)) {
                        throw new IllegalStateException(f.label() + " 的时间顺序无法无损保留。");
                    }
                    previousMillis = millis;
                    previousTime = wall;
                    if (pass == Pass.PREFLIGHT) continue;
                    Object expected = source == Format.MILLIS ? wall : millis;
                    Object stored = source.other().read(rows, pos + 1);
                    if (pass == Pass.VERIFY && !expected.equals(stored)) {
                        throw new IllegalStateException(f.label() + " 有无法匹配的备用值，停止切换。");
                    }
                    if (pass == Pass.FILL && !expected.equals(stored)) {
                        update.setObject(1, expected);
                        for (int i = 0; i < f.keys.size(); i++) update.setString(i + 2, rows.getString(i + 1));
                        update.addBatch();
                    }
                    if (pass == Pass.FILL && count % BATCH == 0) {
                        update.executeBatch();
                        writer.commit();
                    }
                }
                if (pass == Pass.FILL) {
                    update.executeBatch();
                    writer.commit();
                }
            }
        }
        return count;
    }
}
