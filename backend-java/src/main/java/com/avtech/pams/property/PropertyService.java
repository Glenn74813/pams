package com.avtech.pams.property;

import com.avtech.pams.audit.AuditService;
import com.avtech.pams.auth.CurrentUser;
import com.avtech.pams.common.ApiException;
import com.avtech.pams.common.DocumentNumbers;
import com.avtech.pams.semiexpendable.SemiExpendableReturn;
import com.avtech.pams.semiexpendable.SemiExpendableReturnRepository;
import com.avtech.pams.semiexpendable.SemiExpendableRules;
import com.avtech.pams.common.Times;
import com.avtech.pams.inventory.Item;
import com.avtech.pams.inventory.Stock;
import com.avtech.pams.inventory.StockLedger;
import com.avtech.pams.notification.NotificationService;
import com.avtech.pams.user.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The accountability life of an asset. Every change of hands produces a numbered document:
 * registration/re-issue a PAR (PPE) or ICS (semi-expendable), a transfer a PTR, and a return a
 * PRS (PPE) or RRSP (semi-expendable) — and is kept in the transfer history.
 */
@Service
public class PropertyService {

    static final String TYPE = "App\\Models\\Property";
    // Numbers stay taken after an asset moves on, so the history table is part of the series too.
    private static final String[] ACCOUNTABILITY_COLS = {"requests.par_number", "requests.ics_number", "properties.accountability_number",
            "property_transfers.reference_number"};

    private final PropertyRepository properties;
    private final PropertyTransferRepository transfers;
    private final StockLedger ledger;
    private final DocumentNumbers numbers;
    private final UserRepository users;
    private final NotificationService notifications;
    private final AuditService audit;
    private final CurrentUser current;
    private final JdbcTemplate jdbc;
    private final SemiExpendableRules semiRules;
    private final SemiExpendableReturnRepository semiReturns;

    public PropertyService(PropertyRepository properties, PropertyTransferRepository transfers, StockLedger ledger, DocumentNumbers numbers, UserRepository users, NotificationService notifications,
                           AuditService audit, CurrentUser current, JdbcTemplate jdbc, SemiExpendableRules semiRules, SemiExpendableReturnRepository semiReturns) {
        this.semiRules = semiRules;
        this.semiReturns = semiReturns;
        this.properties = properties;
        this.transfers = transfers;
        this.ledger = ledger;
        this.numbers = numbers;
        this.users = users;
        this.notifications = notifications;
        this.audit = audit;
        this.current = current;
        this.jdbc = jdbc;
    }

    public record UnitInput(String serialNumber, String tagNumber, String condition) {
    }

    public record RegisterInput(Long itemId, Long stockId, Long assignedTo, LocalDate assignedDate, String condition,
                                Integer usefulLifeYears, BigDecimal salvageValue, List<UnitInput> units) {
    }

    public record Registered(String accountabilityNumber, List<Property> properties) {
    }

