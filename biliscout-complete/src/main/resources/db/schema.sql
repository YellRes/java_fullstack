CREATE TABLE IF NOT EXISTS research_task (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  question VARCHAR(500) NOT NULL,
  status VARCHAR(32) NOT NULL,
  created_at DATETIME NOT NULL,
  active_key CHAR(64) UNIQUE,
  progress VARCHAR(255),
  error VARCHAR(255)
);

CREATE TABLE IF NOT EXISTS research_task_search (
  task_id BIGINT PRIMARY KEY,
  recent_days INT NOT NULL,
  FOREIGN KEY (task_id) REFERENCES research_task (id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS scout_account (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  display_name VARCHAR(60) NOT NULL UNIQUE,
  password_hash VARCHAR(150)
);

CREATE TABLE IF NOT EXISTS scout_session (
  token_hash CHAR(64) PRIMARY KEY,
  account_id BIGINT NOT NULL,
  expires_at TIMESTAMP NOT NULL,
  credential_verified BOOLEAN NOT NULL DEFAULT FALSE,
  KEY scout_session_expiry (expires_at),
  FOREIGN KEY (account_id) REFERENCES scout_account (id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS scout_account_activation (
  account_id BIGINT PRIMARY KEY,
  token_hash CHAR(64) NOT NULL,
  expires_at TIMESTAMP NOT NULL,
  FOREIGN KEY (account_id) REFERENCES scout_account (id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS scout_account_task (
  task_id BIGINT PRIMARY KEY,
  account_id BIGINT NOT NULL,
  KEY scout_account_task_owner (account_id, task_id),
  FOREIGN KEY (task_id) REFERENCES research_task (id) ON DELETE CASCADE,
  FOREIGN KEY (account_id) REFERENCES scout_account (id)
);

CREATE TABLE IF NOT EXISTS video (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  bvid VARCHAR(32) NOT NULL UNIQUE,
  title VARCHAR(500) NOT NULL,
  mid BIGINT NOT NULL,
  play_count BIGINT NOT NULL,
  like_count BIGINT NOT NULL,
  author VARCHAR(64) NOT NULL,
  description TEXT NOT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  pubdate BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS video_subtitle (
  bvid VARCHAR(32) NOT NULL,
  page_number INT NOT NULL,
  cue INT NOT NULL,
  from_sec DOUBLE NOT NULL,
  to_sec DOUBLE NOT NULL,
  content TEXT NOT NULL,
  PRIMARY KEY (bvid, page_number, cue),
  FOREIGN KEY (bvid) REFERENCES video (bvid)
);

CREATE TABLE IF NOT EXISTS video_comment (
  bvid VARCHAR(32) NOT NULL,
  comment_id VARCHAR(32) NOT NULL,
  likes BIGINT NOT NULL,
  content TEXT NOT NULL,
  PRIMARY KEY (bvid, comment_id),
  KEY comment_rank (bvid, likes DESC, comment_id),
  FOREIGN KEY (bvid) REFERENCES video (bvid)
);

CREATE TABLE IF NOT EXISTS task_source (
  task_id BIGINT NOT NULL,
  source_id VARCHAR(64) NOT NULL,
  bvid VARCHAR(32) NOT NULL,
  title VARCHAR(500) NOT NULL,
  page_number INT NOT NULL,
  seconds INT NOT NULL,
  content TEXT NOT NULL,
  PRIMARY KEY (task_id, source_id),
  FOREIGN KEY (task_id) REFERENCES research_task (id)
);

CREATE TABLE IF NOT EXISTS video_analysis (
  cache_key CHAR(64) PRIMARY KEY,
  payload TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS report (
  task_id BIGINT PRIMARY KEY,
  payload MEDIUMTEXT NOT NULL,
  FOREIGN KEY (task_id) REFERENCES research_task (id)
);

CREATE TABLE IF NOT EXISTS ai_call (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  task_id BIGINT NOT NULL,
  operation VARCHAR(32) NOT NULL,
  model VARCHAR(100) NOT NULL,
  prompt_version VARCHAR(32) NOT NULL,
  prompt_tokens INT,
  completion_tokens INT,
  ok BOOLEAN NOT NULL,
  elapsed_ms BIGINT NOT NULL,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  FOREIGN KEY (task_id) REFERENCES research_task (id)
);

CREATE TABLE IF NOT EXISTS followup (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  task_id BIGINT NOT NULL,
  question VARCHAR(500) NOT NULL,
  retrieval VARCHAR(32) NOT NULL,
  model VARCHAR(100) NOT NULL,
  prompt_version VARCHAR(32) NOT NULL,
  evidence_ids TEXT NOT NULL,
  answer MEDIUMTEXT NOT NULL,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  FOREIGN KEY (task_id) REFERENCES research_task (id)
);
