CREATE TABLE IF NOT EXISTS source_files (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    relative_path VARCHAR(2048) NOT NULL UNIQUE,
    source_type VARCHAR(32) NOT NULL,
    module_type VARCHAR(32) NOT NULL,
    ear_name VARCHAR(255),
    sha256 CHAR(64) NOT NULL,
    size_bytes BIGINT NOT NULL,
    total_lines BIGINT NOT NULL,
    code_lines BIGINT NOT NULL,
    comment_lines BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL,
    discovered_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_source_files_status ON source_files(status);
CREATE INDEX IF NOT EXISTS idx_source_files_module ON source_files(module_type);

CREATE TABLE IF NOT EXISTS java_ast_artifacts (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source_file_id BIGINT NOT NULL,
    sha256 CHAR(64) NOT NULL,
    artifact_json TEXT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(source_file_id, sha256)
);
