package com.yellres.biliscout.repository;

import com.yellres.biliscout.entity.ResearchTask;
import com.yellres.biliscout.entity.TaskStatus;
import com.yellres.biliscout.mapper.ResearchTaskMapper;
import com.yellres.biliscout.service.ResearchData.Claim;
import com.yellres.biliscout.service.ResearchData.Material;
import com.yellres.biliscout.service.ResearchData.Passage;
import com.yellres.biliscout.service.ResearchData.Report;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Repository
public class ResearchStore {
    public record TaskView(Long id, String question, TaskStatus status, LocalDateTime createdAt,
                           String progress, String error, Integer recentDays) {
        public boolean finished() {
            return status == TaskStatus.DONE || status == TaskStatus.FAILED;
        }
    }

    private static final String TASK = """
            SELECT research_task.id, question, status, created_at, progress, error, recent_days
            FROM research_task
            JOIN scout_account_task own ON own.task_id = id
            LEFT JOIN research_task_search ON research_task_search.task_id = id
            """;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ResearchTaskMapper mapper;

    public ResearchStore(JdbcTemplate jdbc, ObjectMapper json, ResearchTaskMapper mapper) {
        this.jdbc = jdbc;
        this.json = json;
        this.mapper = mapper;
    }

    private List<TaskView> tasks(String sql, Object... parameters) {
        return jdbc.query(sql, (row, i) -> new TaskView(row.getLong("id"), row.getString("question"),
                TaskStatus.valueOf(row.getString("status")), row.getTimestamp("created_at").toLocalDateTime(),
                row.getString("progress"), row.getString("error"), row.getObject("recent_days", Integer.class)), parameters);
    }

    public Optional<TaskView> task(long account, long id) {
        return tasks(TASK + " WHERE own.account_id=? AND id=?", account, id).stream().findFirst();
    }

    public List<TaskView> history(long account) {
        return tasks(TASK + " WHERE own.account_id=? ORDER BY id DESC LIMIT 50", account);
    }

    public List<TaskView> searchHistory(long account, String query) {
        String literal = query.toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return tasks(TASK + " WHERE own.account_id=? AND LOWER(question) LIKE ? ESCAPE '!' ORDER BY id DESC LIMIT 50", account, "%" + literal + "%");
    }

    public Optional<TaskView> active(long account, String key) {
        return tasks(TASK + " WHERE own.account_id=? AND active_key=?", account, key).stream().findFirst();
    }

