-- =============================================================================
-- V1: Initial schema for AI Document Assistant
-- PostgreSQL 16 + pgvector
-- All timestamps are UTC TIMESTAMPTZ.
-- Cascading deletes clean up documents, blobs, chunks, caches, and jobs when a
-- session expires or a document is deleted, while rate_limit_counters and
-- usage_logs remain intact.
-- =============================================================================

CREATE EXTENSION IF NOT EXISTS vector;

-- 1. Anonymous sessions (24h retention)
CREATE TABLE sessions (
    id              UUID PRIMARY KEY,
    doc_version     BIGINT NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_seen_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at      TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_sessions_expires_at ON sessions (expires_at);

-- 2. Uploaded PDF documents (scoped to a session)
CREATE TABLE documents (
    id                  UUID PRIMARY KEY,
    session_id          UUID NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
    original_filename   VARCHAR(255) NOT NULL,
    content_sha256      VARCHAR(64) NOT NULL,
    size_bytes          BIGINT NOT NULL,
    page_count          INTEGER NOT NULL,
    status              VARCHAR(20) NOT NULL,
    error_message       TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_documents_status CHECK (status IN ('QUEUED', 'PROCESSING', 'READY', 'FAILED'))
);

CREATE INDEX idx_documents_session_created ON documents (session_id, created_at DESC);

-- 3. Temporary raw PDF storage (deleted immediately after text extraction)
CREATE TABLE document_blobs (
    document_id     UUID PRIMARY KEY REFERENCES documents(id) ON DELETE CASCADE,
    content         BYTEA NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 4. Extracted & embedded document chunks (pgvector)
CREATE TABLE document_chunks (
    id              BIGSERIAL PRIMARY KEY,
    document_id     UUID NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
    session_id      UUID NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
    chunk_index     INTEGER NOT NULL,
    page_number     INTEGER NOT NULL,
    content         TEXT NOT NULL,
    content_sha256  VARCHAR(64) NOT NULL,
    token_count     INTEGER NOT NULL,
    embedding       vector(1024) NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_document_chunks_doc_idx UNIQUE (document_id, chunk_index)
);

CREATE INDEX idx_document_chunks_session_id ON document_chunks (session_id);
CREATE INDEX idx_document_chunks_document_id ON document_chunks (document_id);
CREATE INDEX idx_document_chunks_embedding_hnsw
    ON document_chunks USING hnsw (embedding vector_cosine_ops);

-- 5. Per-session embedding cache (by content hash + model ID)
CREATE TABLE embedding_cache (
    session_id      UUID NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
    content_sha256  VARCHAR(64) NOT NULL,
    model_id        VARCHAR(120) NOT NULL,
    embedding       vector(1024) NOT NULL,
    token_count     INTEGER NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (session_id, content_sha256, model_id)
);

-- 6. Queue workers (reused & hardened from Concurrent-Job-Queue-Engine)
CREATE TABLE workers (
    id              BIGSERIAL PRIMARY KEY,
    hostname        VARCHAR(120) NOT NULL,
    status          VARCHAR(20) NOT NULL,
    last_heartbeat  TIMESTAMPTZ NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_workers_status CHECK (status IN ('ACTIVE', 'DRAINING', 'DEAD'))
);

CREATE INDEX idx_workers_status_heartbeat ON workers (status, last_heartbeat);

-- 7. PostgreSQL job queue (FOR UPDATE SKIP LOCKED)
CREATE TABLE jobs (
    id                  BIGSERIAL PRIMARY KEY,
    document_id         UUID REFERENCES documents(id) ON DELETE CASCADE,
    type                VARCHAR(50) NOT NULL,
    payload             TEXT NOT NULL,
    status              VARCHAR(20) NOT NULL,
    attempts            INTEGER NOT NULL DEFAULT 0,
    max_attempts        INTEGER NOT NULL DEFAULT 3,
    run_after           TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    lease_expires_at    TIMESTAMPTZ,
    worker_id           BIGINT REFERENCES workers(id) ON DELETE SET NULL,
    last_error          TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_jobs_status CHECK (status IN ('PENDING', 'RUNNING', 'COMPLETED', 'DEAD'))
);

CREATE INDEX idx_jobs_pending_run_after
    ON jobs (run_after ASC) WHERE status = 'PENDING';
CREATE INDEX idx_jobs_running_lease
    ON jobs (lease_expires_at ASC) WHERE status = 'RUNNING';
CREATE INDEX idx_jobs_worker_running
    ON jobs (worker_id) WHERE status = 'RUNNING';

-- 8. Dead Letter Queue for permanently failed jobs
CREATE TABLE dead_letter_jobs (
    id                  BIGSERIAL PRIMARY KEY,
    original_job_id     BIGINT NOT NULL,
    document_id         UUID REFERENCES documents(id) ON DELETE CASCADE,
    type                VARCHAR(50) NOT NULL,
    payload             TEXT NOT NULL,
    attempts            INTEGER NOT NULL,
    last_error          TEXT,
    failed_at           TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_dlq_failed_at ON dead_letter_jobs (failed_at DESC);

-- 9. Rate-limit counters (independent of sessions/documents so deletes never reset quotas)
CREATE TABLE rate_limit_counters (
    scope           VARCHAR(40) NOT NULL,
    subject_key     VARCHAR(128) NOT NULL,
    window_start    TIMESTAMPTZ NOT NULL,
    count           INTEGER NOT NULL DEFAULT 0,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (scope, subject_key, window_start)
);

CREATE INDEX idx_rate_limit_window_start ON rate_limit_counters (window_start);

-- 10. Per-session answer cache (versioned by session doc_version)
CREATE TABLE answer_cache (
    id              BIGSERIAL PRIMARY KEY,
    session_id      UUID NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
    doc_version     BIGINT NOT NULL,
    question_hash   VARCHAR(64) NOT NULL,
    answer_text     TEXT NOT NULL,
    citations_json  JSONB NOT NULL,
    refused         BOOLEAN NOT NULL DEFAULT FALSE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_answer_cache_key UNIQUE (session_id, doc_version, question_hash)
);

-- 11. Token & estimated cost usage logs (never stores document text or credentials)
CREATE TABLE usage_logs (
    id                  BIGSERIAL PRIMARY KEY,
    session_id          UUID REFERENCES sessions(id) ON DELETE SET NULL,
    operation           VARCHAR(30) NOT NULL,
    provider            VARCHAR(20) NOT NULL,
    model_id            VARCHAR(120) NOT NULL,
    input_tokens        INTEGER NOT NULL DEFAULT 0,
    output_tokens       INTEGER NOT NULL DEFAULT 0,
    estimated_cost_usd  NUMERIC(12, 8) NOT NULL DEFAULT 0,
    cache_hit           BOOLEAN NOT NULL DEFAULT FALSE,
    latency_ms          INTEGER NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_usage_logs_created_at ON usage_logs (created_at DESC);
CREATE INDEX idx_usage_logs_operation ON usage_logs (operation, created_at DESC);
