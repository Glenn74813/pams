-- COA Circular 2022-004 on semi-expendable property.
-- Each item carries the agency's estimated useful life (§4.12).
ALTER TABLE items ADD COLUMN useful_life_years integer CHECK (useful_life_years BETWEEN 1 AND 50);

-- Each ICS line knows whether it is low-valued (unit cost of ₱5,000 or less) or high-valued (§4.8), the cost and useful
-- life at issue, when a low-valued ICS lapses at the end of the useful life (§4.10), and when it is due for renewal,
-- three years after the ICS date (§4.1). A second issue of the same item to the same holder records why (§4.10).
ALTER TABLE semi_expendable_issues ADD COLUMN value_class varchar(4) CHECK (value_class IN ('low', 'high'));
ALTER TABLE semi_expendable_issues ADD COLUMN unit_cost numeric(15,2);
ALTER TABLE semi_expendable_issues ADD COLUMN useful_life_years integer;
ALTER TABLE semi_expendable_issues ADD COLUMN ics_date date;
ALTER TABLE semi_expendable_issues ADD COLUMN expires_on date;
ALTER TABLE semi_expendable_issues ADD COLUMN renew_by date;
ALTER TABLE semi_expendable_issues ADD COLUMN previous_ics_number varchar(255);
ALTER TABLE semi_expendable_issues ADD COLUMN justification text;
UPDATE semi_expendable_issues SET ics_date = issued_date;
UPDATE semi_expendable_issues SET unit_cost = (SELECT ri.unit_cost FROM request_items ri
    WHERE ri.request_id = semi_expendable_issues.request_id AND ri.item_id = semi_expendable_issues.item_id AND ri.unit_cost IS NOT NULL
    ORDER BY ri.id LIMIT 1);
UPDATE semi_expendable_issues SET value_class = CASE WHEN unit_cost <= 5000 THEN 'low' ELSE 'high' END WHERE unit_cost IS NOT NULL;
UPDATE semi_expendable_issues SET renew_by = issued_date + INTERVAL '3 years' WHERE status <> 'returned';
CREATE INDEX semi_expendable_issues_renew_by_index ON semi_expendable_issues (renew_by);
CREATE INDEX semi_expendable_issues_expires_on_index ON semi_expendable_issues (expires_on);

-- Low- and high-valued items get separate ICS series (Annex B, II Note 2), so a request may carry two ICS numbers.
ALTER TABLE requests ADD COLUMN ics_low_number varchar(255);

-- Receipt of Returned Semi-Expendable Property (Annex A.6), for returns of request-issued and tagged property alike.
-- Unserviceable returns are listed on the IIRUSP (Annex A.10) for disposal.
CREATE TABLE semi_expendable_returns (
    id bigserial PRIMARY KEY,
    rrsp_number varchar(255) NOT NULL UNIQUE,
    return_date date NOT NULL,
    issue_id bigint REFERENCES semi_expendable_issues(id),
    property_id bigint REFERENCES properties(id),
    item_id bigint NOT NULL REFERENCES items(id),
    quantity integer NOT NULL CHECK (quantity > 0),
    serviceable boolean NOT NULL,
    ics_number varchar(255),
    end_user varchar(255),
    remarks text,
    received_by bigint REFERENCES users(id),
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CHECK (issue_id IS NOT NULL OR property_id IS NOT NULL)
);
CREATE INDEX semi_expendable_returns_issue_index ON semi_expendable_returns (issue_id);
CREATE INDEX semi_expendable_returns_property_index ON semi_expendable_returns (property_id);
