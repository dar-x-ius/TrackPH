-- Optional map pin per milestone, for long road or rail projects where each stretch of work is somewhere else.
-- Most milestones leave these NULL and the project's own pin stands for them.
ALTER TABLE milestones
    ADD COLUMN latitude DOUBLE NULL,
    ADD COLUMN longitude DOUBLE NULL;
