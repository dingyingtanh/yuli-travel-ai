package cn.huke.xingji.aicodehelper.chat;

import cn.huke.xingji.aicodehelper.persistence.BeijingDatabaseTime;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import jakarta.annotation.PostConstruct;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** 对话的读取和写入均以服务端认证的账号为边界。 */
@Repository
@DependsOnDatabaseInitialization
public class ConversationStore {

    public record Conversation(String id, String title, long createdAt, long updatedAt) { }
    public record Turn(String id, String question, String answer, String status, long createdAt) { }
    public record TurnKey(String owner, String conversationId, String turnId) { }

    private static final RowMapper<Conversation> CONVERSATION = (row, index) -> new Conversation(
            row.getString("id"), row.getString("title"), epochMillis(row, "created_at"), epochMillis(row, "updated_at"));
    private static final RowMapper<Turn> TURN = (row, index) -> new Turn(row.getString("id"),
            row.getString("question"), row.getString("answer"), row.getString("status"), epochMillis(row, "created_at"));
    private static final String OWNED_TURNS = """
            SELECT t.id, t.question, t.answer, t.status, t.created_at
              FROM conversation_turns t JOIN conversations c ON c.id = t.conversation_id
             WHERE c.owner_id = ? AND c.id = ?
            """;

    private final JdbcTemplate jdbc;

    public ConversationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 单实例重启时，上次进程留下的生成任务已经中断。 */
    @PostConstruct
    public void recoverInterruptedTurns() {
        verifyTimeColumns();
        jdbc.update("UPDATE conversation_turns SET status = 'failed', answer = '' WHERE status = 'pending'");
    }

