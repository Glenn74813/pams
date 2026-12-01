# BOI and TPB Terms of Reference: combined requirements inventory and PAMS coverage

Sources:
- **BOI**: *Procurement of Off-the-Shelf Software for the Implementation of BOI Property and Inventory Management System (PIMS)*, PBD_BOI No. 2022-07 (`docs/BOI TOR.pdf`), Section VII Technical Specifications.
- **TPB**: *Terms of Reference, Procurement and Asset Management System (PAMS)*, Annex A, as of 14 July 2021 (`docs/TPB TOR.pdf`).

The full inventory is `docs/BOI-TPB-requirements-inventory.csv`, one row per requirement, with the BOI clause, the TPB item, PAMS status against each TOR, evidence and gap. The two statuses differ only where BOI asks for less (notifications: BOI wants email, TPB email and SMS). PAMS status for the TPB items comes from the re-audited `docs/TOR-compliance-matrix.csv`, which follows the TPB TOR item for item. The BOI-only rows were checked against the code for this comparison.

## How the two TORs compare

| | BOI PIMS (2022) | TPB PAMS (2021) |
|---|---|---|
| Scope | Inventory, property and supplies only: fixed assets and insurance, supplies, withdrawal/issuance, accountability, disposal, reports | The whole cycle: PPMP/APP planning, procurement (PR to DV), and the same inventory and property module |
| Budget (ABC) | ₱3,500,000; delivery in 6 months | ₱9,800,000 |
| Procurement planning and management | Not required (only "integration readiness" for budget and procurement) | Required (sections A and B, 77 items) |
| Inventory and property module | Sections 4.2.1.1.1–22: TPB section C 1–23 almost word for word | Section C 1–24, including the motor pool |
| Notifications | Email only | Email and SMS |
| Login | Username and password, plus "MFA using CAPTCHA" | Username and password; separate password policy and history |
| Idle sign-out | Configurable, 10 minutes stated | Configurable |
| Integration | Budget/procurement later; BI tool; API turned over | DBM-BTMS, accounting system (automatic entries), HR/PIS, shared libraries |
| Hosting | Not specified (migration to BOI servers) | Cloud; Windows Server 2019 and SQL Server 2019 |
| Reports | 40, inventory and property only (adds PIF, PTR, WMR, IRP, RPCSP, Inventory Summary, Invoice) | 42 forms and 37 other reports, including the procurement ones |
| Only in BOI | Two-level warehousing (8.2), appraised value, "For Disposal" status, end-user on PAR, BI tool, backup/archiving policies, CAPTCHA, VAPT remediation, data-migration template | — |
| Only in TPB | — | Procurement planning and management, motor pool, insurance as a sub-module, vehicle/fleet, HR/PIS upload, accounting linkage, 360° view, modular activation, how-to videos |

The TPB TOR is the broader document. About 90% of the BOI technical requirements appear in it with the same wording. BOI's numbering runs one section behind TPB's from section 8: it inserts two-level warehousing at 8.2 and merges TPB 9 and 10. The inventory maps every BOI clause to its TPB item.

## The inventory

377 requirements: 179 in both TORs, 175 only in TPB, 23 only in BOI.

| Required by | Rows | Y | Partial | N | N/A |
|---|---|---|---|---|---|
| Both | 179 | 103 | 66 | 10 | 0 |
| TPB only | 175 | 92 | 56 | 27 | 0 |
| BOI only | 23 | 10 | 8 | 2 | 3 |
| **Total** | **377** | **205** | **130** | **39** | **3** |

(Statuses as measured against TPB; one shared row, email notifications, is fully met for BOI.)

What that means for each TOR:

| TOR | Rows | Y | Partial | N | N/A |
|---|---|---|---|---|---|
| BOI (both + BOI only) | 202 | 114 (56%) | 73 (36%) | 12 (6%) | 3 |
| TPB (both + TPB only) | 354 | 195 (55%) | 122 (34%) | 37 (10%) | 0 |

By area:

| Area | Y | Partial | N | N/A |
|---|---|---|---|---|
| Scope and modules | 16 | 12 | 4 | |
| General system requirements | 18 | 26 | 5 | 1 |
| Procurement planning (PPMP/APP) | 8 | | 1 | |
| Procurement management | 46 | 15 | 7 | |
| Property and inventory: supplies | 24 | 23 | 4 | |
| Property and inventory: assets | 35 | 22 | 8 | |
| Reports | 36 | 6 | 7 | |
| Other reports | 15 | 19 | 3 | |
| Technical and administrative | 7 | 7 | | 2 |

## Gaps that matter for both TORs (N)

1. Insurance on assets (policy, insurer, coverage), and deliveries reported with or without insurance.
2. User-defined workflows.
3. Unit-of-measure conversion.
4. Department supplies: withdrawal schedules, withdrawal against schedule and approved budget, and emergency build-up above the standard level.
5. Accounting entries for asset movement and revaluation, and their transfer to the General Ledger.
6. Asset entitlement inquiry.
7. User-defined disposal memo template.

## Gaps that matter for BOI only

- **N**: appraised value on the asset record, and adjusting it.
- **Partial**:
  - CAPTCHA on login (an authenticator-app second factor exists)
  - a BI connector (CSV export and the API exist)
  - backup, archiving and reload policies set in the app (a daily backup job runs)
  - two-level warehousing with sub-warehouses per office
  - a "For Disposal" status
  - an end-user on the PAR separate from the accountable officer
  - a return slip that generates the new PAR/ICS automatically
  - the "Invoice" report

## Gaps that matter for TPB only (N)

- DBM-BTMS integration (PR, PO, DV).
- Accounting entries for ICS depreciation, issuances and disposals; full automatic integration and multi-company.
- HR/PIS upload of employees and offices.
- PPMP/APP realignment, supplemental and re-allocation, and the amendment comparison report.
- PR consolidation, currency conversion, blanket orders, split POs for two winning suppliers, and PO adjustment per supplier.
- Motor pool (vehicles, trips, fleet card).
- Reports: PPMP/APP per project, withdrawal utilization, APP collated, PO instruction, per-canvasser summaries, small-value posting monitoring.

## What would raise coverage most

Several Partial rows in both TORs share the same missing pieces. Building these would move many rows at once:

1. ~~**Email notifications**~~ — **done**: every notification is emailed through an outbox (Settings → Email), and RFQs are emailed to suppliers. TPB still asks for SMS.
2. **Warehouse/sub-warehouse master with department stock**: about 10 supplies rows (7.1–7.2, 8.1–8.4, 10.1–10.2, 11.1), and BOI's two-level warehousing.
3. **Asset record fields**: insurance, model/manufacturer, appraised value, end-user, "For Disposal" status, per-asset reclassification. This covers 14.1, 14.2, 14.9, 14.10, 15.1 and 18.1/19.1, and the insurance sub-module and report.
4. **Employee master** (position, employee no., regular/COS): PAR/ICS extraction (12.2), per-employee histories (18.4, 19.2), accountability reports per office and person.
5. **Common-use flag on items**: the four common-supplies reports (Other Reports 32–34, 37).
