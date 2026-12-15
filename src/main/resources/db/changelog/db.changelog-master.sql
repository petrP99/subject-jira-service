--liquibase formatted sql

--changeset subject-service:1
CREATE TABLE subject
(
    id              uuid PRIMARY KEY,
    description     text        NOT NULL,
    submitted_at    timestamptz NOT NULL        DEFAULT now(),
    jira_issue_id   uuid        NOT NULL UNIQUE DEFAULT gen_random_uuid(),
    attempt         bigint      NOT NULL        DEFAULT 0,
    next_attempt_at timestamptz NOT NULL        DEFAULT now(),
    delivered_at    timestamptz
);

CREATE INDEX subject_pending_idx ON subject (next_attempt_at, id)
    WHERE delivered_at IS NULL;
