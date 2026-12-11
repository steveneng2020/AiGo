CREATE TABLE IF NOT EXISTS tool_execution_records (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, sessionId TEXT, toolName TEXT NOT NULL, startedAt INTEGER NOT NULL, durationMillis INTEGER NOT NULL, success INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS index_tool_execution_records_sessionId ON tool_execution_records (sessionId);
CREATE INDEX IF NOT EXISTS index_tool_execution_records_startedAt ON tool_execution_records (startedAt);