    public int countSince(LocalDateTime cutoff) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM research_task WHERE created_at >= ?", Integer.class, cutoff);
    }

    @Transactional
    public TaskView create(long account, ResearchTask task, String key, int recentDays) {
        mapper.insert(task);
        jdbc.update("UPDATE research_task SET active_key=?, progress=? WHERE id=?", key, "等待后台处理", task.getId());
        jdbc.update("INSERT INTO research_task_search (task_id, recent_days) VALUES (?, ?)", task.getId(), recentDays);
        jdbc.update("INSERT INTO scout_account_task (task_id, account_id) VALUES (?, ?)", task.getId(), account);
        return task(account, task.getId()).orElseThrow();
    }

    public void stage(long id, TaskStatus state, String detail) {
        jdbc.update("UPDATE research_task SET status=?, progress=? WHERE id=?", state.name(), detail, id);
    }

    public void fail(long id, String message) {
        jdbc.update("""
                UPDATE research_task SET status='FAILED', progress='研究失败', error=?, active_key=NULL
                WHERE id=? AND status <> 'DONE'
                """, message, id);
    }

    public void recoverInterrupted() {
        jdbc.update("""
                UPDATE research_task SET status='FAILED', progress='研究中断', error='服务已重启，请重新提交', active_key=NULL
                WHERE status <> 'DONE' AND status <> 'FAILED'
                """);
    }

    @Transactional
    public void saveMaterial(String bvid, Material material) {
        jdbc.update("DELETE FROM video_subtitle WHERE bvid=?", bvid);
        if (!material.commentPagesIncomplete()) {
            jdbc.update("DELETE FROM video_comment WHERE bvid=?", bvid);
        }
        var cues = material.cues();
        jdbc.batchUpdate("INSERT INTO video_subtitle VALUES (?, ?, ?, ?, ?, ?)",
                java.util.stream.IntStream.range(0, cues.size()).boxed().toList(), 300, (ps, index) -> {
                    var cue = cues.get(index);
                    ps.setString(1, bvid);
                    ps.setInt(2, cue.page());
                    ps.setInt(3, index);
                    ps.setDouble(4, cue.from());
                    ps.setDouble(5, cue.to());
                    ps.setString(6, cue.text());
                });
        jdbc.batchUpdate("""
                INSERT INTO video_comment (bvid, comment_id, likes, content) VALUES (?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE likes=VALUES(likes), content=VALUES(content)
                """,
                material.comments(), 300, (ps, comment) -> {
                    ps.setString(1, bvid);
                    ps.setString(2, comment.id());
                    ps.setLong(3, comment.likes());
                    ps.setString(4, comment.text());
                });
    }

    @Transactional
    public void complete(long id, Report report, List<Passage> passages) {
        jdbc.batchUpdate("INSERT INTO task_source VALUES (?, ?, ?, ?, ?, ?, ?)", passages, 300, (ps, row) -> {
            ps.setLong(1, id);
            ps.setString(2, row.id());
            ps.setString(3, row.bvid());
            ps.setString(4, row.title());
            ps.setInt(5, row.page());
            ps.setInt(6, row.seconds());
            ps.setString(7, row.text());
        });
        jdbc.update("INSERT INTO report VALUES (?, ?)", id, json.writeValueAsString(report));
        jdbc.update("UPDATE research_task SET status='DONE', progress='报告已生成', active_key=NULL WHERE id=?", id);
    }

    public Optional<Report> report(long id) {
        return jdbc.query("SELECT payload FROM report WHERE task_id=?", (rs, i) ->
                json.readValue(rs.getString(1), Report.class), id).stream().findFirst();
    }

    public List<Passage> passages(long id) {
        return jdbc.query("""
                SELECT source_id, bvid, title, page_number, seconds, content FROM task_source
                WHERE task_id=? ORDER BY bvid, page_number, seconds
                """, (row, i) -> new Passage(row.getString(1), row.getString(2), row.getString(3),
                row.getInt(4), row.getInt(5), row.getString(6)), id);
    }

    public Optional<String> cached(String key) {
        return jdbc.query("SELECT payload FROM video_analysis WHERE cache_key=?",
                (row, i) -> row.getString(1), key).stream().findFirst();
    }

    public void cache(String key, String payload) {
        jdbc.update("""
                INSERT INTO video_analysis VALUES (?, ?) ON DUPLICATE KEY UPDATE payload=VALUES(payload)
                """, key, payload);
    }

    public void logAi(long task, String operation, String model, String promptVersion,
                      Integer promptTokens, Integer completionTokens, boolean ok, long elapsed) {
        jdbc.update("""
                INSERT INTO ai_call (task_id, operation, model, prompt_version, prompt_tokens,
                                     completion_tokens, ok, elapsed_ms)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, task, operation, model, promptVersion, promptTokens, completionTokens, ok, elapsed);
    }

    public void saveFollowup(long task, String question, String retrieval, String model,
                             String promptVersion, List<Passage> passages, List<Claim> claims) {
        jdbc.update("""
                INSERT INTO followup (task_id, question, retrieval, model, prompt_version, evidence_ids, answer)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, task, question, retrieval, model, promptVersion,
                json.writeValueAsString(passages.stream().map(Passage::id).toList()), json.writeValueAsString(claims));
    }

    public List<Map<String, Object>> topComments(int perVideo) {
        return jdbc.queryForList("""
                SELECT bvid, comment_id, likes, content, ranking
                FROM (SELECT bvid, comment_id, likes, content,
                             ROW_NUMBER() OVER (PARTITION BY bvid ORDER BY likes DESC, comment_id) AS ranking
                      FROM video_comment) ranked WHERE ranking <= ? ORDER BY bvid, ranking
                """, perVideo);
    }
}
