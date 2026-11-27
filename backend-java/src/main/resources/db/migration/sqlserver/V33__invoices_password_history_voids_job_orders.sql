-- Same as PostgreSQL V33. Foreign keys to users carry no cascade: users has an INSTEAD OF DELETE
-- trigger, so the application removes a deleted user's password history itself.
ALTER TABLE [inspection_acceptance_reports] ADD [invoice_number] nvarchar(100) NULL;
ALTER TABLE [inspection_acceptance_reports] ADD [invoice_date] date NULL;
ALTER TABLE [payment_tranches] ADD [or_number] nvarchar(100) NULL;
ALTER TABLE [payment_tranches] ADD [or_date] date NULL;

CREATE TABLE [password_histories] (
    [id] bigint IDENTITY(1,1) NOT NULL,
    [user_id] bigint NOT NULL,
    [password_hash] nvarchar(255) NOT NULL,
    [created_at] datetime2(0) NULL,
    CONSTRAINT [password_histories_pkey] PRIMARY KEY ([id]),
    CONSTRAINT [password_histories_user_id_foreign] FOREIGN KEY ([user_id]) REFERENCES [users] ([id])
);
CREATE INDEX [password_histories_user_index] ON [password_histories] ([user_id], [id]);

CREATE TABLE [accountability_voids] (
    [id] bigint IDENTITY(1,1) NOT NULL,
    [document_number] nvarchar(50) NOT NULL,
    [document_type] nvarchar(10) NOT NULL,
    [issued_date] date NULL,
    [holder_id] bigint NULL,
    [holder_name] nvarchar(255) NULL,
    [asset_count] int NOT NULL,
    [total_amount] numeric(15, 2) NOT NULL DEFAULT 0,
    [assets] nvarchar(max) NULL,
    [reason] nvarchar(max) NOT NULL,
    [voided_by] bigint NULL,
    [voided_at] datetime2(0) NOT NULL,
    CONSTRAINT [accountability_voids_pkey] PRIMARY KEY ([id]),
    CONSTRAINT [accountability_voids_number_unique] UNIQUE ([document_number]),
    CONSTRAINT [accountability_voids_holder_id_foreign] FOREIGN KEY ([holder_id]) REFERENCES [users] ([id]),
    CONSTRAINT [accountability_voids_voided_by_foreign] FOREIGN KEY ([voided_by]) REFERENCES [users] ([id]),
    CONSTRAINT [accountability_voids_type_check] CHECK ([document_type] IN (N'PAR', N'ICS'))
);

ALTER TABLE [property_transfers] DROP CONSTRAINT [property_transfers_type_check];
ALTER TABLE [property_transfers] ADD CONSTRAINT [property_transfers_type_check]
    CHECK ([transfer_type] IN (N'transfer', N'return', N'reissue', N'void'));

ALTER TABLE [property_maintenance] ADD [job_order_number] nvarchar(30) NULL;
GO
UPDATE m SET [job_order_number] = x.[num]
FROM [property_maintenance] m
JOIN (SELECT [id], CONCAT(N'JO-', FORMAT(COALESCE([created_at], SYSDATETIME()), 'yyyy'), N'-',
                          RIGHT(CONCAT(N'0000', CAST(ROW_NUMBER() OVER (PARTITION BY YEAR(COALESCE([created_at], SYSDATETIME())) ORDER BY [id]) AS nvarchar(10))), 4)) AS [num]
      FROM [property_maintenance]) x ON x.[id] = m.[id];
CREATE UNIQUE INDEX [property_maintenance_job_order_unique] ON [property_maintenance] ([job_order_number]) WHERE [job_order_number] IS NOT NULL;

ALTER TABLE [purchase_requests] ADD [pr_type] nvarchar(30) NOT NULL CONSTRAINT [purchase_requests_pr_type_default] DEFAULT N'goods';
GO
ALTER TABLE [purchase_requests] ADD CONSTRAINT [purchase_requests_pr_type_check]
    CHECK ([pr_type] IN (N'goods', N'general_services', N'infrastructure', N'consulting'));

ALTER TABLE [categories] ADD [account_code] nvarchar(20) NULL;
ALTER TABLE [categories] ADD [account_title] nvarchar(255) NULL;
