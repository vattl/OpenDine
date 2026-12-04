-- Multi-step ReAct agent loop step limit (configurable by super-admin, 1..10, default 4)
ALTER TABLE saas_ai_runtime_config ADD COLUMN react_max_steps INT NOT NULL DEFAULT 4;
