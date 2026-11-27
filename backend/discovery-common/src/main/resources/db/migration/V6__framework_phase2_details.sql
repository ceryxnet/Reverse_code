CREATE TABLE IF NOT EXISTS struts_form_beans (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    logical_name VARCHAR(255) NOT NULL,
    implementation_type VARCHAR(1024),
    form_kind VARCHAR(32),
    source_file VARCHAR(2048) NOT NULL,
    sha256 CHAR(64) NOT NULL,
    UNIQUE(logical_name, implementation_type, source_file, sha256)
);

CREATE TABLE IF NOT EXISTS struts_navigation_edges (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source_kind VARCHAR(32) NOT NULL,
    source_name VARCHAR(1024) NOT NULL,
    target_kind VARCHAR(32) NOT NULL,
    target_name VARCHAR(1024) NOT NULL,
    action_type VARCHAR(1024),
    forward_name VARCHAR(255),
    source_file VARCHAR(2048) NOT NULL,
    sha256 CHAR(64) NOT NULL
);

CREATE TABLE IF NOT EXISTS ejb_resolutions (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    caller_type VARCHAR(1024),
    caller_method VARCHAR(255),
    lookup_expression VARCHAR(2048),
    resolved_jndi_name VARCHAR(1024),
    ejb_name VARCHAR(255),
    implementation_type VARCHAR(1024),
    ear_name VARCHAR(255),
    resolved BOOLEAN NOT NULL,
    source_file VARCHAR(2048) NOT NULL,
    sha256 CHAR(64) NOT NULL
);

CREATE TABLE IF NOT EXISTS spring_wiring_edges (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source_bean VARCHAR(255) NOT NULL,
    target_bean VARCHAR(255) NOT NULL,
    injection_kind VARCHAR(32) NOT NULL,
    interface_type VARCHAR(1024),
    implementation_type VARCHAR(1024),
    source_file VARCHAR(2048) NOT NULL,
    transaction_boundary BOOLEAN NOT NULL DEFAULT FALSE,
    sha256 CHAR(64) NOT NULL
);
