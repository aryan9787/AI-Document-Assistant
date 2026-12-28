-- Track which AI provider ('BEDROCK' or 'MOCK') indexed each document and generated each cached answer
-- so the frontend clearly labels Mock AI vs LLM processing and retrieval matches vector spaces.

ALTER TABLE documents
    ADD COLUMN IF NOT EXISTS ai_provider VARCHAR(20);

ALTER TABLE answer_cache
    ADD COLUMN IF NOT EXISTS ai_provider VARCHAR(20) NOT NULL DEFAULT 'MOCK',
    ADD COLUMN IF NOT EXISTS fallback_used BOOLEAN NOT NULL DEFAULT FALSE;
