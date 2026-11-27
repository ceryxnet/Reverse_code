CREATE TABLE IF NOT EXISTS enterprise_flows (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    flow_id VARCHAR(64) NOT NULL UNIQUE,
    screen_source VARCHAR(2048),
    struts_action VARCHAR(1024),
    action_type VARCHAR(1024),
    ejb_name VARCHAR(255),
    spring_bean VARCHAR(255),
    dao_method VARCHAR(255),
    jdbc_type VARCHAR(64),
    operation VARCHAR(16),
    physical_object VARCHAR(1024),
    transaction_info VARCHAR(255),
    source_refs TEXT,
    unresolved_steps TEXT,
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS semantic_findings (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    prompt_key CHAR(64) NOT NULL,
    model_name VARCHAR(255) NOT NULL,
    source_file VARCHAR(2048) NOT NULL,
    declaring_type VARCHAR(1024),
    method_name VARCHAR(255),
    line_number INTEGER,
    response_json TEXT,
    status VARCHAR(16) NOT NULL,
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(prompt_key, model_name)
);

CREATE TABLE IF NOT EXISTS ai_response_cache (
    prompt_key CHAR(64) NOT NULL,
    model_name VARCHAR(255) NOT NULL,
    response_json TEXT NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY(prompt_key, model_name)
);

CREATE TABLE IF NOT EXISTS business_concepts (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    concept_id VARCHAR(255) NOT NULL UNIQUE,
    concept_kind VARCHAR(32) NOT NULL,
    name VARCHAR(1024) NOT NULL,
    functional_area VARCHAR(255),
    description TEXT,
    evidence_refs TEXT,
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