    /** Moves units out of a stock lot into accountable property under one PAR or ICS. */
    @Transactional
    public Registered register(RegisterInput in) {
        if (in.itemId() == null) throw ApiException.validation("item_id", "Choose the item.");
        if (in.assignedTo() == null) throw ApiException.validation("assigned_to", "Choose who will be accountable for the asset.");
        if (in.units() == null || in.units().isEmpty()) throw ApiException.validation("units", "Add at least one unit.");
        String condition = condition(in.condition(), "good");
        if (!users.existsById(in.assignedTo())) throw ApiException.validation("assigned_to", "That person no longer exists.");
        int life = in.usefulLifeYears() == null ? 5 : in.usefulLifeYears();
        if (life < 1 || life > 50) throw ApiException.validation("useful_life_years", "Useful life must be between 1 and 50 years.");
        if (in.salvageValue() != null && in.salvageValue().signum() < 0) throw ApiException.validation("salvage_value", "Salvage value cannot be negative.");

        Item item = ledger.lock(in.itemId());
        if (!item.isPpe() && !item.isSemiExpendable()) {
            throw ApiException.validation("item_id", "Only PPE and semi-expendable items are registered as property; consumables are issued through requests.");
        }
        // An assembled unit (e.g. a Clone PC) draws stock through its parts list instead; a lot, if chosen, only supplies brand details.
        boolean assembly = item.isAssembly();
        if (in.stockId() == null && !assembly) throw ApiException.validation("stock_id", "Choose the stock lot the units come from.");

        Set<String> tags = new HashSet<>();
        Set<String> serials = new HashSet<>();
        for (UnitInput u : in.units()) {
            if (u.tagNumber() != null && !u.tagNumber().isBlank()) {
                String t = u.tagNumber().trim();
                if (!tags.add(t.toLowerCase()) || properties.existsByTagNumberIgnoreCase(t)) {
                    throw ApiException.validation("units", "Tag number " + t + " is already used.");
                }
            }
            if (u.serialNumber() != null && !u.serialNumber().isBlank()) {
                String s = u.serialNumber().trim();
                if (!serials.add(s.toLowerCase()) || properties.existsBySerialNumberIgnoreCase(s)) {
                    throw ApiException.validation("units", "Serial number " + s + " is already registered.");
                }
            }
            if (u.condition() != null && !u.condition().isBlank()) condition(u.condition(), null);
        }

        int qty = in.units().size();
        int before = item.getCurrentStock();
        Stock lot = assembly ? (in.stockId() == null ? null : ledger.lot(item, in.stockId())) : ledger.takeFromLot(item, in.stockId(), qty);
        // Semi-expendable: an ICS of the low- or high-valued series by the unit's cost (COA Circular 2022-004 §4.14).
        String doc = item.isPpe() ? numbers.monthly("PAR", ACCOUNTABILITY_COLS)
                : semiRules.icsNumber(assembly || lot == null ? SemiExpendableRules.HIGH : SemiExpendableRules.valueClass(lot.getUnitCost()));
        LocalDate date = in.assignedDate() == null ? LocalDate.now(Times.ZONE) : in.assignedDate();

        List<Property> created = new ArrayList<>();
        for (UnitInput u : in.units()) {
            Property p = new Property();
            p.setItemId(item.getId());
            p.setStockId(lot == null ? null : lot.getId());
            p.setTagNumber(u.tagNumber() != null && !u.tagNumber().isBlank() ? u.tagNumber().trim() : numbers.yearly("PROP", "properties.tag_number"));
            p.setSerialNumber(blank(u.serialNumber()));
            if (lot != null) {
                p.setBrand(lot.getBrandName());
                p.setSpecifications(lot.getSpecifications());
                p.setWarranty(lot.getWarranty());
                p.setWarrantyMonths(lot.getWarrantyMonths());
            }
            p.setAssignedTo(in.assignedTo());
            p.setAssignedDate(date);
            p.setAccountabilityNumber(doc);
            p.setStatus(Property.ASSIGNED);
            p.setCondition(u.condition() != null && !u.condition().isBlank() ? u.condition() : condition);
            // An assembled unit is costed from its parts as they are added.
            BigDecimal cost = assembly ? BigDecimal.ZERO : lot.getUnitCost();
            p.setAcquisitionCost(cost);
            p.setAcquisitionDate(lot == null || lot.getReceivedDate() == null ? date : lot.getReceivedDate());
            p.setUsefulLifeYears(life);
            p.setSalvageValue(in.salvageValue());
            // Semi-expendable is expensed on issue; only PPE depreciates.
            p.setDepreciable(item.isPpe());
            p.setCurrentBookValue(cost);
            properties.saveAndFlush(p);
            // The original PAR/ICS opens the asset's accountability history.
            transfers.save(new PropertyTransfer(p.getId(), PropertyTransfer.REISSUE, null, in.assignedTo(), date,
                    "Registered from stock", current.user().getId(), doc));
            created.add(p);
        }
        if (!assembly) {
            ledger.log(item, current.user().getId(), "stock_out", qty, before, TYPE, created.get(0).getId(),
                    "Registered " + qty + " unit(s) as property under " + doc + (lot.getBrandName() == null ? "" : " (" + lot.getBrandName() + ")"));
        }
        audit.record("created", TYPE, created.get(0).getId(), "Registered " + qty + " " + item.getName() + " under " + doc, null,
                Map.of("tags", created.stream().map(Property::getTagNumber).toList(), "assigned_to", in.assignedTo(), "document", doc));
        notifications.notifyUser(in.assignedTo(), "property_transfer_in", "Property issued to you",
                qty + " " + item.getName() + " issued to you under " + doc + ".", TYPE, created.get(0).getId());
        return new Registered(doc, created);
    }

