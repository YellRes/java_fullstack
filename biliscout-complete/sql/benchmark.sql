-- MySQL 8.4. Run only in an isolated instance using a user permitted to create a schema.
CREATE DATABASE IF NOT EXISTS biliscout_benchmark;
USE biliscout_benchmark;

DROP TEMPORARY TABLE IF EXISTS synthetic_comment;
CREATE TEMPORARY TABLE synthetic_comment (
  id BIGINT PRIMARY KEY,
  video_id INT NOT NULL,
  likes INT NOT NULL,
  content VARCHAR(100) NOT NULL
);

-- Seven digits generate 10,000,000 reproducible rows.
INSERT INTO synthetic_comment (id, video_id, likes, content)
WITH digit AS (
  SELECT 0 AS n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
  UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9
)
SELECT n, MOD(n, 10000), MOD(CRC32(CAST(n AS CHAR)), 10000), CONCAT('synthetic comment ', n)
FROM (
  SELECT a.n + 10*b.n + 100*c.n + 1000*d.n + 10000*e.n + 100000*f.n + 1000000*g.n AS n
  FROM digit a CROSS JOIN digit b CROSS JOIN digit c CROSS JOIN digit d
  CROSS JOIN digit e CROSS JOIN digit f CROSS JOIN digit g
) AS sample;

SELECT COUNT(*) AS rows_generated FROM synthetic_comment;

EXPLAIN ANALYZE SELECT id, likes, content FROM synthetic_comment
WHERE video_id = 42 ORDER BY likes DESC, id LIMIT 10;

CREATE INDEX comment_rank ON synthetic_comment (video_id, likes DESC, id);

EXPLAIN ANALYZE SELECT id, likes, content FROM synthetic_comment
WHERE video_id = 42 ORDER BY likes DESC, id LIMIT 10;

DROP TEMPORARY TABLE synthetic_comment;
