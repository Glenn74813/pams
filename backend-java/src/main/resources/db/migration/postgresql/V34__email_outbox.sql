-- TOR General 2.1-2.3 / 5.2 (TPB), 4.1 b and e.ii (BOI): notifications by email. Every in-app
-- notification is queued here in the same transaction as the change it reports, and a background
-- job sends the queue over the SMTP account set in Settings → Email, retrying failures.
CREATE TABLE email_outbox (
    id              bigserial PRIMARY KEY,
    user_id         bigint REFERENCES users (id) ON DELETE SET NULL,
    to_address      varchar(255) NOT NULL,
    to_name         varchar(255),
    subject         varchar(500) NOT NULL,
    body            text         NOT NULL,
    attachment_name varchar(255),
    attachment_type varchar(150),
    attachment_data bytea,
    related_type    varchar(255),
    related_id      bigint,
    status          varchar(20)  NOT NULL DEFAULT 'pending',
    attempts        integer      NOT NULL DEFAULT 0,
    next_attempt_at timestamp(0) NOT NULL,
    last_error      text,
    sent_at         timestamp(0),
    created_at      timestamp(0) NOT NULL,
    CONSTRAINT email_outbox_status_check CHECK (status IN ('pending', 'sending', 'sent', 'failed'))
);
CREATE INDEX email_outbox_due_index ON email_outbox (status, next_attempt_at);
CREATE INDEX email_outbox_created_index ON email_outbox (created_at);

-- A person may turn notification emails off for themself (Settings → My account).
ALTER TABLE users ADD COLUMN email_notifications boolean NOT NULL DEFAULT true;
