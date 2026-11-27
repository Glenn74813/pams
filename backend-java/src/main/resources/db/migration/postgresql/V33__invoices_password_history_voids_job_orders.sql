-- TOR B 5.5: the supplier's invoice is recorded on the IAR it came with (Appendix 62 "Invoice No. / Date"),
-- and the official receipt the supplier issues for a payment on the tranche it acknowledges.
ALTER TABLE inspection_acceptance_reports ADD COLUMN invoice_number varchar(100);
ALTER TABLE inspection_acceptance_reports ADD COLUMN invoice_date date;
ALTER TABLE payment_tranches ADD COLUMN or_number varchar(100);
ALTER TABLE payment_tranches ADD COLUMN or_date date;

-- TOR General 10.6: earlier password hashes, so a person cannot go back to a recent password.
CREATE TABLE password_histories (
    id            bigserial PRIMARY KEY,
    user_id       bigint       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    password_hash varchar(255) NOT NULL,
    created_at    timestamp(0)
);
CREATE INDEX password_histories_user_index ON password_histories (user_id, id);

-- TOR C 16.3-16.4 / 17.3-17.4: a PAR or ICS issued in error is voided, not deleted. Its number stays
-- taken, the assets go back to the property office, and the voided document stays on record.
CREATE TABLE accountability_voids (
    id              bigserial PRIMARY KEY,
    document_number varchar(50)    NOT NULL,
    document_type   varchar(10)    NOT NULL,
    issued_date     date,
    holder_id       bigint REFERENCES users (id),
    holder_name     varchar(255),
    asset_count     integer        NOT NULL,
    total_amount    numeric(15, 2) NOT NULL DEFAULT 0,
    assets          text,
    reason          text           NOT NULL,
    voided_by       bigint REFERENCES users (id),
    voided_at       timestamp(0)   NOT NULL,
    CONSTRAINT accountability_voids_type_check CHECK (document_type IN ('PAR', 'ICS')),
    CONSTRAINT accountability_voids_number_unique UNIQUE (document_number)
);

ALTER TABLE property_transfers DROP CONSTRAINT property_transfers_type_check;
ALTER TABLE property_transfers ADD CONSTRAINT property_transfers_type_check
    CHECK (transfer_type IN ('transfer', 'return', 'reissue', 'void'));

-- TOR C 23.3: each maintenance job carries a Job Order number (JO-YYYY-NNNN).
ALTER TABLE property_maintenance ADD COLUMN job_order_number varchar(30);
UPDATE property_maintenance m SET job_order_number = x.num
FROM (SELECT id, 'JO-' || to_char(coalesce(created_at, now()), 'YYYY') || '-'
                 || lpad(CAST(row_number() OVER (PARTITION BY to_char(coalesce(created_at, now()), 'YYYY') ORDER BY id) AS varchar), 4, '0') AS num
      FROM property_maintenance) x
WHERE x.id = m.id;
CREATE UNIQUE INDEX property_maintenance_job_order_unique ON property_maintenance (job_order_number) WHERE job_order_number IS NOT NULL;

-- TOR B 1.1d: the type of a purchase request.
ALTER TABLE purchase_requests ADD COLUMN pr_type varchar(30) NOT NULL DEFAULT 'goods';
ALTER TABLE purchase_requests ADD CONSTRAINT purchase_requests_pr_type_check
    CHECK (pr_type IN ('goods', 'general_services', 'infrastructure', 'consulting'));

-- TOR Other Reports 29: the government accounting (NGAS / Revised Chart of Accounts) account a category's items are booked to.
ALTER TABLE categories ADD COLUMN account_code varchar(20);
ALTER TABLE categories ADD COLUMN account_title varchar(255);
