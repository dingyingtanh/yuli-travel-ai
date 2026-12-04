package cn.huke.xingji.aicodehelper.persistence;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

/** API 时间戳与数据库中的北京时间日期值之间的无损转换。 */
public final class BeijingDatabaseTime {
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");

    private BeijingDatabaseTime() { }

    /** 将毫秒时间戳转换为数据库本地日期；回拨重叠时两种偏移均不可无损保存。 */
    public static LocalDateTime toDatabase(long epochMillis) {
        LocalDateTime local = LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), BEIJING);
        uniqueOffset(local);
        return local;
    }

    /** 将数据库中的北京时间还原为毫秒时间戳，不使用 JVM 或 JDBC 会话的默认时区。 */
    public static long toEpochMillis(LocalDateTime local) {
        ZoneOffset offset = uniqueOffset(local);
        return local.toInstant(offset).toEpochMilli();
    }

    private static ZoneOffset uniqueOffset(LocalDateTime local) {
        if (local == null || local.getYear() < 1000 || local.getYear() > 9999 || local.getNano() % 1_000_000 != 0) {
            throw new DateTimeException("北京时间必须为 1000 至 9999 年间的毫秒精度日期。");
        }
        List<ZoneOffset> offsets = BEIJING.getRules().getValidOffsets(local);
        if (offsets.size() != 1) {
            throw new DateTimeException("北京时间位于历史时钟调整区间，无法唯一对应毫秒时间戳。");
        }
        return offsets.get(0);
    }
}
