package com.avtech.pams.report;

import com.avtech.pams.common.ApiException;
import com.avtech.pams.common.Times;
import com.avtech.pams.report.TorListReports.Period;
import com.avtech.pams.report.coa.Signatories;
import com.avtech.pams.report.coa.TabularReport;
import com.avtech.pams.report.coa.TabularReport.Kind;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The "Other Reports" of the TOR not covered elsewhere: PR monthly monitoring, disregarded PRs,
 * receipts and issuances of one category of supplies (e.g. IT supplies), monthly issuances of a
 * category, the summary of items by government accounting (NGAS / RCA) account, and voided PARs/ICSs.
 */
@Component
public class TorExtraReports {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    private static final String REQUEST = "App\\Models\\Request";

    private final JdbcTemplate jdbc;
    private final Signatories signatories;

    public TorExtraReports(JdbcTemplate jdbc, Signatories signatories) {
        this.jdbc = jdbc;
        this.signatories = signatories;
    }

    // ───────────────────────── purchase requests ─────────────────────────

    /** Every PR dated in the period, month by month: where it stands, how long it has been in process, and what it became. */
    public TabularReport prMonitoring(Period period, Long departmentId, String entity) {
        List<Object> args = new ArrayList<>();
        String when = period.on("pr.request_date", args);
        if (departmentId != null) {
            when += " and pr.department_id = ?";
            args.add(departmentId);
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select pr.id, pr.pr_number, pr.request_date, pr.pr_type, pr.purpose, pr.status, pr.total_amount, pr.cancelled_at, pr.updated_at,
                       d.name as department_name, u.name as requester_name
                from purchase_requests pr
                left join departments d on d.id = pr.department_id
                left join users u on u.id = pr.requested_by
                where pr.deleted_at is null""" + when + " order by pr.request_date, pr.pr_number", args.toArray());
        Map<Long, Set<String>> refs = references(rows);
        Map<Long, Set<String>> pos = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("select purchase_request_id, po_number from purchase_orders where deleted_at is null and purchase_request_id is not null order by po_number")) {
            pos.computeIfAbsent(((Number) r.get("purchase_request_id")).longValue(), k -> new LinkedHashSet<>()).add((String) r.get("po_number"));
        }
        TabularReport t = new TabularReport("PR Monthly Monitoring", "PURCHASE REQUEST MONTHLY MONITORING REPORT").entity(entity).subtitle(period.label())
                .col("PR No.", Kind.TEXT, 17).col("PR Date", Kind.DATE, 11).col("Office", Kind.TEXT, 20).col("Requested by", Kind.TEXT, 16)
                .col("PR Type", Kind.TEXT, 12).col("Purpose", Kind.TEXT, 28).col("Amount", Kind.MONEY, 13).col("Status", Kind.TEXT, 12)
                .col("Days in Process", Kind.INT, 9).col("RFQ / Bidding / APR", Kind.TEXT, 18).col("PO No.", Kind.TEXT, 18);
        LocalDate today = LocalDate.now(Times.ZONE);
        YearMonth month = null;
        Map<String, Integer> byStatus = new TreeMap<>();
        for (Map<String, Object> r : rows) {
            LocalDate date = TorListReports.date(r.get("request_date"));
            YearMonth m = date == null ? null : YearMonth.from(date);
            if (m != null && !m.equals(month)) {
                if (month != null) t.subtotal("Subtotal, " + month.format(MONTH));
                t.group(m.format(MONTH));
                month = m;
            }
            String status = (String) r.get("status");
            byStatus.merge(label(status), 1, Integer::sum);
            Long id = ((Number) r.get("id")).longValue();
            boolean closed = "cancelled".equals(status) || pos.containsKey(id);
            LocalDate end = closed ? TorListReports.date(r.get("cancelled_at") != null ? r.get("cancelled_at") : r.get("updated_at")) : today;
            Long days = date == null || end == null ? null : Math.max(0, ChronoUnit.DAYS.between(date, end));
            t.row(r.get("pr_number"), date, r.get("department_name"), r.get("requester_name"), prType(r.get("pr_type")), r.get("purpose"),
                    money(r.get("total_amount")), label(status), days, String.join(", ", refs.getOrDefault(id, Set.of())),
                    String.join(", ", pos.getOrDefault(id, Set.of())));
        }
        if (month != null) t.subtotal("Subtotal, " + month.format(MONTH));
        t.total("TOTAL (" + rows.size() + " PR)");
        if (!byStatus.isEmpty()) {
            List<String> parts = new ArrayList<>();
            byStatus.forEach((k, v) -> parts.add(k + ": " + v));
            t.note("By status — " + String.join("; ", parts) + ". Days in process run from the PR date to its purchase order or cancellation, or to today while it is open.");
        }
        t.sign("Prepared by:", signatories.resolve("supply_officer"), null);
        return t;
    }

    /**
     * PRs left without action: returned to the requester and not resubmitted, or drafted and never
     * submitted, for at least {@code idleDays} days since they were last touched.
     */
    public TabularReport disregardedPrs(Period period, Long departmentId, Integer idleDays, String entity) {
        int idle = idleDays == null ? 30 : idleDays;
        if (idle < 0 || idle > 3650) throw ApiException.validation("idle_days", "Days without action is between 0 and 3,650.");
        List<Object> args = new ArrayList<>();
        String when = period.on("pr.request_date", args);
        if (departmentId != null) {
            when += " and pr.department_id = ?";
            args.add(departmentId);
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select pr.pr_number, pr.request_date, pr.pr_type, pr.purpose, pr.status, pr.total_amount, pr.return_reason, pr.updated_at,
                       d.name as department_name, u.name as requester_name
                from purchase_requests pr
                left join departments d on d.id = pr.department_id
                left join users u on u.id = pr.requested_by
                where pr.deleted_at is null and pr.status in ('returned', 'draft')""" + when + " order by pr.request_date, pr.pr_number", args.toArray());
        TabularReport t = new TabularReport("Disregarded PRs", "SUMMARY OF DISREGARDED PURCHASE REQUESTS").entity(entity)
                .subtitle(period.label() + " · no action for " + idle + " day(s) or more")
                .col("PR No.", Kind.TEXT, 17).col("PR Date", Kind.DATE, 11).col("Office", Kind.TEXT, 20).col("Requested by", Kind.TEXT, 16)
                .col("PR Type", Kind.TEXT, 12).col("Purpose", Kind.TEXT, 26).col("Amount", Kind.MONEY, 13).col("Left as", Kind.TEXT, 22)
                .col("Last Action", Kind.DATE, 11).col("Days Idle", Kind.INT, 8);
        LocalDate today = LocalDate.now(Times.ZONE);
        int n = 0;
        for (Map<String, Object> r : rows) {
            LocalDate last = TorListReports.date(r.get("updated_at"));
            long days = last == null ? 0 : ChronoUnit.DAYS.between(last, today);
            if (days < idle) continue;
            String why = "returned".equals(r.get("status")) ? "Returned" + (r.get("return_reason") == null ? "" : ": " + r.get("return_reason")) : "Draft, never submitted";
            t.row(r.get("pr_number"), TorListReports.date(r.get("request_date")), r.get("department_name"), r.get("requester_name"), prType(r.get("pr_type")),
                    r.get("purpose"), money(r.get("total_amount")), why, last, days);
            n++;
        }
        t.total("TOTAL (" + n + " PR)");
        t.note("A PR is counted as disregarded when it was returned to the requester and not resubmitted, or drafted and never submitted, and nothing was done on it for "
                + idle + " day(s) or more.");
        t.sign("Prepared by:", signatories.resolve("supply_officer"), null);
        return t;
    }

