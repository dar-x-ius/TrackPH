-- Every vote, including each change of mind, gets its own row here and is never updated or deleted.
-- proof_votes keeps only each account's current vote; this table is the trail the project page shows,
-- so nobody can quietly flip an assessment.
CREATE TABLE proof_vote_events (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    attachment_id  BIGINT NOT NULL,
    voter_id       BIGINT NOT NULL,
    upvote         BOOLEAN NOT NULL,
    reason         VARCHAR(500) NULL,
    created_at     TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_vote_event_attachment FOREIGN KEY (attachment_id) REFERENCES milestone_attachments(id) ON DELETE CASCADE,
    CONSTRAINT fk_vote_event_voter FOREIGN KEY (voter_id) REFERENCES users(id)
);
CREATE INDEX idx_vote_events_attachment ON proof_vote_events(attachment_id, created_at);

-- Votes cast before this migration are already in the general audit log, one row per vote or change,
-- with the vote after the change in details.after. Rebuild the trail from those.
INSERT INTO proof_vote_events (attachment_id, voter_id, upvote, reason, created_at)
SELECT CAST(JSON_UNQUOTE(JSON_EXTRACT(l.details, '$.after.attachmentId')) AS UNSIGNED),
       l.user_id,
       JSON_UNQUOTE(JSON_EXTRACT(l.details, '$.after.upvote')) = 'true',
       CASE WHEN JSON_TYPE(JSON_EXTRACT(l.details, '$.after.reason')) = 'NULL' THEN NULL
            ELSE JSON_UNQUOTE(JSON_EXTRACT(l.details, '$.after.reason')) END,
       l.created_at
FROM audit_logs l
JOIN milestone_attachments a ON a.id = CAST(JSON_UNQUOTE(JSON_EXTRACT(l.details, '$.after.attachmentId')) AS UNSIGNED)
WHERE l.entity_type = 'ProofVote' AND l.user_id IS NOT NULL AND JSON_VALID(l.details)
  AND JSON_EXTRACT(l.details, '$.after.attachmentId') IS NOT NULL;

-- The demo votes from V16 went straight into the database, so they have no audit row. Give any
-- vote still missing from the trail one entry, dated when it was last changed.
INSERT INTO proof_vote_events (attachment_id, voter_id, upvote, reason, created_at)
SELECT v.attachment_id, v.voter_id, v.upvote, v.reason, v.updated_at
FROM proof_votes v
WHERE NOT EXISTS (SELECT 1 FROM proof_vote_events e WHERE e.attachment_id = v.attachment_id AND e.voter_id = v.voter_id);