    public record DetailsInput(String tagNumber, String serialNumber, String brand, String specifications, String warranty,
                               Integer warrantyMonths, String condition, Integer usefulLifeYears, BigDecimal salvageValue) {
    }

    /** Descriptive details only; who holds it and its status change through their own actions. */
    @Transactional
    public Property update(Long id, DetailsInput in) {
        Property p = lock(id);
        if (p.isGone()) throw ApiException.of(HttpStatus.CONFLICT, "Disposed assets cannot be edited.");
        Map<String, Object> before = snapshot(p);
        if (in.tagNumber() != null && !in.tagNumber().isBlank() && !in.tagNumber().trim().equalsIgnoreCase(p.getTagNumber())) {
            if (properties.existsByTagNumberIgnoreCaseAndIdNot(in.tagNumber().trim(), id)) throw ApiException.validation("tag_number", "That tag number is already used.");
            p.setTagNumber(in.tagNumber().trim());
        }
        if (in.serialNumber() != null) {
            String s = blank(in.serialNumber());
            if (s != null && properties.existsBySerialNumberIgnoreCaseAndIdNot(s, id)) throw ApiException.validation("serial_number", "That serial number is already registered.");
            p.setSerialNumber(s);
        }
        if (in.brand() != null) p.setBrand(blank(in.brand()));
        if (in.specifications() != null) p.setSpecifications(blank(in.specifications()));
        if (in.warranty() != null) p.setWarranty(blank(in.warranty()));
        if (in.warrantyMonths() != null) {
            if (in.warrantyMonths() < 0) throw ApiException.validation("warranty_months", "Warranty months cannot be negative.");
            p.setWarrantyMonths(in.warrantyMonths());
        }
        if (in.condition() != null && !in.condition().isBlank()) p.setCondition(condition(in.condition(), null));
        boolean lifeChange = in.usefulLifeYears() != null && in.usefulLifeYears() != p.getUsefulLifeYears();
        boolean salvageChange = in.salvageValue() != null && (p.getSalvageValue() == null || in.salvageValue().compareTo(p.getSalvageValue()) != 0);
        if (lifeChange || salvageChange) {
            if (p.getAccumulatedDepreciation().signum() > 0) {
                throw ApiException.of(HttpStatus.CONFLICT, "Depreciation has already been posted for this asset, so its useful life and salvage value are fixed.");
            }
            if (lifeChange) {
                if (in.usefulLifeYears() < 1 || in.usefulLifeYears() > 50) throw ApiException.validation("useful_life_years", "Useful life must be between 1 and 50 years.");
                p.setUsefulLifeYears(in.usefulLifeYears());
            }
            if (salvageChange) {
                if (in.salvageValue().signum() < 0) throw ApiException.validation("salvage_value", "Salvage value cannot be negative.");
                p.setSalvageValue(in.salvageValue());
            }
        }
        properties.flush();
        changed(p, "Updated asset " + p.getTagNumber(), before);
        return p;
    }

    /** {@code serviceable}: for a returned semi-expendable asset, whether it can be re-issued (default yes). */
    public record MoveInput(Long toUser, String reason, LocalDate date, String condition, Boolean serviceable) {
    }

