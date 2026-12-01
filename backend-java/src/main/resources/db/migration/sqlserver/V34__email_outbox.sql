-- Same as PostgreSQL V34. The user key carries no ON DELETE action (users has an INSTEAD OF DELETE
-- trigger); the application clears a deleted user's outbox rows first.
CREATE TABLE [email_outbox] (
    [id] bigint IDENTITY(1,1) NOT NULL,
    [user_id] bigint NULL,
    [to_address] nvarchar(255) NOT NULL,
    [to_name] nvarchar(255) NULL,
    [subject] nvarchar(500) NOT NULL,
    [body] nvarchar(max) NOT NULL,
    [attachment_name] nvarchar(255) NULL,
    [attachment_type] nvarchar(150) NULL,
    [attachment_data] varbinary(max) NULL,
    [related_type] nvarchar(255) NULL,
    [related_id] bigint NULL,
    [status] nvarchar(20) NOT NULL CONSTRAINT [email_outbox_status_default] DEFAULT N'pending',
    [attempts] int NOT NULL CONSTRAINT [email_outbox_attempts_default] DEFAULT 0,
    [next_attempt_at] datetime2(0) NOT NULL,
    [last_error] nvarchar(max) NULL,
    [sent_at] datetime2(0) NULL,
    [created_at] datetime2(0) NOT NULL,
    CONSTRAINT [email_outbox_pkey] PRIMARY KEY ([id]),
    CONSTRAINT [email_outbox_user_id_foreign] FOREIGN KEY ([user_id]) REFERENCES [users] ([id]),
    CONSTRAINT [email_outbox_status_check] CHECK ([status] IN (N'pending', N'sending', N'sent', N'failed'))
);
CREATE INDEX [email_outbox_due_index] ON [email_outbox] ([status], [next_attempt_at]);
CREATE INDEX [email_outbox_created_index] ON [email_outbox] ([created_at]);

ALTER TABLE [users] ADD [email_notifications] bit NOT NULL CONSTRAINT [users_email_notifications_default] DEFAULT 1;
