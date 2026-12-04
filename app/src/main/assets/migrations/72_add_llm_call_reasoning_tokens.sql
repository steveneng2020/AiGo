-- 72: 记录推理（思考）token 数
--
-- 推理 token 已包含在 outputTokens 里一起计费，但用户看不到有多少花在了思考上。
-- 面板要区分「说了多少」与「想了多少」，必须单独存一份。
-- 默认 0：不支持推理的供应商与历史记录都记 0，不影响既有统计口径。
ALTER TABLE llm_call_records ADD COLUMN reasoningTokens INTEGER NOT NULL DEFAULT 0;
