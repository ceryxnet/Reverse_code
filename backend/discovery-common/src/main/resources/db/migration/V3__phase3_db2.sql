CREATE TABLE IF NOT EXISTS db2_objects (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    object_kind VARCHAR(32) NOT NULL,
    schema_name VARCHAR(255),
    object_name VARCHAR(255) NOT NULL,
    source_file VARCHAR(2048),
    definition TEXT,
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(object_kind, schema_name, object_name, sha256)
);

CREATE TABLE IF NOT EXISTS db2_columns (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    table_object_id BIGINT NOT NULL,
    column_name VARCHAR(255) NOT NULL,
    data_type VARCHAR(255),
    nullable BOOLEAN NOT NULL DEFAULT TRUE,
    primary_key BOOLEAN NOT NULL DEFAULT FALSE,
    default_value VARCHAR(1024),
    sha256 CHAR(64) NOT NULL,
    UNIQUE(table_object_id, column_name, sha256)
);

CREATE TABLE IF NOT EXISTS db2_query_lineage (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source_file VARCHAR(2048) NOT NULL,
    declaring_type VARCHAR(1024),
    declaring_method VARCHAR(255),
    line_number INTEGER,
    jdbc_type VARCHAR(64),
    operation VARCHAR(16),
    sql_text TEXT,
    dynamic BOOLEAN NOT NULL DEFAULT FALSE,
    table_name VARCHAR(1024),
    stored_procedure VARCHAR(1024),
    db2_features VARCHAR(2048),
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS java_call_edges (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source_file VARCHAR(2048),
    caller_type VARCHAR(1024) NOT NULL,
    caller_method VARCHAR(255) NOT NULL,
    callee_type VARCHAR(1024) NOT NULL,
    callee_method VARCHAR(255) NOT NULL,
    line_number INTEGER,
    resolution VARCHAR(16) NOT NULL,
    archive_name VARCHAR(255),
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
