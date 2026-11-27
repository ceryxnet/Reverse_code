CREATE TABLE IF NOT EXISTS graph_ingest_checkpoints (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    graph_hash CHAR(64) NOT NULL UNIQUE,
    node_count BIGINT NOT NULL,
    relationship_count BIGINT NOT NULL,
    batch_size INTEGER NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_graph_ingest_status
    ON graph_ingest_checkpoints(status);
