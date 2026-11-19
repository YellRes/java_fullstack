-- MySQL 8.4. Set the task ID first.
SET @task_id = 1;
SET @keyword = '枕头';

-- Top ten comments per video included in the report.
WITH task_videos AS (
  SELECT DISTINCT bvid FROM task_source WHERE task_id = @task_id
), ranked AS (
  SELECT c.bvid, c.comment_id, c.likes, c.content,
         ROW_NUMBER() OVER (PARTITION BY c.bvid ORDER BY c.likes DESC, c.comment_id) AS rank_no
  FROM task_videos t JOIN video_comment c ON c.bvid = t.bvid
)
SELECT * FROM ranked WHERE rank_no <= 10 ORDER BY bvid, rank_no;

-- Coverage per creator among videos included in the report.
SELECT v.mid, MAX(v.author) AS author, COUNT(*) AS videos, AVG(v.play_count) AS avg_plays
FROM (SELECT DISTINCT bvid FROM task_source WHERE task_id = @task_id) t
JOIN video v ON t.bvid = v.bvid GROUP BY v.mid ORDER BY videos DESC;

-- Literal keyword occurrences per video in the immutable task passages.
SELECT bvid, SUM((CHAR_LENGTH(content) - CHAR_LENGTH(REPLACE(content, @keyword, '')))
                 / NULLIF(CHAR_LENGTH(@keyword), 0)) AS matches_found
FROM task_source WHERE task_id = @task_id GROUP BY bvid ORDER BY matches_found DESC;
