CREATE TABLE IF NOT EXISTS struts_actions (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source_file VARCHAR(2048) NOT NULL,
    action_path VARCHAR(1024) NOT NULL,
    action_name VARCHAR(255),
    action_type VARCHAR(1024),
    form_name VARCHAR(255),
    input_page VARCHAR(1024),
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(source_file, action_path, sha256)
);

CREATE TABLE IF NOT EXISTS web_validation_rules (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source_file VARCHAR(2048) NOT NULL,
    form_name VARCHAR(255),
    field_name VARCHAR(255),
    validator_type VARCHAR(255),
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS ejb_bindings (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source_file VARCHAR(2048) NOT NULL,
    ejb_name VARCHAR(255),
    ejb_kind VARCHAR(32) NOT NULL,
    implementation_type VARCHAR(1024),
    home_interface VARCHAR(1024),
    remote_interface VARCHAR(1024),
    local_interface VARCHAR(1024),
    jndi_name VARCHAR(1024),
    ear_name VARCHAR(255),
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS spring_beans (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source_file VARCHAR(2048) NOT NULL,
    bean_name VARCHAR(255) NOT NULL,
    bean_class VARCHAR(1024),
    scope VARCHAR(64),
    transaction_boundary BOOLEAN NOT NULL DEFAULT FALSE,
    sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(source_file, bean_name, sha256)
);