    private Map<Long, Set<String>> references(List<Map<String, Object>> prs) {
        Map<Long, Set<String>> out = new HashMap<>();
        if (prs.isEmpty()) return out;
        for (String[] q : new String[][]{{"rfqs", "rfq_number"}, {"biddings", "bidding_number"}, {"ps_orders", "apr_number"}}) {
            for (Map<String, Object> r : jdbc.queryForList("select purchase_request_id, " + q[1] + " as ref from " + q[0]
                    + " where purchase_request_id is not null and " + q[1] + " is not null order by " + q[1])) {
                out.computeIfAbsent(((Number) r.get("purchase_request_id")).longValue(), k -> new LinkedHashSet<>()).add((String) r.get("ref"));
            }
        }
        return out;
    }

    // ───────────────────────── supplies by category ─────────────────────────

    /** The category and every category under it, with its name. */
    private Map.Entry<String, List<Long>> category(Long categoryId) {
        if (categoryId == null) throw ApiException.validation("category_id", "Choose the category of supplies (e.g. IT supplies).");
        List<String> name = jdbc.queryForList("select name from categories where id = ?", String.class, categoryId);
        if (name.isEmpty()) throw ApiException.validation("category_id", "That category does not exist.");
        Map<Long, List<Long>> children = new HashMap<>();
        for (Map<String, Object> c : jdbc.queryForList("select id, parent_id from categories")) {
            if (c.get("parent_id") != null) children.computeIfAbsent(((Number) c.get("parent_id")).longValue(), k -> new ArrayList<>()).add(((Number) c.get("id")).longValue());
        }
        List<Long> all = new ArrayList<>(List.of(categoryId));
        for (int i = 0; i < all.size(); i++) all.addAll(children.getOrDefault(all.get(i), List.of()));
        return Map.entry(name.get(0), all);
    }

