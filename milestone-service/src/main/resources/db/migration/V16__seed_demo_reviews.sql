-- Seed-only, like V13: scoped to the demo agency's projects so real data is never touched.
-- Adds a demo reviewer (password Demo@12345, same as the other demo logins) and a few votes so the
-- demo shows all three review outcomes: verified, rejected, and still waiting.
INSERT INTO users (username, email, password_hash, role, full_name, agency_name, is_active)
SELECT 'reviewer_demo', 'reviewer@trackph.demo', password_hash, 'REVIEWER', 'Demo Reviewer', NULL, TRUE
FROM users WHERE username = 'admin_demo'
  AND NOT EXISTS (SELECT 1 FROM users WHERE username = 'reviewer_demo');

-- The admin checks every proof behind the finished market project, so it reads COMPLETED with no asterisk.
INSERT INTO proof_votes (attachment_id, voter_id, upvote, reason)
SELECT a.id, admin.id, TRUE, 'Matches the turnover documents on file.'
FROM milestone_attachments a
JOIN milestones m ON m.id = a.milestone_id
JOIN projects p ON p.id = m.project_id
JOIN users agency ON agency.id = p.agency_id AND agency.username = 'doh_agency'
JOIN users admin ON admin.username = 'admin_demo'
WHERE p.name = 'Public Market Modernization' AND a.deleted_at IS NULL;

-- The reviewer rejects one proof on the already-delayed road project. That milestone loses its claim and
-- reads OVERDUE at the next startup, which shows how a rejection pulls a status back.
INSERT INTO proof_votes (attachment_id, voter_id, upvote, reason)
SELECT a.id, rev.id, FALSE, 'Placeholder PDF, not the approved road design.'
FROM milestone_attachments a
JOIN milestones m ON m.id = a.milestone_id
JOIN projects p ON p.id = m.project_id
JOIN users agency ON agency.id = p.agency_id AND agency.username = 'doh_agency'
JOIN users rev ON rev.username = 'reviewer_demo'
WHERE p.name = 'Rural Farm-to-Market Road' AND m.title = 'Road Survey and Design' AND a.deleted_at IS NULL;

-- review_state is normally written by ReviewService. At the seeded threshold of 1 vote, one vote decides.
UPDATE milestone_attachments a JOIN proof_votes v ON v.attachment_id = a.id
SET a.review_state = IF(v.upvote, 'VERIFIED', 'REJECTED');
