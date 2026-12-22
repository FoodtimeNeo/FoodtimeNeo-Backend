package com.FoodtimeNeo.notice;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.UUID;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.sql.Timestamp;
import java.time.Clock;

@Repository
public class NoticeStore {
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ServerPerformanceSampler sampler;

    public NoticeStore(JdbcTemplate jdbc, Clock clock) {
        this(jdbc, clock, new ServerPerformanceSampler(
                com.FoodtimeNeo.config.properties.NoticeRolloutProperties.defaults()));
    }

    @Autowired
    public NoticeStore(JdbcTemplate jdbc, Clock clock, ServerPerformanceSampler sampler) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.sampler = sampler;
    }

    // Compatibility for installed clients that still send separate title/body fields.
    private String markdown(String title, String body) { return "# " + title.strip() + "\n\n" + body; }
    private NoticeDtos.NoticeResponse row(ResultSet r, int ignored) throws SQLException {
        String content = r.getString("content"), title = "系统公告", body = content;
        if (content.startsWith("# ")) {
            int end = content.indexOf('\n');
            title = end < 0 ? content.substring(2) : content.substring(2, end);
            body = end < 0 ? "" : content.substring(end).stripLeading();
        }
        title = NoticeHeading.title(content);
        if(title.isBlank()) title="系统公告";
        var end=r.getTimestamp("display_ends_at");
        Instant ends=end==null?null:end.toInstant();
        Instant recalledAt = instantOrNull(r.getTimestamp("recalled_at"));
        Instant publishedAt = r.getTimestamp("published_at").toInstant();
        Instant startsAt = r.getTimestamp("display_starts_at").toInstant();
        boolean published = r.getBoolean("published");
        boolean enabled = r.getBoolean("enabled");
        Instant now = clock.instant();
        String status = NoticeSchedule.status(new NoticeSchedule.Resolved(publishedAt, startsAt, ends,
                r.getBoolean("deadline_date_only"), r.getBoolean("is_update"), published, enabled), recalledAt, now);

        Integer overrideBatch = (Integer) r.getObject("rollout_batch_size");
        Integer overrideInterval = (Integer) r.getObject("rollout_interval_ms");
        int totalTargets = r.getInt("rollout_total_targets");
        int dispatchedCount = r.getInt("rollout_dispatched_count");
        Instant nextAt = instantOrNull(r.getTimestamp("rollout_next_at"));
        Instant completedAt = instantOrNull(r.getTimestamp("rollout_completed_at"));
        ServerPerformanceSampler.BatchPlan plan = sampler.plan(0, overrideBatch, overrideInterval);
        String rolloutState;
        if (recalledAt != null && !now.isBefore(recalledAt)) {
            rolloutState = "recalled";
        } else if (!published) {
            rolloutState = "draft";
        } else if (completedAt != null) {
            rolloutState = "completed";
        } else if (dispatchedCount > 0) {
            rolloutState = "in_progress";
        } else {
            rolloutState = "pending";
        }
        NoticeDtos.RolloutStatus rollout = new NoticeDtos.RolloutStatus(
                rolloutState, dispatchedCount, totalTargets, plan.batchSize(), (int) plan.intervalMs(),
                plan.metrics().loadLevel(), plan.metrics().cpuLoad(), plan.metrics().memoryRatio(),
                nextAt, completedAt);

        return new NoticeDtos.NoticeResponse(r.getObject("notice_id", UUID.class), title, body,
                publishedAt, content, r.getTimestamp("created_time").toInstant(),
                startsAt, ends,
                ends!=null&&r.getBoolean("deadline_date_only")?ends.minusNanos(1).atOffset(NoticeSchedule.ZONE).toLocalDate():null,
                r.getBoolean("is_update"), published, enabled, r.getLong("seq"), status,
                recalledAt, rollout, r.getLong("popup_revision"));
    }

    private static Instant instantOrNull(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
    public UUID createContent(UUID actorId, String content) {
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO foodtime.notices(notice_id,content,created_by) VALUES (?,?,?)",id,content,actorId);return id;
    }
    public int updateContent(UUID id,String content) {
        return jdbc.update("UPDATE foodtime.notices SET content=? WHERE notice_id=?",content,id);
    }
    /** Admin-confirmed popup refresh: bumps popup_revision and resets "don't show again" opt-outs. */
    public void refreshPopupConfirmations(UUID id) {
        jdbc.update("UPDATE foodtime.notices SET popup_revision = popup_revision + 1 WHERE notice_id = ?", id);
        jdbc.update("UPDATE foodtime.notice_reads SET dont_show_again = FALSE WHERE notice_id = ? AND dont_show_again", id);
    }
    public UUID configured() { return jdbc.queryForObject("SELECT notice_id FROM foodtime.config WHERE id=1",UUID.class); }
    public void configure(UUID id) {
        jdbc.update("UPDATE foodtime.config SET notice_id=? WHERE id=1",id);
        if(id==null)jdbc.update("UPDATE foodtime.notices SET enabled=false");
        else jdbc.update("UPDATE foodtime.notices SET published=true,enabled=true,recalled_at=NULL WHERE notice_id=?",id);
    }
    public void schedule(UUID id,NoticeSchedule.Resolved value) {
        int activeTotal = value.published() ? activeUserCount() : 0;
        jdbc.update("""
                UPDATE foodtime.notices SET published_at=?,display_starts_at=?,display_ends_at=?,deadline_date_only=?,
                    is_update=?,published=?,enabled=?,
                    recalled_at=CASE WHEN ? THEN NULL ELSE recalled_at END,
                    rollout_batch_size=?,rollout_interval_ms=?,
                    rollout_total_targets=CASE WHEN ? THEN ? ELSE rollout_total_targets END,
                    rollout_dispatched_count=CASE WHEN ? THEN 0 ELSE rollout_dispatched_count END,
                    rollout_cursor_user_id=CASE WHEN ? THEN NULL ELSE rollout_cursor_user_id END,
                    rollout_next_at=CASE WHEN ? THEN ? ELSE rollout_next_at END,
                    rollout_completed_at=CASE WHEN ? THEN NULL ELSE rollout_completed_at END
                WHERE notice_id=?
                """,Timestamp.from(value.publishedAt()),Timestamp.from(value.startsAt()),
                value.endsAt()==null?null:Timestamp.from(value.endsAt()),value.dateOnly(),value.isUpdate(),value.published(),value.enabled(),
                value.published(),
                value.rolloutBatchSize(), value.rolloutIntervalMs(),
                value.published(), activeTotal,
                value.published(),
                value.published(),
                value.published(), Timestamp.from(value.publishedAt()),
                value.published(),
                id);
        if(!value.enabled())jdbc.update("UPDATE foodtime.config SET notice_id=NULL WHERE id=1 AND notice_id=?",id);
    }
    public int recall(UUID id, Instant recalledAt) {
        Timestamp ts = Timestamp.from(recalledAt);
        jdbc.update("UPDATE foodtime.config SET notice_id=NULL WHERE id=1 AND notice_id=?", id);
        return jdbc.update("""
                UPDATE foodtime.notices
                SET recalled_at=?, enabled=false, rollout_completed_at=COALESCE(rollout_completed_at, ?)
                WHERE notice_id=?
                """, ts, ts, id);
    }
    public int activeUserCount() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM foodtime.users WHERE status='active'", Integer.class);
        return count == null ? 0 : count;
    }
    public void resetRolloutForPublish(UUID id, Instant publishedAt) {
        int total = activeUserCount();
        jdbc.update("""
                UPDATE foodtime.notices
                SET rollout_total_targets=?, rollout_dispatched_count=0,
                    rollout_cursor_user_id=NULL, rollout_next_at=?, rollout_completed_at=NULL
                WHERE notice_id=?
                """, total, Timestamp.from(publishedAt), id);
    }
    public List<NoticeDtos.NoticeResponse> dueRollouts(Instant now, int maxNotices) {
        Timestamp ts = Timestamp.from(now);
        return jdbc.query("""
                SELECT * FROM foodtime.notices
                WHERE published
                  AND (recalled_at IS NULL OR recalled_at > ?)
                  AND published_at <= ?
                  AND rollout_completed_at IS NULL
                  AND (rollout_next_at IS NULL OR rollout_next_at <= ?)
                ORDER BY published_at ASC, seq ASC
                LIMIT ?
                """, this::row, ts, ts, ts, maxNotices);
    }
    public record RolloutCursor(UUID cursorUserId, Integer batchSize, Integer intervalMs, int totalTargets, int dispatchedCount) { }
    public RolloutCursor rolloutCursor(UUID id) {
        var rows = jdbc.query("""
                SELECT rollout_cursor_user_id, rollout_batch_size, rollout_interval_ms,
                       rollout_total_targets, rollout_dispatched_count
                FROM foodtime.notices WHERE notice_id = ?
                """, (rs, i) -> new RolloutCursor(
                rs.getObject("rollout_cursor_user_id", UUID.class),
                (Integer) rs.getObject("rollout_batch_size"),
                (Integer) rs.getObject("rollout_interval_ms"),
                rs.getInt("rollout_total_targets"),
                rs.getInt("rollout_dispatched_count")), id);
        return rows.isEmpty() ? null : rows.get(0);
    }
    public List<UUID> nextRolloutBatch(UUID cursorUserId, int batchSize) {
        if (cursorUserId == null) {
            return jdbc.query("SELECT id FROM foodtime.users WHERE status='active' ORDER BY id ASC LIMIT ?",
                    (rs, i) -> rs.getObject(1, UUID.class), batchSize);
        }
        return jdbc.query("SELECT id FROM foodtime.users WHERE status='active' AND id > ? ORDER BY id ASC LIMIT ?",
                (rs, i) -> rs.getObject(1, UUID.class), cursorUserId, batchSize);
    }
    public void advanceRollout(UUID noticeId, UUID newCursorUserId, int dispatchedIncrement,
                               int totalTargets, Instant nextAt, Instant completedAt) {
        jdbc.update("""
                UPDATE foodtime.notices
                SET rollout_cursor_user_id = COALESCE(?, rollout_cursor_user_id),
                    rollout_dispatched_count = rollout_dispatched_count + ?,
                    rollout_total_targets = GREATEST(rollout_total_targets, ?),
                    rollout_next_at = ?,
                    rollout_completed_at = ?
                WHERE notice_id = ?
                """, newCursorUserId, dispatchedIncrement, totalTargets,
                nextAt == null ? null : Timestamp.from(nextAt),
                completedAt == null ? null : Timestamp.from(completedAt),
                noticeId);
    }
    public boolean isDontShowAgain(UUID noticeId, UUID userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT COALESCE((SELECT dont_show_again FROM foodtime.notice_reads WHERE notice_id=? AND user_id=?), FALSE)
                """, Boolean.class, noticeId, userId));
    }
    public List<UUID> recentlyRecalledIds(Instant since, Instant now) {
        return jdbc.query("""
                SELECT notice_id FROM foodtime.notices
                WHERE recalled_at IS NOT NULL AND recalled_at > ? AND recalled_at <= ?
                ORDER BY recalled_at DESC LIMIT 100
                """, (rs, i) -> rs.getObject(1, UUID.class), Timestamp.from(since), Timestamp.from(now));
    }
    public void announceDue(Instant now) {
        // Creation sequence is provisional for future/draft rows. Allocate their public cursor when due,
        // under one transaction lock, so a later-created immediate notice cannot make them disappear.
        var at=Timestamp.from(now);
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM foodtime.notices WHERE published AND (recalled_at IS NULL OR recalled_at>?) AND published_at<=? AND NOT publication_announced)",Boolean.class,at,at)))return;
        lockPublications();
        var ids=jdbc.query("SELECT notice_id FROM foodtime.notices WHERE published AND (recalled_at IS NULL OR recalled_at>?) AND published_at<=? AND NOT publication_announced ORDER BY published_at,seq",
                (r,i)->r.getObject(1,UUID.class),at,at);
        for(UUID id:ids)jdbc.update("UPDATE foodtime.notices SET seq=nextval(pg_get_serial_sequence('foodtime.notices','seq')),publication_announced=true WHERE notice_id=? AND NOT publication_announced",id);
    }
    public void lockPublications(){jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended('notice-publication',0))",r->{});}
    public com.FoodtimeNeo.common.api.PageResponse<NoticeDtos.NoticeResponse> search(
            String query, com.FoodtimeNeo.common.api.PageRequest page) {
        String needle=query.toLowerCase(java.util.Locale.ROOT);
        // Titles are derived, never persisted. Stream rows so a large archive does not retain every body.
        return jdbc.query(connection -> {
            var statement=connection.prepareStatement("SELECT * FROM foodtime.notices ORDER BY seq DESC");
            statement.setFetchSize(128);return statement;
        }, (org.springframework.jdbc.core.ResultSetExtractor<com.FoodtimeNeo.common.api.PageResponse<NoticeDtos.NoticeResponse>>) result -> {
            var items=new java.util.ArrayList<NoticeDtos.NoticeResponse>();long total=0;
            while(result.next()) {
                var item=row(result,0);
                if(!item.title().toLowerCase(java.util.Locale.ROOT).contains(needle)) continue;
                if(total>=page.offset()&&items.size()<page.size()) items.add(item);
                total++;
            }
            return com.FoodtimeNeo.common.api.PageResponse.of(items,total,page);
        });
    }
    public UUID create(UUID actorId, String title, String body) {
        UUID id = UUID.randomUUID();
        var now=Timestamp.from(clock.instant());
        int total = activeUserCount();
        // Use the same clock as eligibility checks; database and application clocks may differ.
        jdbc.update("""
                INSERT INTO foodtime.notices(notice_id,content,created_by,published_at,display_starts_at,rollout_total_targets,rollout_next_at)
                VALUES (?,?,?,?,?,?,?)
                """, id, markdown(title, body), actorId, now, now, total, now);
        return id;
    }
    public NoticeDtos.NoticeResponse find(UUID id) {
        var rows = jdbc.query("SELECT * FROM foodtime.notices WHERE notice_id = ?",
                this::row, id);
        return rows.isEmpty() ? null : rows.get(0);
    }
    public List<NoticeDtos.NoticeResponse> page(int size, long offset) {
        return jdbc.query("SELECT * FROM foodtime.notices ORDER BY seq DESC LIMIT ? OFFSET ?",
                this::row, size, offset);
    }
    public long count() { return jdbc.queryForObject("SELECT COUNT(*) FROM foodtime.notices", Long.class); }
    /** Deprecated: kept for older installed clients. New clients use SSE stream. */
    public List<NoticeDtos.NoticeResponse> feed(long sinceSeq, int limit,Instant now) {
        var at = Timestamp.from(now);
        return jdbc.query("""
                SELECT * FROM foodtime.notices
                WHERE published AND (recalled_at IS NULL OR recalled_at>?)
                  AND publication_announced AND published_at<=? AND seq>?
                ORDER BY seq ASC LIMIT ?
                """, this::row, at, at, sinceSeq, limit);
    }
    public List<NoticeDtos.NoticeResponse> visiblePage(int size,long offset,Instant now) {
        var at = Timestamp.from(now);
        return jdbc.query("""
                SELECT * FROM foodtime.notices
                WHERE published AND (recalled_at IS NULL OR recalled_at>?) AND published_at<=?
                ORDER BY published_at DESC,seq DESC LIMIT ? OFFSET ?
                """, this::row, at, at, size, offset);
    }
    public long visibleCount(Instant now) {
        var at = Timestamp.from(now);
        return jdbc.queryForObject("""
                SELECT count(*) FROM foodtime.notices
                WHERE published AND (recalled_at IS NULL OR recalled_at>?) AND published_at<=?
                """, Long.class, at, at);
    }
    public long unreadCount(UUID userId,Instant now) {
        var at = Timestamp.from(now);
        return jdbc.queryForObject("SELECT COUNT(*) FROM foodtime.notices n WHERE published AND (recalled_at IS NULL OR recalled_at>?) AND published_at<=? AND NOT EXISTS"
                + " (SELECT 1 FROM foodtime.notice_reads r WHERE r.notice_id = n.notice_id AND r.user_id = ?)",
                Long.class, at, at, userId);
    }
    public boolean visible(UUID id,Instant now) {
        var at = Timestamp.from(now);
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM foodtime.notices WHERE notice_id=? AND published AND (recalled_at IS NULL OR recalled_at>?) AND published_at<=?)",Boolean.class,id,at,at));
    }
    public boolean exists(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM foodtime.notices WHERE notice_id = ?)", Boolean.class, id));
    }
    public void markRead(UUID noticeId, UUID userId) {
        jdbc.update("INSERT INTO foodtime.notice_reads(notice_id, user_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                noticeId, userId);
    }
    public int update(UUID id, String title, String body) {
        return jdbc.update("UPDATE foodtime.notices SET content = ? WHERE notice_id = ?", markdown(title, body), id);
    }
    public int delete(UUID id) {
        return jdbc.update("DELETE FROM foodtime.notices WHERE notice_id = ?", id);
    }
    public List<NoticeDtos.CurrentNoticeResponse> currentSet(UUID userId,Instant now) {
        var at = Timestamp.from(now);
        var rows = jdbc.query("""
                WITH ranked AS (
                    SELECT n.*,row_number() OVER (PARTITION BY is_update ORDER BY published_at DESC,seq DESC) AS rank
                    FROM foodtime.notices n WHERE published AND (recalled_at IS NULL OR recalled_at>?)
                      AND published_at<=? AND display_starts_at<=?
                      AND (display_ends_at IS NULL OR display_ends_at>?)
                      AND (enabled OR notice_id=(SELECT notice_id FROM foodtime.config WHERE id=1))
                )
                SELECT n.*, r.user_id IS NOT NULL AS is_read,
                       COALESCE(r.dont_show_again, FALSE) AS dont_show_again
                FROM ranked n
                LEFT JOIN foodtime.notice_reads r ON r.notice_id = n.notice_id AND r.user_id = ?
                WHERE n.rank=1 AND NOT COALESCE(r.dont_show_again, FALSE) ORDER BY n.is_update DESC
                """, (r, i) -> new NoticeDtos.CurrentNoticeResponse(r.getObject("notice_id", UUID.class),
                r.getString("content"), r.getTimestamp("created_time").toInstant(),
                r.getBoolean("is_read"), r.getBoolean("dont_show_again"),r.getTimestamp("published_at").toInstant(),
                r.getTimestamp("display_ends_at")==null?null:r.getTimestamp("display_ends_at").toInstant(),
                r.getBoolean("is_update"), instantOrNull(r.getTimestamp("recalled_at")),
                r.getLong("popup_revision")),
                at, at, at, at, userId);
        return rows;
    }
    public boolean confirm(UUID noticeId, UUID userId, boolean dontShowAgain) {
        // A late unchecked confirmation from another client must not clear a saved preference.
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                INSERT INTO foodtime.notice_reads(notice_id, user_id, dont_show_again) VALUES (?, ?, ?)
                ON CONFLICT (notice_id, user_id) DO UPDATE
                SET dont_show_again = foodtime.notice_reads.dont_show_again OR EXCLUDED.dont_show_again
                RETURNING dont_show_again
                """, Boolean.class, noticeId, userId, dontShowAgain));
    }
}
