package cn.huke.xingji.aicodehelper.account;

import cn.huke.xingji.aicodehelper.chat.ConversationStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

/** 两种数据库都从 SQL 日期列和应用读接口验证北京时间与毫秒时间戳的对应关系。 */
final class BeijingTimeAssertions {
    static final long EXAMPLE = Instant.parse("2026-04-22T03:59:18Z").toEpochMilli();
    static final long AFTER_MIDNIGHT = Instant.parse("2026-04-22T16:00:00.123Z").toEpochMilli();
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    private BeijingTimeAssertions() { }

    static void checkTrip(JdbcTemplate jdbc, String owner, String id, String expectedLocalTime) {
        assertThat(jdbc.<LocalDateTime>queryForObject("SELECT created_at FROM trips WHERE owner_id=? AND trip_id=?",
                (row, index) -> row.getObject(1, LocalDateTime.class), owner, id))
                .isEqualTo(LocalDateTime.parse(expectedLocalTime));
    }

    static void checkConversation(ConversationStore store, JdbcTemplate jdbc, String owner) {
        var created = store.create(owner);
        LocalDateTime expectedCreation = LocalDateTime.ofInstant(Instant.ofEpochMilli(created.createdAt()), BEIJING);
        assertThat(jdbc.<LocalDateTime>queryForObject("SELECT created_at FROM conversations WHERE id=?",
                (row, index) -> row.getObject(1, LocalDateTime.class), created.id())).isEqualTo(expectedCreation);
        assertThat(jdbc.<LocalDateTime>queryForObject("SELECT updated_at FROM conversations WHERE id=?",
                (row, index) -> row.getObject(1, LocalDateTime.class), created.id())).isEqualTo(expectedCreation);

        // 将对话逻辑时钟推至未来，让两个真实 begin 确定性地落在同一秒的不同毫秒。
        jdbc.update("UPDATE conversations SET updated_at='2100-01-01 00:00:00.000' WHERE id=?", created.id());
        var first = store.begin(owner, created.id(), "第一问");
        store.finish(first, "第一答");
        var second = store.begin(owner, created.id(), "第二问");
        store.finish(second, "第二答");
        long secondStart = Instant.parse("2099-12-31T16:00:00Z").toEpochMilli();
        var turns = store.turns(owner, created.id());
        assertThat(turns).extracting(ConversationStore.Turn::id).containsExactly(first.turnId(), second.turnId());
        assertThat(turns).extracting(ConversationStore.Turn::createdAt).containsExactly(secondStart + 1, secondStart + 2);
        assertThat(jdbc.query("SELECT created_at FROM conversation_turns WHERE conversation_id=? ORDER BY created_at",
                (row, index) -> row.getObject(1, LocalDateTime.class), created.id())).containsExactly(
                LocalDateTime.parse("2100-01-01T00:00:00.001"), LocalDateTime.parse("2100-01-01T00:00:00.002"));
        var latest = store.list(owner).get(0);
        assertThat(latest.id()).isEqualTo(created.id());
        assertThat(latest.createdAt()).isEqualTo(created.createdAt());
        assertThat(latest.updatedAt()).isEqualTo(secondStart + 2);
    }
}