    /** The ICS for a semi-expendable asset, by its cost, or null for PPE. */
    private String semiIcs(Property p) {
        boolean ppe = jdbc.queryForObject("select is_expandable from items where id = ?", Boolean.class, p.getItemId());
        return ppe ? null : semiRules.icsNumber(SemiExpendableRules.valueClass(p.getAcquisitionCost()));
    }

    /** PTR: from the current holder to someone else. */
    @Transactional
    public PropertyTransfer transfer(Long id, MoveInput in) {
        Property p = lock(id);
        if (p.getAssignedTo() == null) throw ApiException.of(HttpStatus.CONFLICT, "This asset has no holder; issue it instead of transferring it.");
        if (!Property.ASSIGNED.equals(p.getStatus())) throw ApiException.of(HttpStatus.CONFLICT, "Only assets in use can be transferred (this one is " + p.getStatus().replace('_', ' ') + ").");
        requireOnSite(p);
        requireReason(in);
        if (in.toUser() == null || !users.existsById(in.toUser())) throw ApiException.validation("to_user", "Choose who the asset goes to.");
        if (in.toUser().equals(p.getAssignedTo())) throw ApiException.validation("to_user", "The asset is already with that person.");
        Long from = p.getAssignedTo();
        String ref = numbers.monthly("PTR", "property_transfers.reference_number");
        LocalDate date = date(in);
        PropertyTransfer t = transfers.save(new PropertyTransfer(p.getId(), PropertyTransfer.TRANSFER, from, in.toUser(), date, in.reason().trim(), current.user().getId(), ref));
        p.setAssignedTo(in.toUser());
        p.setAssignedDate(date);
        // A change of custodian renews the ICS of semi-expendable property (COA Circular 2022-004 §4.1); PPE moves on the PTR.
        String ics = semiIcs(p);
        p.setAccountabilityNumber(ics != null ? ics : ref);
        if (in.condition() != null && !in.condition().isBlank()) p.setCondition(condition(in.condition(), null));
        properties.flush();
        audit.record("updated", TYPE, p.getId(), "Transferred asset " + p.getTagNumber() + " (" + ref + ")",
                Map.of("assigned_to", from), Map.of("assigned_to", in.toUser(), "reference", ref));
        notifications.notifyUser(in.toUser(), "property_transfer_in", "Property transferred to you",
                "Asset " + p.getTagNumber() + " was transferred to you under " + ref + ".", TYPE, p.getId());
        notifications.notifyUser(from, "property_transfer_out", "Property transferred from you",
                "Asset " + p.getTagNumber() + " is no longer under your accountability (" + ref + ").", TYPE, p.getId());
        return t;
    }

    /** PRS / RRSP: the holder turns the asset in to the property office. */
    @Transactional
    public PropertyTransfer turnIn(Long id, MoveInput in) {
        Property p = lock(id);
        if (p.getAssignedTo() == null) throw ApiException.of(HttpStatus.CONFLICT, "This asset has already been returned.");
        if (p.isGone()) throw ApiException.of(HttpStatus.CONFLICT, "Disposed assets cannot be returned.");
        requireOnSite(p);
        requireReason(in);
        boolean ppe = jdbc.queryForObject("select is_expandable from items where id = ?", Boolean.class, p.getItemId());
        String ref = ppe ? numbers.monthly("PRS", "property_transfers.reference_number") : semiRules.rrspNumber();
        Long from = p.getAssignedTo();
        PropertyTransfer t = transfers.save(new PropertyTransfer(p.getId(), PropertyTransfer.RETURN, from, null, date(in), in.reason().trim(), current.user().getId(), ref));
        if (!ppe) {
            // Receipt of Returned Semi-Expendable Property (Annex A.6); the ICS is cancelled on return (Annex B III-14).
            String holder = jdbc.queryForList("select name from users where id = ?", String.class, from).stream().findFirst().orElse(null);
            semiReturns.save(new SemiExpendableReturn(ref, date(in), null, p.getId(), p.getItemId(), 1, !Boolean.FALSE.equals(in.serviceable()),
                    p.getAccountabilityNumber(), holder, in.reason().trim(), current.user().getId()));
        }
        p.setAssignedTo(null);
        p.setAccountabilityNumber(null);
        if (Property.ASSIGNED.equals(p.getStatus())) p.setStatus(Property.AVAILABLE);
        if (in.condition() != null && !in.condition().isBlank()) p.setCondition(condition(in.condition(), null));
        properties.flush();
        audit.record("updated", TYPE, p.getId(), "Returned asset " + p.getTagNumber() + " (" + ref + ")",
                Map.of("assigned_to", from), Map.of("assigned_to", "property office", "reference", ref));
        notifications.notifyUser(from, "property_transfer_out", "Property return recorded",
                "Your return of asset " + p.getTagNumber() + " was recorded (" + ref + ").", TYPE, p.getId());
        return t;
    }

