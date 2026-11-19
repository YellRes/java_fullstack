package com.yellres.biliscout.service;

import com.yellres.biliscout.service.ResearchData.Passage;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Component
public class VectorIndex {
    private static final Logger log = LoggerFactory.getLogger(VectorIndex.class);
    private final AiGateway ai;
    private final String url;
    private final String user;
    private final String password;
    private final ThreadPoolExecutor indexer = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(6));

    public VectorIndex(AiGateway ai, @Value("${scout.vector.url}") String url,
                       @Value("${scout.vector.user}") String user, @Value("${scout.vector.password}") String password) {
        this.ai = ai;
        this.url = url;
        this.user = user;
        this.password = password;
    }

    public void enqueue(long taskId, List<Passage> passages) {
        try {
            indexer.execute(() -> {
                try {
                    write(taskId, passages);
                } catch (RuntimeException | SQLException e) {
                    log.warn("Vector index unavailable for task {} ({})", taskId, e.getClass().getSimpleName());
                }
            });
        } catch (RejectedExecutionException e) {
            log.warn("Vector index queue unavailable for task {}", taskId);
        }
    }

    void write(long taskId, List<Passage> passages) throws SQLException {
        try (var connection = DriverManager.getConnection(url, user, password)) {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement("""
                    INSERT INTO passage_vector (task_id, source_id, model, embedding)
                    VALUES (?, ?, ?, CAST(? AS vector))
                    ON CONFLICT (task_id, source_id) DO UPDATE SET model=excluded.model, embedding=excluded.embedding
                    """)) {
                for (int start = 0; start < passages.size(); start += 10) {
                    var batch = passages.subList(start, Math.min(start + 10, passages.size()));
                    var vectors = ai.embed(taskId, batch.stream().map(Passage::text).toList());
                    for (int i = 0; i < batch.size(); i++) {
                        statement.setLong(1, taskId);
                        statement.setString(2, batch.get(i).id());
                        statement.setString(3, ai.embeddingModel());
                        statement.setString(4, vectors.get(i));
                        statement.addBatch();
                    }
                    statement.executeBatch();
                }
                connection.commit();
            } catch (RuntimeException | SQLException e) {
                connection.rollback();
                throw e;
            }
        }
    }

    public List<String> search(long taskId, String question) throws SQLException {
        try (var connection = DriverManager.getConnection(url, user, password);
             var indexed = connection.prepareStatement(
                     "SELECT 1 FROM passage_vector WHERE task_id=? AND model=? LIMIT 1");
             var sql = connection.prepareStatement("""
                     SELECT source_id, 1 - (embedding <=> CAST(? AS vector)) AS similarity
                     FROM passage_vector WHERE task_id=? AND model=?
                     ORDER BY similarity DESC LIMIT 8
                     """)) {
            indexed.setLong(1, taskId);
            indexed.setString(2, ai.embeddingModel());
            try (var rows = indexed.executeQuery()) {
                if (!rows.next()) return List.of();
            }
            sql.setString(1, ai.embed(taskId, List.of(question)).getFirst());
            sql.setLong(2, taskId);
            sql.setString(3, ai.embeddingModel());
            try (var rows = sql.executeQuery()) {
                List<String> ids = new ArrayList<>();
                while (rows.next()) {
                    if (rows.getDouble("similarity") >= 0.25) ids.add(rows.getString("source_id"));
                }
                return ids;
            }
        }
    }

    @PreDestroy
    void shutdown() {
        indexer.shutdownNow();
    }
}