    private static String in(List<Long> ids, List<Object> args) {
        args.addAll(ids);
        return String.join(",", ids.stream().map(x -> "?").toList());
    }

    /** Per item of the category: balance at the start, receipts, issues and the balance at the end of the period, in quantity and value. */
    public TabularReport categoryMovements(Period period, Long categoryId, String entity) {
        Map.Entry<String, List<Long>> cat = category(categoryId);
        List<Object> args = new ArrayList<>();
        String cats = in(cat.getValue(), args);
        List<Map<String, Object>> items = jdbc.queryForList("select id, code, name, unit_of_measure, weighted_average_cost from items where category_id in (" + cats
                + ") order by name, id", args.toArray());
        Map<Long, long[]> mv = new LinkedHashMap<>();
        for (Map<String, Object> i : items) mv.put(((Number) i.get("id")).longValue(), new long[3]);
        if (!items.isEmpty()) {
            List<Object> a = new ArrayList<>();
            String ids = in(new ArrayList<>(mv.keySet()), a);
            String to = "";
            if (period.to() != null) {
                to = " and l.created_at < ?";
                a.add(Timestamp.valueOf(period.to().plusDays(1).atStartOfDay()));
            }
            Timestamp from = period.from() == null ? null : Timestamp.valueOf(period.from().atStartOfDay());
            for (Map<String, Object> l : jdbc.queryForList("""
                    select l.item_id, l.quantity, l.previous_quantity, l.new_quantity, l.created_at from inventory_logs l
                    where l.quantity is not null and l.item_id in (""" + ids + ")" + to + " order by l.created_at, l.id", a.toArray())) {
                long[] m = mv.get(((Number) l.get("item_id")).longValue());
                Number before = (Number) l.get("previous_quantity");
                Number after = (Number) l.get("new_quantity");
                int delta = before != null && after != null ? after.intValue() - before.intValue() : ((Number) l.get("quantity")).intValue();
                Timestamp at = (Timestamp) l.get("created_at");
                if (from != null && at.before(from)) {
                    m[0] = after != null ? after.longValue() : m[0] + delta;
                } else if (delta > 0) {
                    m[1] += delta;
                } else {
                    m[2] -= delta;
                }
            }
        }
        TabularReport t = new TabularReport("Receipts and Issuances", "SUMMARY OF RECEIPTS AND ISSUANCES — " + cat.getKey().toUpperCase(Locale.ROOT)).entity(entity)
                .subtitle(period.label())
                .col("Stock No.", Kind.TEXT, 14).col("Item", Kind.TEXT, 30).col("Unit", Kind.TEXT, 8).col("Unit Cost", Kind.MONEY, 11)
                .col("Beginning Qty", Kind.INT, 10).col("Received Qty", Kind.INT, 10).col("Received Value", Kind.MONEY, 13)
                .col("Issued Qty", Kind.INT, 10).col("Issued Value", Kind.MONEY, 13).col("Ending Qty", Kind.INT, 10).col("Ending Value", Kind.MONEY, 13);
        for (Map<String, Object> i : items) {
            long[] m = mv.get(((Number) i.get("id")).longValue());
            BigDecimal cost = money(i.get("weighted_average_cost"));
            long end = m[0] + m[1] - m[2];
            t.row(i.get("code"), i.get("name"), i.get("unit_of_measure"), cost, m[0], m[1], value(cost, m[1]), m[2], value(cost, m[2]), end, value(cost, end));
        }
        t.total("TOTAL (" + items.size() + " item(s))");
        t.note("Quantities are from the stock cards. Values are at each item's current weighted average cost; the category includes its sub-categories.");
        t.sign("Prepared by:", signatories.resolve("supply_officer"), null);
        return t;
    }

