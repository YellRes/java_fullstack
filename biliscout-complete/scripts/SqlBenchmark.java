import java.sql.*;
import java.util.*;

class SqlBenchmark {
    static final String QUERY = """
            SELECT id, likes, content FROM synthetic_comment
            WHERE video_id=42 ORDER BY likes DESC, id LIMIT 10
            """;

    public static void main(String[] args) throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:h2:mem:rank;MODE=MySQL;QUERY_CACHE_SIZE=0", "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE synthetic_comment (id BIGINT PRIMARY KEY, video_id INT NOT NULL, likes INT NOT NULL, content VARCHAR(100))");
            int inserted = statement.executeUpdate("""
                    INSERT INTO synthetic_comment
                    SELECT X, MOD(X, 10000), MOD((X * 1901) + (X / 991), 8537), CONCAT('synthetic comment ', X)
                    FROM SYSTEM_RANGE(0,999999)
                    """);
            if (inserted != 1_000_000) throw new IllegalStateException("Unexpected number of rows");
            System.out.println("Rows: " + inserted);
            var before = measure(statement, "Before");
            statement.execute("CREATE INDEX comment_rank ON synthetic_comment (video_id, likes DESC, id)");
            var after = measure(statement, "After");
            if (!before.equals(after)) throw new IllegalStateException("The results changed after adding the index");
        }
    }

    static List<Long> measure(Statement statement, String label) throws SQLException {
        try (ResultSet plan = statement.executeQuery("EXPLAIN ANALYZE " + QUERY)) {
            plan.next();
            System.out.println(label + " plan:\n" + plan.getString(1));
        }
        List<Long> values = new ArrayList<>();
        long[] timings = new long[12];
        for (int i = -3; i < timings.length; i++) {
            long start = System.nanoTime();
            try (ResultSet rows = statement.executeQuery(QUERY)) {
                values.clear();
                while (rows.next()) values.add(rows.getLong(1));
            }
            if (i >= 0) timings[i] = System.nanoTime() - start;
        }
        Arrays.sort(timings);
        System.out.printf(Locale.ROOT, "%s p50: %.3f ms; p95: %.3f ms%n",
                label, timings[5] / 1_000_000d, timings[11] / 1_000_000d);
        return values;
    }
}
