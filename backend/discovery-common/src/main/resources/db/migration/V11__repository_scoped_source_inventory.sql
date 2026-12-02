ALTER TABLE source_files
    ADD COLUMN IF NOT EXISTS repository_key VARCHAR(255) NOT NULL DEFAULT 'legacy';

ALTER TABLE source_files
    DROP CONSTRAINT IF EXISTS source_files_relative_path_key;

CREATE UNIQUE INDEX IF NOT EXISTS uq_source_files_repository_path
    ON source_files(repository_key, relative_path);

CREATE INDEX IF NOT EXISTS idx_source_files_repository
    ON source_files(repository_key);