    /** Supplies of the category issued on RIS in the period, month by month, with the office that received them. */
    public TabularReport categoryIssuances(Period period, Long categoryId, String entity) {
        Map.Entry<String, List<Long>> cat = category(categoryId);
        List<Object> args = new ArrayList<>();
        String cats = in(cat.getValue(), args);
        String when = period.on("coalesce(r.ris_date, r.request_date)", args);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select coalesce(r.ris_date, r.request_date) as issued_on, r.ris_number, r.request_number, d.name as department_name, i.code, i.name,
                       i.unit_of_measure, ri.approved_quantity, coalesce(ri.unit_cost, i.weighted_average_cost) as unit_cost
                from requests r
                left join departments d on d.id = r.department_id
                join request_items ri on ri.request_id = r.id
                join items i on i.id = ri.item_id
                where r.status in ('approved', 'fulfilled', 'partially_fulfilled') and ri.approved_quantity > 0
                  and i.category_id in (""" + cats + ")" + when + " order by coalesce(r.ris_date, r.request_date), r.id, ri.id", args.toArray());
        TabularReport t = new TabularReport("Monthly Issuances", "MONTHLY ISSUANCES REPORT — " + cat.getKey().toUpperCase(Locale.ROOT)).entity(entity)
                .subtitle(period.label())
                .col("Date", Kind.DATE, 11).col("RIS No.", Kind.TEXT, 16).col("Office", Kind.TEXT, 22).col("Stock No.", Kind.TEXT, 14)
                .col("Item", Kind.TEXT, 30).col("Unit", Kind.TEXT, 8).col("Qty Issued", Kind.INT, 9).col("Unit Cost", Kind.MONEY, 11).col("Amount", Kind.MONEY, 13);
        YearMonth month = null;
        for (Map<String, Object> r : rows) {
            LocalDate d = TorListReports.date(r.get("issued_on"));
            YearMonth m = d == null ? null : YearMonth.from(d);
            if (m != null && !m.equals(month)) {
                if (month != null) t.subtotal("Subtotal, " + month.format(MONTH));
                t.group(m.format(MONTH));
                month = m;
            }
            int qty = ((Number) r.get("approved_quantity")).intValue();
            BigDecimal cost = money(r.get("unit_cost"));
            t.row(d, r.get("ris_number") != null ? r.get("ris_number") : r.get("request_number"), r.get("department_name"), r.get("code"), r.get("name"),
                    r.get("unit_of_measure"), qty, cost, value(cost, qty));
        }
        if (month != null) t.subtotal("Subtotal, " + month.format(MONTH));
        t.total("TOTAL (" + rows.size() + " line(s))");
        t.sign("Prepared by:", signatories.resolve("supply_officer"), null);
        return t;
    }

    // ───────────────────────── NGAS accounts ─────────────────────────

    /**
     * Items and property summarised by the government accounting account their category is booked to
     * (Settings → Categories: account code and title): supplies on hand and their value, and
     * property in service at cost and book value.
     */
    public TabularReport ngasItems(String entity) {
        List<Map<String, Object>> stock = jdbc.queryForList("""
                select c.account_code, c.account_title, c.name as category, count(i.id) as items, coalesce(sum(i.current_stock), 0) as on_hand,
                       coalesce(sum(i.current_stock * i.weighted_average_cost), 0) as stock_value
                from categories c left join items i on i.category_id = c.id
                group by c.account_code, c.account_title, c.name order by c.account_code, c.name""");
        Map<String, BigDecimal[]> assets = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("""
                select c.name as category, count(p.id) as n, coalesce(sum(p.acquisition_cost), 0) as cost, coalesce(sum(p.current_book_value), 0) as book
                from properties p join items i on i.id = p.item_id join categories c on c.id = i.category_id
                where p.status not in ('disposed') group by c.name""")) {
            assets.put((String) r.get("category"), new BigDecimal[]{new BigDecimal(r.get("n").toString()), money(r.get("cost")), money(r.get("book"))});
        }
        TabularReport t = new TabularReport("NGAS Items", "SUMMARY REPORT ON NGAS ITEMS").entity(entity).subtitle("As at " + LocalDate.now(Times.ZONE).format(DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH)))
                .col("Account Code", Kind.TEXT, 13).col("Account Title", Kind.TEXT, 28).col("Category", Kind.TEXT, 24).col("Items", Kind.INT, 7)
                .col("Qty on Hand", Kind.INT, 10).col("Inventory Value", Kind.MONEY, 14).col("Property Units", Kind.INT, 9)
                .col("Property at Cost", Kind.MONEY, 14).col("Book Value", Kind.MONEY, 14);
        String account = "\u0000";
        int uncoded = 0;
        for (Map<String, Object> r : stock) {
            String code = (String) r.get("account_code");
            if (code == null) uncoded++;
            String key = code == null ? "" : code;
            if (!key.equals(account)) {
                if (!"\u0000".equals(account)) t.subtotal("Subtotal");
                t.group(code == null ? "No account code set" : code + (r.get("account_title") == null ? "" : " — " + r.get("account_title")));
                account = key;
            }
            BigDecimal[] a = assets.getOrDefault((String) r.get("category"), new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO.setScale(2), BigDecimal.ZERO.setScale(2)});
            t.row(code, r.get("account_title"), r.get("category"), r.get("items"), r.get("on_hand"), money(r.get("stock_value")), a[0].intValue(), a[1], a[2]);
        }
        if (!"\u0000".equals(account)) t.subtotal("Subtotal");
        t.total("TOTAL");
        t.note("Accounts follow the Revised Chart of Accounts (UACS object codes) set on each category in Inventory → Categories."
                + (uncoded > 0 ? " " + uncoded + " categor" + (uncoded == 1 ? "y has" : "ies have") + " no account code yet." : ""));
        t.sign("Prepared by:", signatories.resolve("property_officer"), null);
        t.sign("Reviewed by:", signatories.resolve("accountant"), null);
        return t;
    }

    // ───────────────────────── voided PAR / ICS ─────────────────────────

    public TabularReport voidedDocuments(Period period, String entity) {
        List<Object> args = new ArrayList<>();
        String when = period.onTimestamp("v.voided_at", args);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select v.document_type, v.document_number, v.issued_date, v.holder_name, v.asset_count, v.total_amount, v.assets, v.reason, v.voided_at,
                       u.name as voided_by from accountability_voids v left join users u on u.id = v.voided_by
                where 1 = 1""" + when + " order by v.voided_at, v.id", args.toArray());
        TabularReport t = new TabularReport("Voided PAR and ICS", "CANCELLED / VOIDED PAR AND ICS").entity(entity).subtitle(period.label())
                .col("Type", Kind.TEXT, 6).col("Document No.", Kind.TEXT, 18).col("Date Issued", Kind.DATE, 11).col("Accountable Officer", Kind.TEXT, 20)
                .col("Assets", Kind.INT, 7).col("Amount", Kind.MONEY, 13).col("Property Nos.", Kind.TEXT, 24).col("Reason", Kind.TEXT, 28)
                .col("Voided on", Kind.DATE, 11).col("Voided by", Kind.TEXT, 16);
        for (Map<String, Object> r : rows) {
            t.row(r.get("document_type"), r.get("document_number"), TorListReports.date(r.get("issued_date")), r.get("holder_name"), r.get("asset_count"),
                    money(r.get("total_amount")), r.get("assets"), r.get("reason"), TorListReports.date(r.get("voided_at")), r.get("voided_by"));
        }
        t.total("TOTAL (" + rows.size() + " document(s))");
        t.sign("Prepared by:", signatories.resolve("property_officer"), null);
        return t;
    }

    // ───────────────────────── helpers ─────────────────────────

    private static BigDecimal value(BigDecimal cost, long qty) {
        return cost.multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal money(Object v) {
        return v == null ? BigDecimal.ZERO.setScale(2) : new BigDecimal(v.toString()).setScale(2, RoundingMode.HALF_UP);
    }

    private static String label(Object v) {
        if (v == null) return "";
        String s = v.toString().replace('_', ' ');
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    static String prType(Object v) {
        if (v == null) return "";
        return switch (v.toString()) {
            case "goods" -> "Goods";
            case "general_services" -> "General Services";
            case "infrastructure" -> "Infrastructure";
            case "consulting" -> "Consulting";
            default -> v.toString();
        };
    }
}
