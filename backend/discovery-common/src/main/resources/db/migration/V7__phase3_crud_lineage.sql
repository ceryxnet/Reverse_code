CREATE TABLE IF NOT EXISTS db2_crud_matrix (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    java_type VARCHAR(1024) NOT NULL,
    java_method VARCHAR(255) NOT NULL,
    jdbc_type VARCHAR(64) NOT NULL,
    operation VARCHAR(16) NOT NULL,
    table_name VARCHAR(1024),
    column_names TEXT,
    stored_procedure VARCHAR(1024),
    sql_text TEXT,
    dynamic BOOLEAN NOT NULL DEFAULT FALSE,
    db2_features TEXT,
    source_file VARCHAR(2048) NOT NULL,
    line_number INTEGER,
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(java_type, java_method, jdbc_type, operation, table_name, sha256)
);

CREATE INDEX IF NOT EXISTS idx_db2_crud_table ON db2_crud_matrix(table_name);
CREATE INDEX IF NOT EXISTS idx_db2_crud_operation ON db2_crud_matrix(operation);
CREATE INDEX IF NOT EXISTS idx_db2_crud_java ON db2_crud_matrix(java_type, java_method);