    // CREATE TABLE IF NOT EXISTS 不会升级既有表。恢复任务前检查四列，避免旧库被部分修改。
    private void verifyTimeColumns() {
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            String database = connection.getMetaData().getDatabaseProductName();
            String expectedType = switch (database) {
                case "MySQL" -> "DATETIME";
                case "H2" -> "TIMESTAMP";
                default -> throw new IllegalStateException("无法检查数据库的北京时间列类型。");
            };
            try (Statement statement = connection.createStatement()) {
                checkColumnTypes(statement, "SELECT created_at FROM trips WHERE 1=0", expectedType);
                checkColumnTypes(statement, "SELECT created_at,updated_at FROM conversations WHERE 1=0", expectedType);
                checkColumnTypes(statement, "SELECT created_at FROM conversation_turns WHERE 1=0", expectedType);
                if ("MySQL".equals(database)) checkMysqlTimePrecision(statement);
            } catch (SQLException failure) {
                throw new IllegalStateException("无法核实北京时间列，请先运行北京时间数据库迁移。", failure);
            }
            return null;
        });
    }

    private static void checkColumnTypes(Statement statement, String sql, String expectedType) throws SQLException {
        try (ResultSet result = statement.executeQuery(sql)) {
            ResultSetMetaData columns = result.getMetaData();
            for (int column = 1; column <= columns.getColumnCount(); column++) {
                if (!expectedType.equalsIgnoreCase(columns.getColumnTypeName(column))
                        || ("TIMESTAMP".equals(expectedType) && columns.getScale(column) != 3)) {
                    throw new IllegalStateException("请先运行北京时间数据库迁移。");
                }
            }
        }
    }

    // Connector/J 对 DATETIME 的 JDBC scale 固定返回 0，实际小数秒精度以库内元数据为准。
    private static void checkMysqlTimePrecision(Statement statement) throws SQLException {
        try (ResultSet count = statement.executeQuery("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema=DATABASE() AND data_type='datetime' AND datetime_precision=3
                  AND ((table_name IN ('trips','conversations','conversation_turns') AND column_name='created_at')
                        OR (table_name='conversations' AND column_name='updated_at'))
                """)) {
            if (!count.next() || count.getInt(1) != 4) {
                throw new IllegalStateException("请先运行北京时间数据库迁移。");
            }
        }
    }

    private static long epochMillis(ResultSet row, String column) throws SQLException {
        return BeijingDatabaseTime.toEpochMillis(row.getObject(column, LocalDateTime.class));
    }

    public List<Conversation> list(String owner) {
        return jdbc.query("""
                SELECT id, title, created_at, updated_at FROM conversations
                 WHERE owner_id = ? ORDER BY updated_at DESC, id
                """, CONVERSATION, owner);
    }

    public Conversation create(String owner) {
        long now = System.currentTimeMillis();
        LocalDateTime databaseTime = BeijingDatabaseTime.toDatabase(now);
        var conversation = new Conversation(UUID.randomUUID().toString(), "新对话", now, now);
        jdbc.update("INSERT INTO conversations (id, owner_id, title, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
                conversation.id(), owner, conversation.title(), databaseTime, databaseTime);
        return conversation;
    }

    public List<Turn> turns(String owner, String id) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM conversations WHERE owner_id = ? AND id = ?",
                Integer.class, owner, id) == 0) {
            throw missing();
        }
        return jdbc.query(OWNED_TURNS + " ORDER BY t.created_at, t.id", TURN, owner, id);
    }

    /** 锁定归属匹配的对话行，每次只允许一个待完成的回合。锁在模型启动前释放。 */
    @Transactional
    public TurnKey begin(String owner, String id, String question) {
        List<Conversation> owned = jdbc.query("""
                SELECT id, title, created_at, updated_at FROM conversations
                 WHERE owner_id = ? AND id = ? FOR UPDATE
                """, CONVERSATION, owner, id);
        if (owned.isEmpty()) {
            throw missing();
        }
        var conversation = owned.get(0);
        var latest = jdbc.queryForList("""
                SELECT t.status FROM conversation_turns t JOIN conversations c ON c.id = t.conversation_id
                 WHERE c.owner_id = ? AND c.id = ? ORDER BY t.created_at DESC LIMIT 1
                """, String.class, owner, id);
        if (!latest.isEmpty() && "pending".equals(latest.get(0))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "请等待当前回复结束。");
        }
        long now = Math.max(System.currentTimeMillis(), conversation.updatedAt() + 1);
        LocalDateTime databaseTime = BeijingDatabaseTime.toDatabase(now);
        String title = latest.isEmpty() ? question.lines().findFirst().orElse(question) : conversation.title();
        if (title.codePointCount(0, title.length()) > 60) {
            title = title.substring(0, title.offsetByCodePoints(0, 60));
        }
        jdbc.update("UPDATE conversations SET title = ?, updated_at = ? WHERE owner_id = ? AND id = ?",
                title, databaseTime, owner, id);
        var key = new TurnKey(owner, id, UUID.randomUUID().toString());
        jdbc.update("""
                INSERT INTO conversation_turns (id, conversation_id, question, answer, status, created_at)
                SELECT ?, id, ?, '', 'pending', ? FROM conversations WHERE owner_id = ? AND id = ?
                """, key.turnId(), question, databaseTime, owner, id);
        return key;
    }

    /** 恢复最近四对问答，在十条消息的窗口内为本轮留出空间。 */
    public ChatMemory restore(TurnKey key) {
        ChatMemory memory = MessageWindowChatMemory.withMaxMessages(10);
        var history = jdbc.query(OWNED_TURNS + " AND t.status = 'completed' ORDER BY t.created_at DESC LIMIT 4",
                TURN, key.owner(), key.conversationId());
        for (int i = history.size() - 1; i >= 0; i--) {
            var turn = history.get(i);
            memory.add(UserMessage.from(turn.question()));
            memory.add(AiMessage.from(turn.answer()));
        }
        return memory;
    }

    /** 状态只能从 pending 转换一次，晚到的取消信号不能覆盖已提交的完整回复。 */
    public void finish(TurnKey key, String answer) {
        boolean completed = answer != null;
        int rows = jdbc.update("""
                UPDATE conversation_turns SET answer = ?, status = ?
                 WHERE id = ? AND status = 'pending'
                   AND conversation_id = (SELECT id FROM conversations WHERE owner_id = ? AND id = ?)
                """, completed ? answer : "", completed ? "completed" : "failed", key.turnId(),
                key.owner(), key.conversationId());
        if (completed && rows != 1) {
            throw new IllegalStateException("无法提交当前回复。");
        }
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "对话不存在。");
    }
}
