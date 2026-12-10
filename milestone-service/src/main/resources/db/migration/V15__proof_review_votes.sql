-- Phase 3: people review proofs by voting on them. A proof's review state comes from its votes
-- (see StatusDeriver.reviewState) and is stored here so the status rules can skip rejected proofs cheaply.
ALTER TABLE users MODIFY COLUMN role ENUM('ADMIN','AGENCY','REVIEWER','PUBLIC') NOT NULL DEFAULT 'PUBLIC';

ALTER TABLE milestone_attachments ADD COLUMN claim ENUM('IN_PROGRESS','COMPLETED') NULL;
ALTER TABLE milestone_attachments ADD COLUMN review_state ENUM('UNREVIEWED','VERIFIED','REJECTED') NOT NULL DEFAULT 'UNREVIEWED';
-- Set at upload only. Older rows stay NULL on purpose: every seed proof serves the same bundled PDF,
-- so hashing them would flag all of them as duplicates of each other.
ALTER TABLE milestone_attachments ADD COLUMN sha256 VARCHAR(64) NULL;
CREATE INDEX idx_attachments_sha256 ON milestone_attachments(sha256);

-- The claim moves onto each proof, so rejecting the proof that made a claim takes the claim with it.
-- Every existing proof inherits its milestone's current claim, which leaves every status as it was.
UPDATE milestone_attachments a JOIN milestones m ON m.id = a.milestone_id SET a.claim = m.claim;

CREATE TABLE proof_votes (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    attachment_id  BIGINT NOT NULL,
    voter_id       BIGINT NOT NULL,
    upvote         BOOLEAN NOT NULL,
    reason         VARCHAR(500) NULL,
    created_at     TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_proof_vote UNIQUE (attachment_id, voter_id),
    CONSTRAINT fk_vote_attachment FOREIGN KEY (attachment_id) REFERENCES milestone_attachments(id) ON DELETE CASCADE,
    CONSTRAINT fk_vote_voter FOREIGN KEY (voter_id) REFERENCES users(id)
);

CREATE TABLE app_settings (
    setting_key    VARCHAR(100) PRIMARY KEY,
    setting_value  VARCHAR(255) NOT NULL
);
INSERT INTO app_settings (setting_key, setting_value) VALUES ('review.min_votes', '1');