    /** A new PAR/ICS for a returned asset going back into use. */
    @Transactional
    public PropertyTransfer reissue(Long id, MoveInput in) {
        Property p = lock(id);
        if (p.getAssignedTo() != null) throw ApiException.of(HttpStatus.CONFLICT, "This asset is already issued; transfer it instead.");
        if (!Property.AVAILABLE.equals(p.getStatus())) throw ApiException.of(HttpStatus.CONFLICT, "Only available assets can be issued (this one is " + p.getStatus().replace('_', ' ') + ").");
        if (in.toUser() == null || !users.existsById(in.toUser())) throw ApiException.validation("to_user", "Choose who the asset goes to.");
        String reason = in.reason() == null || in.reason().isBlank() ? "Re-issued" : in.reason().trim();
        String ics = semiIcs(p);
        String doc = ics != null ? ics : numbers.monthly("PAR", ACCOUNTABILITY_COLS);
        LocalDate date = date(in);
        PropertyTransfer t = transfers.save(new PropertyTransfer(p.getId(), PropertyTransfer.REISSUE, null, in.toUser(), date, reason, current.user().getId(), doc));
        p.setAssignedTo(in.toUser());
        p.setAssignedDate(date);
        p.setAccountabilityNumber(doc);
        p.setStatus(Property.ASSIGNED);
        properties.flush();
        audit.record("updated", TYPE, p.getId(), "Issued asset " + p.getTagNumber() + " (" + doc + ")", null, Map.of("assigned_to", in.toUser(), "document", doc));
        notifications.notifyUser(in.toUser(), "property_transfer_in", "Property issued to you",
                "Asset " + p.getTagNumber() + " was issued to you under " + doc + ".", TYPE, p.getId());
        return t;
    }

    public record VoidInput(String documentNumber, String reason) {
    }

    public record Voided(String documentNumber, String documentType, int assets) {
    }

