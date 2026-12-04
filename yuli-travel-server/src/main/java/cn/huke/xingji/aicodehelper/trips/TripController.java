package cn.huke.xingji.aicodehelper.trips;

import cn.huke.xingji.aicodehelper.persistence.BeijingDatabaseTime;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 行程与准备项的所有者始终由登录会话提供。版本号用于拒绝过期的整份草稿更新。 */
@RestController
@RequestMapping("/trips")
public class TripController {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,100}");
    private static final Set<String> KINDS = Set.of("checklist", "budget-expense", "budget-category");
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public TripController(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @GetMapping
    public List<SavedDraft> list(Principal principal) {
        return jdbc.query("SELECT payload,version FROM trips WHERE owner_id=? ORDER BY created_at DESC, trip_id",
                (row, index) -> new SavedDraft(decode(row.getString(1)), row.getLong(2)), principal.getName());
    }

    @GetMapping("/{id}")
    public SavedDraft get(Principal principal, @PathVariable String id) {
        return jdbc.query("SELECT payload,version FROM trips WHERE owner_id=? AND trip_id=?",
                (row, index) -> new SavedDraft(decode(row.getString(1)), row.getLong(2)), principal.getName(), id)
                .stream().findFirst().orElseThrow(TripController::missing);
    }

    @PostMapping
    @Transactional
    public SavedDraft create(Principal principal, @RequestBody DraftRequest request) {
        DraftIdentity identity = validateDraft(request.draft());
        String id = identity.id();
        String owner = principal.getName();
        if (request.sourceId() != null || request.sourceVersion() != null && !request.sourceVersion().isNull()) {
            if (request.sourceId() == null || !ID.matcher(request.sourceId()).matches() || !validVersion(request.sourceVersion())) {
                throw invalid();
            }
            // 与插入副本使用同一事务，以便和其他标签页更新、删除源行程严格排序。
            if (lockOwnedTrip(owner, request.sourceId()) != request.sourceVersion().longValue()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "原行程已更新，请重新补全。");
            }
        }
        try {
            jdbc.update("INSERT INTO trip_ids(owner_id,trip_id) VALUES (?,?)", owner, id);
        } catch (DuplicateKeyException used) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "行程标识已使用，请刷新列表。");
        }
        jdbc.update("INSERT INTO trips(owner_id,trip_id,payload,version,created_at) VALUES (?,?,?,1,?)",
                owner, id, request.draft().toString(), identity.createdAt());
        return new SavedDraft(request.draft(), 1L);
    }

    @PutMapping("/{id}")
    @Transactional
    public SavedDraft replace(Principal principal, @PathVariable String id, @RequestBody DraftRequest request) {
        if (!id.equals(validateDraft(request.draft()).id()) || !validVersion(request.version())) {
            throw invalid();
        }
        long version = request.version().longValue();
        String owner = principal.getName();
        int updated = jdbc.update("UPDATE trips SET payload=?, version=version+1 WHERE owner_id=? AND trip_id=? AND version=?",
                request.draft().toString(), owner, id, version);
        if (updated == 0) {
            lockOwnedTrip(owner, id);
            throw new ResponseStatusException(HttpStatus.CONFLICT, "行程已在其他页面更新，请刷新后重试。");
        }
        return new SavedDraft(request.draft(), version + 1);
    }

    /** 外键在同一事务删除准备项，已分配标识继续阻止过期的创建请求。 */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void delete(Principal principal, @PathVariable String id) {
        if (jdbc.update("DELETE FROM trips WHERE owner_id=? AND trip_id=?", principal.getName(), id) == 0) {
            throw missing();
        }
    }

    @GetMapping("/{id}/preparations/{kind}")
    @Transactional
    public PreparationList preparations(Principal principal, @PathVariable String id, @PathVariable String kind) {
        String owner = principal.getName();
        requireKind(kind);
        lockOwnedTrip(owner, id);
        Map<String, JsonNode> items = new LinkedHashMap<>();
        jdbc.query("SELECT item_id,payload FROM trip_preparations WHERE owner_id=? AND trip_id=? AND kind=?",
                row -> { items.put(row.getString(1), decode(row.getString(2))); }, owner, id, kind);
        return new PreparationList(items);
    }

    @PutMapping("/{id}/preparations/{kind}/{itemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void savePreparation(Principal principal, @PathVariable String id, @PathVariable String kind,
                                @PathVariable String itemId, @RequestBody PreparationRequest request) {
        requireKind(kind);
        JsonNode value = request.value();
        if (!ID.matcher(itemId).matches() || value == null || value.isNull() || value.toString().length() > 4096) {
            throw invalid();
        }
        String owner = principal.getName();
        lockOwnedTrip(owner, id);
        String payload = value.toString();
        // 同一行程的准备项写入都持有父行锁。先查存在性，避免重复提交相同值时受驱动影响行数配置影响。
        var existing = jdbc.queryForList("""
                SELECT item_id FROM trip_preparations WHERE owner_id=? AND trip_id=? AND kind=? AND item_id=? FOR UPDATE
                """, String.class, owner, id, kind, itemId);
        if (existing.isEmpty()) {
            jdbc.update("INSERT INTO trip_preparations(owner_id,trip_id,kind,item_id,payload) VALUES (?,?,?,?,?)",
                    owner, id, kind, itemId, payload);
        } else {
            jdbc.update("UPDATE trip_preparations SET payload=? WHERE owner_id=? AND trip_id=? AND kind=? AND item_id=?",
                    payload, owner, id, kind, itemId);
        }
    }

    @DeleteMapping("/{id}/preparations/{kind}/{itemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void deletePreparation(Principal principal, @PathVariable String id, @PathVariable String kind,
                                  @PathVariable String itemId) {
        String owner = principal.getName();
        requireKind(kind);
        lockOwnedTrip(owner, id);
        jdbc.update("DELETE FROM trip_preparations WHERE owner_id=? AND trip_id=? AND kind=? AND item_id=?",
                owner, id, kind, itemId);
    }

    // 锁定所属行程，确保同时收到的删除与准备项保存按顺序提交。
    private long lockOwnedTrip(String owner, String id) {
        return jdbc.queryForList("SELECT version FROM trips WHERE owner_id=? AND trip_id=? FOR UPDATE",
                Long.class, owner, id).stream().findFirst().orElseThrow(TripController::missing);
    }

    private static void requireKind(String kind) {
        if (!KINDS.contains(kind)) throw invalid();
    }

    private JsonNode decode(String json) {
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException malformed) {
            throw new IllegalStateException("保存的行程数据无法读取。");
        }
    }

    private record DraftIdentity(String id, LocalDateTime createdAt) { }

    private static DraftIdentity validateDraft(JsonNode draft) {
        if (draft == null || !draft.isObject() || draft.toString().length() > 500_000) throw invalid();
        String id = draft.path("id").textValue();
        JsonNode days = draft.path("days");
        JsonNode trip = draft.path("trip");
        if (id == null || !ID.matcher(id).matches() || !draft.path("createdAt").isIntegralNumber()
                || !draft.path("createdAt").canConvertToLong() || !trip.path("destination").isTextual()
                || !integerInRange(trip.path("travelers"), 1, 30)
                || !trip.path("preferences").isTextual() || !validCost(trip.path("budget"))
                || !integerInRange(trip.path("days"), 1, 14) || !days.isArray() || trip.path("days").intValue() != days.size()) {
            throw invalid();
        }
        int dayNumber = 1;
        for (JsonNode day : days) {
            JsonNode activities = day.path("activities");
            if (!integerInRange(day.path("dayNumber"), dayNumber, dayNumber) || !day.path("title").isTextual()
                    || !activities.isArray() || activities.size() > 12) throw invalid();
            dayNumber++;
            for (JsonNode activity : activities) {
                if (!activity.path("id").isTextual() || !ID.matcher(activity.get("id").textValue()).matches()
                        || !activity.path("time").isTextual()
                        || !activity.path("title").isTextual() || !activity.path("location").isTextual()
                        || !activity.path("notes").isTextual() || !validCost(activity.path("estimatedCost"))) throw invalid();
            }
        }
        try {
            return new DraftIdentity(id, BeijingDatabaseTime.toDatabase(draft.get("createdAt").longValue()));
        } catch (DateTimeException invalidTime) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "行程创建时间无法保存为有效的北京时间。");
        }
    }

    private static boolean validCost(JsonNode value) {
        return value.isNull() || integerInRange(value, 0, 9_999_999);
    }

    private static boolean integerInRange(JsonNode value, int minimum, int maximum) {
        return value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= minimum && value.intValue() <= maximum;
    }

    private static boolean validVersion(JsonNode version) {
        return version != null && version.isIntegralNumber() && version.canConvertToLong() && version.longValue() > 0;
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "行程不存在。");
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "行程数据格式不正确。");
    }

    public record DraftRequest(JsonNode draft, JsonNode version, String sourceId, JsonNode sourceVersion) { }
    public record SavedDraft(JsonNode draft, long version) { }
    public record PreparationRequest(JsonNode value) { }
    public record PreparationList(Map<String, JsonNode> items) { }
}
