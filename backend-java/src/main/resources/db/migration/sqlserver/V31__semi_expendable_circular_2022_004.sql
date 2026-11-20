-- Same as PostgreSQL V31: COA Circular 2022-004 on semi-expendable property (useful life per item, low/high value,
-- ICS lapse and renewal, separate ICS series, and the Receipt of Returned Semi-Expendable Property).
ALTER TABLE [items] ADD [useful_life_years] int NULL CONSTRAINT [items_useful_life_years_check] CHECK ([useful_life_years] BETWEEN 1 AND 50);

ALTER TABLE [semi_expendable_issues] ADD [value_class] nvarchar(4) NULL CONSTRAINT [semi_expendable_issues_value_class_check] CHECK ([value_class] IN (N'low', N'high'));
ALTER TABLE [semi_expendable_issues] ADD [unit_cost] decimal(15,2) NULL;
ALTER TABLE [semi_expendable_issues] ADD [useful_life_years] int NULL;
ALTER TABLE [semi_expendable_issues] ADD [ics_date] date NULL;
ALTER TABLE [semi_expendable_issues] ADD [expires_on] date NULL;
ALTER TABLE [semi_expendable_issues] ADD [renew_by] date NULL;
ALTER TABLE [semi_expendable_issues] ADD [previous_ics_number] nvarchar(255) NULL;
ALTER TABLE [semi_expendable_issues] ADD [justification] nvarchar(max) NULL;
GO
UPDATE [semi_expendable_issues] SET [ics_date] = [issued_date];
UPDATE [semi_expendable_issues] SET [unit_cost] = (SELECT TOP 1 ri.[unit_cost] FROM [request_items] ri
    WHERE ri.[request_id] = [semi_expendable_issues].[request_id] AND ri.[item_id] = [semi_expendable_issues].[item_id] AND ri.[unit_cost] IS NOT NULL
    ORDER BY ri.[id]);
UPDATE [semi_expendable_issues] SET [value_class] = CASE WHEN [unit_cost] <= 5000 THEN N'low' ELSE N'high' END WHERE [unit_cost] IS NOT NULL;
UPDATE [semi_expendable_issues] SET [renew_by] = DATEADD(year, 3, [issued_date]) WHERE [status] <> N'returned';
CREATE INDEX [semi_expendable_issues_renew_by_index] ON [semi_expendable_issues] ([renew_by]);
CREATE INDEX [semi_expendable_issues_expires_on_index] ON [semi_expendable_issues] ([expires_on]);

ALTER TABLE [requests] ADD [ics_low_number] nvarchar(255) NULL;

CREATE TABLE [semi_expendable_returns] (
    [id] bigint IDENTITY(1,1) NOT NULL,
    [rrsp_number] nvarchar(255) NOT NULL,
    [return_date] date NOT NULL,
    [issue_id] bigint NULL,
    [property_id] bigint NULL,
    [item_id] bigint NOT NULL,
    [quantity] int NOT NULL,
    [serviceable] bit NOT NULL,
    [ics_number] nvarchar(255) NULL,
    [end_user] nvarchar(255) NULL,
    [remarks] nvarchar(max) NULL,
    [received_by] bigint NULL,
    [created_at] datetime2(0) NULL,
    [updated_at] datetime2(0) NULL,
    CONSTRAINT [semi_expendable_returns_pkey] PRIMARY KEY ([id]),
    CONSTRAINT [semi_expendable_returns_rrsp_number_unique] UNIQUE ([rrsp_number]),
    CONSTRAINT [semi_expendable_returns_issue_id_foreign] FOREIGN KEY ([issue_id]) REFERENCES [semi_expendable_issues] ([id]),
    CONSTRAINT [semi_expendable_returns_property_id_foreign] FOREIGN KEY ([property_id]) REFERENCES [properties] ([id]),
    CONSTRAINT [semi_expendable_returns_item_id_foreign] FOREIGN KEY ([item_id]) REFERENCES [items] ([id]),
    CONSTRAINT [semi_expendable_returns_received_by_foreign] FOREIGN KEY ([received_by]) REFERENCES [users] ([id]),
    CONSTRAINT [semi_expendable_returns_quantity_check] CHECK ([quantity] > 0),
    CONSTRAINT [semi_expendable_returns_source_check] CHECK ([issue_id] IS NOT NULL OR [property_id] IS NOT NULL)
);
CREATE INDEX [semi_expendable_returns_issue_index] ON [semi_expendable_returns] ([issue_id]);
CREATE INDEX [semi_expendable_returns_property_index] ON [semi_expendable_returns] ([property_id]);
