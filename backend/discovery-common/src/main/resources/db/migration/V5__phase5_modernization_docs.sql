CREATE TABLE IF NOT EXISTS agnostic_concepts (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    concept_id VARCHAR(255) NOT NULL UNIQUE,
    concept_kind VARCHAR(32) NOT NULL,
    name VARCHAR(1024) NOT NULL,
    area VARCHAR(255),
    evidence_refs TEXT,
    legacy_links TEXT,
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS bounded_contexts (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    context_name VARCHAR(255) NOT NULL UNIQUE,
    aggregate_names TEXT,
    evidence_refs TEXT,
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS modernization_contracts (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    contract_type VARCHAR(16) NOT NULL,
    context_name VARCHAR(255) NOT NULL,
    contract_name VARCHAR(255) NOT NULL,
    contract_yaml TEXT,
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(contract_type, context_name, contract_name)
);
