-- Proof categories (phase 2): the agency labels each proof on upload, so reviewers know what they're looking at and
-- the review queue can flag a label that doesn't fit the file. An ADMIN adds, renames and hides categories; nothing
-- is ever deleted, so no proof loses its label. Proofs from before this migration keep a NULL category, which the
-- pages show as "Uncategorized"; that isn't a row, so it can't be renamed, hidden or picked for a new upload.
CREATE TABLE proof_categories (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    name           VARCHAR(60) NOT NULL UNIQUE,
    -- What a matching file looks like, for the mismatch flag. A name can change; this is what the check reads.
    expected_kind  ENUM('IMAGE','DOCUMENT','ANY') NOT NULL DEFAULT 'ANY',
    hidden         BOOLEAN NOT NULL DEFAULT FALSE,
    sort_order     INT NOT NULL DEFAULT 0,
    created_at     TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO proof_categories (name, expected_kind, sort_order) VALUES
    ('Site photo', 'IMAGE', 10),
    ('Inspection report', 'DOCUMENT', 20),
    ('Receipt or invoice', 'ANY', 30),
    ('Permit', 'DOCUMENT', 40),
    ('Other', 'ANY', 50);

ALTER TABLE milestone_attachments ADD COLUMN category_id BIGINT NULL;
ALTER TABLE milestone_attachments ADD CONSTRAINT fk_attachment_category FOREIGN KEY (category_id) REFERENCES proof_categories(id);
