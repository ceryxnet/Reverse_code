CREATE TABLE IF NOT EXISTS llm_response_cache (
    prompt_key CHAR(64) NOT NULL,
    model_name VARCHAR(255) NOT NULL,
    response_json TEXT NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY(prompt_key, model_name)
);

CREATE INDEX IF NOT EXISTS idx_llm_response_cache_status
    ON llm_response_cache(status);

CREATE TABLE IF NOT EXISTS agnostic_to_legacy_trace (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    agnostic_concept_id VARCHAR(255) NOT NULL,
    legacy_artifact_type VARCHAR(32) NOT NULL,
    legacy_artifact_ref VARCHAR(2048) NOT NULL,
    line_number INTEGER,
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_agnostic_to_legacy_trace
    ON agnostic_to_legacy_trace(
        agnostic_concept_id,
        legacy_artifact_type,
        legacy_artifact_ref,
        COALESCE(line_number, -1)
    );

CREATE TABLE IF NOT EXISTS process_catalog (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    process_id VARCHAR(255) NOT NULL UNIQUE,
    name VARCHAR(1024) NOT NULL,
    actors TEXT,
    trigger_text TEXT,
    main_flow TEXT,
    alternative_flows TEXT,
    input_data TEXT,
    output_data TEXT,
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
