CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS rag_chunks (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    chunk_id CHAR(64) NOT NULL UNIQUE,
    source_file VARCHAR(2048) NOT NULL,
    chunk_kind VARCHAR(32) NOT NULL,
    symbol_name VARCHAR(1024),
    start_line INTEGER,
    end_line INTEGER,
    content TEXT NOT NULL,
    embedding vector(1024),
    lexical_vector tsvector,
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_rag_chunks_lexical
    ON rag_chunks USING GIN (lexical_vector);

CREATE INDEX IF NOT EXISTS idx_rag_chunks_embedding
    ON rag_chunks USING HNSW (embedding vector_cosine_ops);
