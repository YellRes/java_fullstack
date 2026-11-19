-- Only run when migrating an existing database initialized with 001–003.
ALTER TABLE research_task
  ADD COLUMN active_key CHAR(64) UNIQUE,
  ADD COLUMN progress VARCHAR(255),
  ADD COLUMN error VARCHAR(255);