    /**
     * Voids a PAR or ICS issued in error (TOR C 16.3, 17.3). The number stays taken and the voided
     * document stays on record; its assets go back to the property office, ready to be issued again.
     * Only a document that opened the assets' current accountability (a registration or re-issue)
     * and has nothing recorded after it can be voided; a transfer is undone by transferring back.
     */
    @Transactional
    public Voided voidDocument(VoidInput in) {
        String number = in.documentNumber() == null ? null : in.documentNumber().trim();
        if (number == null || number.isEmpty()) throw ApiException.validation("document_number", "Enter the PAR or ICS number.");
        String reason = in.reason() == null ? null : in.reason().trim();
        if (reason == null || reason.length() < 5) throw ApiException.validation("reason", "Say why the document is voided.");
        if (reason.length() > 1000) throw ApiException.validation("reason", "Keep the reason under 1,000 characters.");
        Integer already = jdbc.queryForObject("select count(*) from accountability_voids where lower(document_number) = lower(?)", Integer.class, number);
        if (already != null && already > 0) throw ApiException.of(HttpStatus.CONFLICT, number + " is already voided.");
        List<Long> ids = jdbc.queryForList("select id from properties where lower(accountability_number) = lower(?) order by id", Long.class, number);
        if (ids.isEmpty()) {
            Integer seen = jdbc.queryForObject("select count(*) from property_transfers where lower(reference_number) = lower(?)", Integer.class, number);
            throw seen != null && seen > 0
                    ? ApiException.of(HttpStatus.CONFLICT, "No asset is held under " + number + " any more; a document whose assets have moved on cannot be voided.")
                    : ApiException.validation("document_number", "No asset in the register is held under " + number + ".");
        }
        List<Property> held = new ArrayList<>();
        for (Long id : ids) held.add(lock(id));
        String docNumber = held.get(0).getAccountabilityNumber();
        Long holder = held.get(0).getAssignedTo();
        LocalDate issued = held.get(0).getAssignedDate();
        boolean ppe = Boolean.TRUE.equals(jdbc.queryForObject("select is_expandable from items where id = ?", Boolean.class, held.get(0).getItemId()));
        BigDecimal total = BigDecimal.ZERO;
        List<String> tags = new ArrayList<>();
        for (Property p : held) {
            if (!Property.ASSIGNED.equals(p.getStatus())) throw ApiException.of(HttpStatus.CONFLICT, "Asset " + p.getTagNumber() + " is "
                    + p.getStatus().replace('_', ' ') + "; only a document whose assets are all in use can be voided.");
            requireOnSite(p);
            List<PropertyTransfer> moves = transfers.findByPropertyIdOrderByTransferDateDescIdDesc(p.getId());
            PropertyTransfer last = moves.isEmpty() ? null : moves.get(0);
            if (last == null || !PropertyTransfer.REISSUE.equals(last.getTransferType()) || !docNumber.equalsIgnoreCase(last.getReferenceNumber())) {
                throw ApiException.of(HttpStatus.CONFLICT, docNumber + " came from a transfer of asset " + p.getTagNumber()
                        + "; a transfer made in error is undone by transferring the asset back.");
            }
            Integer open = jdbc.queryForObject("select count(*) from disposal_requests where property_id = ? and status in ('draft', 'submitted', 'approved')",
                    Integer.class, p.getId());
            if (open != null && open > 0) throw ApiException.of(HttpStatus.CONFLICT, "Asset " + p.getTagNumber() + " has a disposal request in progress; settle it before voiding "
                    + docNumber + ".");
            total = total.add(p.getAcquisitionCost() == null ? BigDecimal.ZERO : p.getAcquisitionCost());
            tags.add(p.getTagNumber());
        }
        String holderName = holder == null ? null : jdbc.queryForList("select name from users where id = ?", String.class, holder).stream().findFirst().orElse(null);
        Long me = current.user().getId();
        LocalDate today = LocalDate.now(Times.ZONE);
        java.sql.Timestamp now = java.sql.Timestamp.valueOf(Times.now());
        jdbc.update("""
                insert into accountability_voids (document_number, document_type, issued_date, holder_id, holder_name, asset_count, total_amount, assets,
                                                  reason, voided_by, voided_at) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                docNumber, ppe ? "PAR" : "ICS", issued == null ? null : java.sql.Date.valueOf(issued), holder, holderName, held.size(), total,
                String.join(", ", tags), reason, me, now);
        for (Property p : held) {
            transfers.save(new PropertyTransfer(p.getId(), PropertyTransfer.VOID, holder, null, today, docNumber + " voided: " + reason, me, null));
            p.setAssignedTo(null);
            p.setAccountabilityNumber(null);
            p.setStatus(Property.AVAILABLE);
        }
        properties.flush();
        audit.record("voided", TYPE, held.get(0).getId(), (ppe ? "PAR " : "ICS ") + docNumber + " voided (" + held.size() + " asset(s)): " + reason,
                Map.of("document", docNumber, "assigned_to", holder == null ? "" : holder, "tags", tags), Map.of("assigned_to", "property office", "status", "voided"));
        if (holder != null) notifications.notifyUser(holder, "property_transfer_out", (ppe ? "PAR " : "ICS ") + "voided",
                docNumber + " was voided, so " + held.size() + " asset(s) are no longer under your accountability: " + reason, TYPE, held.get(0).getId());
        return new Voided(docNumber, ppe ? "PAR" : "ICS", held.size());
    }

    public record StatusInput(String action, String remarks) {
    }

    /**
     * repair: in use or available → under repair; in_service: back from repair; retire: a returned
     * asset taken out of service; reinstate: a retired asset back to available; found: a lost asset
     * recovered. Disposal goes through a disposal request.
     */
    @Transactional
    public Property changeStatus(Long id, StatusInput in) {
        Property p = lock(id);
        String before = p.getStatus();
        String action = in.action() == null ? "" : in.action();
        switch (action) {
            case "repair" -> {
                if (!Set.of(Property.ASSIGNED, Property.AVAILABLE).contains(before)) throw conflict(p, "sent for repair");
                p.setStatus(Property.UNDER_REPAIR);
            }
            case "in_service" -> {
                if (!Property.UNDER_REPAIR.equals(before)) throw conflict(p, "returned to service");
                p.setStatus(p.getAssignedTo() == null ? Property.AVAILABLE : Property.ASSIGNED);
            }
            case "retire" -> {
                if (p.getAssignedTo() != null) throw ApiException.of(HttpStatus.CONFLICT, "Record the asset's return before retiring it.");
                if (!Set.of(Property.AVAILABLE, Property.UNDER_REPAIR).contains(before)) throw conflict(p, "retired");
                requireOnSite(p);
                p.setStatus(Property.RETIRED);
            }
            case "found" -> {
                if (!Property.LOST.equals(before)) throw conflict(p, "marked found");
                p.setStatus(p.getAssignedTo() == null ? Property.AVAILABLE : Property.ASSIGNED);
            }
            case "reinstate" -> {
                if (!Property.RETIRED.equals(before)) throw conflict(p, "reinstated");
                p.setStatus(Property.AVAILABLE);
            }
            default -> throw ApiException.validation("action", "Unknown status change.");
        }
        properties.flush();
        Map<String, Object> to = new LinkedHashMap<>();
        to.put("status", p.getStatus());
        if (in.remarks() != null && !in.remarks().isBlank()) to.put("remarks", in.remarks().trim());
        audit.record("updated", TYPE, p.getId(), "Asset " + p.getTagNumber() + ": " + action.replace('_', ' '), Map.of("status", before), to);
        return p;
    }

    /**
     * Undoes a mistaken registration: only for an asset with no history (no transfers, gate passes,
     * disposals or posted depreciation). The unit goes back into the lot it came from.
     */
    @Transactional
    public void delete(Long id) {
        Property p = lock(id);
        // The registration's own issue row doesn't count; anything after it does.
        List<PropertyTransfer> moves = transfers.findByPropertyIdOrderByTransferDateDescIdDesc(id);
        boolean moved = moves.size() > 1 || (moves.size() == 1 && !PropertyTransfer.REISSUE.equals(moves.get(0).getTransferType()));
        boolean history = moved
                || count("gate_passes", id) > 0 || count("disposal_requests", id) > 0
                || count("property_depreciation_logs", id) > 0;
        if (history) {
            throw ApiException.of(HttpStatus.CONFLICT, "This asset has transfers, gate passes, disposals or depreciation on record, so it cannot be deleted. Return or dispose of it instead.");
        }
        Item item = ledger.lock(p.getItemId());
        if (item.isAssembly()) {
            // An assembled unit goes back as its parts, each to the lot it was drawn from.
            for (Map<String, Object> c : jdbc.queryForList("select description, quantity, stock_id from property_components where property_id = ? order by id", id)) {
                if (c.get("stock_id") == null) continue;
                int qty = ((Number) c.get("quantity")).intValue();
                int before = item.getCurrentStock();
                ledger.putBack(item, ((Number) c.get("stock_id")).longValue(), qty, null, null);
                ledger.log(item, current.user().getId(), "stock_in", qty, before, TYPE, p.getId(),
                        "Asset " + p.getTagNumber() + " deleted — " + c.get("description") + " returned to stock");
            }
            jdbc.update("delete from property_components where property_id = ?", id);
        } else {
            int before = item.getCurrentStock();
            ledger.putBack(item, p.getStockId(), 1, p.getAcquisitionCost(), "Returned from deleted asset " + p.getTagNumber());
            ledger.log(item, current.user().getId(), "stock_in", 1, before, TYPE, p.getId(), "Asset " + p.getTagNumber() + " deleted — unit returned to stock");
        }
        Map<String, Object> snap = snapshot(p);
        transfers.deleteAll(moves);
        properties.delete(p);
        properties.flush();
        audit.record("deleted", TYPE, id, "Deleted asset " + p.getTagNumber() + " (registration undone)", snap, null);
    }

    // ───────────────────────── helpers ─────────────────────────

    private Property lock(Long id) {
        return properties.lockById(id).orElseThrow(() -> ApiException.notFound("Asset"));
    }

    private int count(String table, Long propertyId) {
        Integer n = jdbc.queryForObject("select count(*) from " + table + " where property_id = ?", Integer.class, propertyId);
        return n == null ? 0 : n;
    }

    /** An asset out on a gate pass isn't physically here to be transferred, turned in or retired. */
    private void requireOnSite(Property p) {
        Integer out = jdbc.queryForObject("select count(*) from gate_passes where property_id = ? and status <> 'returned' and deleted_at is null",
                Integer.class, p.getId());
        if (out != null && out > 0) throw ApiException.of(HttpStatus.CONFLICT, "Asset " + p.getTagNumber() + " is out on a gate pass; record its return through the gate first.");
    }

    private static ApiException conflict(Property p, String what) {
        return ApiException.of(HttpStatus.CONFLICT, "An asset that is " + p.getStatus().replace('_', ' ') + " cannot be " + what + ".");
    }

    private static void requireReason(MoveInput in) {
        if (in.reason() == null || in.reason().isBlank()) throw ApiException.validation("reason", "Give the reason.");
    }

    private static LocalDate date(MoveInput in) {
        LocalDate d = in.date() == null ? LocalDate.now(Times.ZONE) : in.date();
        if (d.isAfter(LocalDate.now(Times.ZONE))) throw ApiException.validation("date", "The date cannot be in the future.");
        return d;
    }

    private static String condition(String c, String fallback) {
        if (c == null || c.isBlank()) return fallback;
        if (!Property.CONDITIONS.contains(c)) throw ApiException.validation("condition", "Condition must be excellent, good, fair or poor.");
        return c;
    }

    private void changed(Property p, String description, Map<String, Object> before) {
        Map<String, Object> after = snapshot(p);
        Map<String, Object> o = new LinkedHashMap<>();
        Map<String, Object> n = new LinkedHashMap<>();
        after.forEach((k, v) -> {
            if (!java.util.Objects.equals(before.get(k), v)) {
                o.put(k, before.get(k));
                n.put(k, v);
            }
        });
        if (!n.isEmpty()) audit.record("updated", TYPE, p.getId(), description, o, n);
    }

    private static Map<String, Object> snapshot(Property p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tag_number", p.getTagNumber());
        m.put("serial_number", p.getSerialNumber());
        m.put("brand", p.getBrand());
        m.put("condition", p.getCondition());
        m.put("status", p.getStatus());
        m.put("assigned_to", p.getAssignedTo());
        m.put("useful_life_years", p.getUsefulLifeYears());
        m.put("salvage_value", p.getSalvageValue() == null ? null : p.getSalvageValue().toPlainString());
        return m;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

}
