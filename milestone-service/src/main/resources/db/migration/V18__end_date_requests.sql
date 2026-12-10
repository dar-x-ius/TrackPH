-- Moving a project's end date once it is set now goes through a request that an ADMIN approves, and every request stays on
-- record so the page can show the whole history of a deadline. An admin's own change is stored as already approved.
CREATE TABLE end_date_requests (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id     BIGINT NOT NULL,
    requested_by   BIGINT NOT NULL,
    old_end_date   DATE NOT NULL,
    new_end_date   DATE NOT NULL,
    reason         VARCHAR(500) NOT NULL,
    -- Only for an early finish: what the project actually cost, shown next to the budget.
    amount_spent   DECIMAL(15,2) NULL,
    status         ENUM('PENDING','APPROVED','REJECTED') NOT NULL DEFAULT 'PENDING',
    decided_by     BIGINT NULL,
    decided_at     TIMESTAMP NULL,
    decision_note  VARCHAR(500) NULL,
    created_at     TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_end_date_req_project FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE,
    CONSTRAINT fk_end_date_req_requester FOREIGN KEY (requested_by) REFERENCES users(id),
    CONSTRAINT fk_end_date_req_decider FOREIGN KEY (decided_by) REFERENCES users(id)
);
CREATE INDEX idx_end_date_req_project ON end_date_requests(project_id, created_at);
CREATE INDEX idx_end_date_req_status ON end_date_requests(status);

ALTER TABLE projects ADD COLUMN amount_spent DECIMAL(15,2) NULL;
ALTER TABLE projects MODIFY status ENUM('PLANNED','IN_PROGRESS','DELAYED','COMPLETED','COMPLETED_EARLY','COMPLETED_LATE','CANCELLED') NOT NULL DEFAULT 'PLANNED';
ALTER TABLE alerts MODIFY type ENUM('DEADLINE_MISSED','DELAY_DETECTED','STATUS_CHANGE','REPORT_SUBMITTED','END_DATE_CHANGE') NOT NULL;
