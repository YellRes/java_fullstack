CREATE EXTENSION IF NOT EXISTS vector;
CREATE TABLE IF NOT EXISTS passage_vector (
  task_id BIGINT NOT NULL,
  source_id VARCHAR(64) NOT NULL,
  model VARCHAR(100) NOT NULL,
  embedding vector(512) NOT NULL,
  PRIMARY KEY (task_id, source_id)
);
