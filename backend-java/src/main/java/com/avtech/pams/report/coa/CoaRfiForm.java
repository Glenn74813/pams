package com.avtech.pams.report.coa;

import com.avtech.pams.common.ApiException;
import com.avtech.pams.common.Times;
import com.avtech.pams.report.coa.Xlsx.Edge;
import com.avtech.pams.report.coa.Xlsx.Line;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Request for Inspection (COA-RFI): the agency's request to the COA Audit Team for the technical
 * inspection of a delivery (COA Circular 2009-001: deliveries under contracts and purchase orders are
 * reported to the auditor for inspection). Built from the delivery's IAR: the PO, supplier, invoice,
 * date and place of delivery, and the items delivered, with a COA acknowledgment block.
 */
@Component
public class CoaRfiForm {

    private static final String FONT = "Times New Roman";
    private static final DateTimeFormatter LONG = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH);

    private final JdbcTemplate jdbc;
    private final Signatories signatories;

    public CoaRfiForm(JdbcTemplate jdbc, Signatories signatories) {
        this.jdbc = jdbc;
        this.signatories = signatories;
    }

    public byte[] generate(long iarId, String entityName, String place) {
        List<Map<String, Object>> found = jdbc.queryForList("""
                select r.iar_number, r.delivery_date, r.inspection_date, r.invoice_number, r.invoice_date, po.po_number, po.order_date, po.total_amount,
                       s.name as supplier_name, s.address as supplier_address, c.contract_number
                from inspection_acceptance_reports r
                join purchase_orders po on po.id = r.purchase_order_id
                join suppliers s on s.id = po.supplier_id
                left join contracts c on c.purchase_order_id = po.id and c.deleted_at is null
                where r.id = ?""", iarId);
        if (found.isEmpty()) throw ApiException.notFound("Inspection report");
        Map<String, Object> d = found.get(0);
        List<Map<String, Object>> lines = jdbc.queryForList("""
                select l.description, l.unit, l.quantity_received, poi.unit_cost
                from iar_items l left join purchase_order_items poi on poi.id = l.purchase_order_item_id
                where l.inspection_acceptance_report_id = ? order by l.id""", iarId);

        Xlsx x = new Xlsx("COA RFI");
        x.defaultFont(FONT, 11);
        x.page().portrait().paper(Xlsx.A4).fitToWidth(1).fitToHeight(0).margins(0.75, 0.6, 0.75, 0.6);
        String[] widths = {"A:6", "B:40", "C:10", "D:10", "E:15", "F:16"};
        for (String w : widths) x.width(w.split(":")[0], Double.parseDouble(w.split(":")[1]));

        x.merge("A1:F1");
        x.set("A1", or(entityName, "______________________________"));
        x.style("A1").bold().size(13).center();
        x.merge("A3:F3");
        x.set("A3", "REQUEST FOR INSPECTION");
        x.style("A3").bold().size(14).center();
        x.merge("A4:F4");
        x.set("A4", "(COA - RFI)");
        x.style("A4").italic().center();
        x.merge("D6:F6");
        x.set("D6", "Date: " + LocalDate.now(Times.ZONE).format(LONG));
        x.style("D6").right();

        Signatories.Signatory coa = signatories.resolve("coa_representative");
        x.set("A8", "To:");
        x.merge("B8:F8");
        x.set("B8", or(coa.name(), "______________________________"));
        x.style("B8").bold();
        x.merge("B9:F9");
        x.set("B9", "Audit Team Leader / State Auditor, Commission on Audit");
        x.merge("A11:F12");
        x.set("A11", "We respectfully request the inspection of the following delivery, made under the purchase order"
                + (d.get("contract_number") == null ? "" : " / contract") + " below, before it is accepted and paid:");
        x.style("A11").wrap().valign(Xlsx.V.TOP);
        x.height(11, 18);
        x.height(12, 18);

        int r = 14;
        r = field(x, r, "Supplier:", str(d.get("supplier_name")) + (d.get("supplier_address") == null ? "" : ", " + d.get("supplier_address")));
        r = field(x, r, "PO No. / Date:", str(d.get("po_number")) + " / " + date(d.get("order_date"))
                + (d.get("contract_number") == null ? "" : "   Contract No.: " + d.get("contract_number")));
        r = field(x, r, "Amount of PO:", d.get("total_amount") instanceof BigDecimal b ? "₱" + String.format(Locale.ENGLISH, "%,.2f", b) : "");
        r = field(x, r, "Invoice No. / Date:", d.get("invoice_number") == null ? "____________________" : d.get("invoice_number") + " / " + date(d.get("invoice_date")));
        r = field(x, r, "Date Delivered:", date(d.get("delivery_date")));
        r = field(x, r, "Place of Delivery:", or(place, "____________________________________"));
        r = field(x, r, "IAR No.:", str(d.get("iar_number")));
        r++;

        String[] heads = {"No.", "Description", "Unit", "Quantity", "Unit Cost", "Amount"};
        for (int i = 0; i < heads.length; i++) x.set(Xlsx.col(i + 1) + r, heads[i]);
        x.style("A" + r + ":F" + r).bold().center().vcenter().border(Edge.ALL, Line.THIN);
        int first = ++r;
        BigDecimal total = BigDecimal.ZERO;
        int n = 1;
        for (Map<String, Object> l : lines) {
            BigDecimal cost = l.get("unit_cost") == null ? BigDecimal.ZERO : new BigDecimal(l.get("unit_cost").toString());
            int qty = ((Number) l.get("quantity_received")).intValue();
            BigDecimal amount = cost.multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
            total = total.add(amount);
            x.set("A" + r, n++);
            x.set("B" + r, l.get("description"));
            x.set("C" + r, l.get("unit"));
            x.set("D" + r, qty);
            x.set("E" + r, cost.setScale(2, RoundingMode.HALF_UP));
            x.set("F" + r, amount);
            r++;
        }
        x.style("A" + first + ":F" + Math.max(first, r - 1)).border(Edge.ALL, Line.THIN).wrap().vcenter();
        x.style("A" + first + ":A" + Math.max(first, r - 1)).center();
        x.style("E" + first + ":F" + r).numberFormat("#,##0.00");
        x.merge("A" + r + ":E" + r);
        x.set("A" + r, "TOTAL");
        x.set("F" + r, total);
        x.style("A" + r + ":F" + r).bold().border(Edge.ALL, Line.THIN);
        x.style("A" + r).right();

        int s = r + 2;
        Signatories.Signatory supply = signatories.resolve("supply_officer");
        Signatories.Signatory head = signatories.resolve("head_of_agency");
        x.set("A" + s, "Requested by:");
        x.set("E" + s, "Noted by:");
        x.merge("A" + (s + 3) + ":C" + (s + 3));
        x.set("A" + (s + 3), or(supply.name(), "______________________________"));
        x.style("A" + (s + 3) + ":C" + (s + 3)).bold().center().border(Edge.BOTTOM, Line.THIN);
        x.merge("A" + (s + 4) + ":C" + (s + 4));
        x.set("A" + (s + 4), or(supply.designation(), "Supply Officer"));
        x.style("A" + (s + 4)).italic().center();
        x.merge("E" + (s + 3) + ":F" + (s + 3));
        x.set("E" + (s + 3), or(head.name(), "______________________________"));
        x.style("E" + (s + 3) + ":F" + (s + 3)).bold().center().border(Edge.BOTTOM, Line.THIN);
        x.merge("E" + (s + 4) + ":F" + (s + 4));
        x.set("E" + (s + 4), or(head.designation(), "Head of Agency"));
        x.style("E" + (s + 4)).italic().center();

        int c = s + 7;
        x.merge("A" + c + ":F" + c);
        x.set("A" + c, "RECEIVED BY COA");
        x.style("A" + c).bold().center();
        x.merge("A" + (c + 2) + ":C" + (c + 2));
        x.set("A" + (c + 2), "Signature over Printed Name: ____________________");
        x.merge("D" + (c + 2) + ":F" + (c + 2));
        x.set("D" + (c + 2), "Date / Time Received: ______________");
        x.merge("A" + (c + 4) + ":F" + (c + 4));
        x.set("A" + (c + 4), "Schedule of Inspection: ____________________   Inspector Assigned: ____________________");
        x.style("A" + c + ":F" + (c + 5)).border(Edge.OUTLINE, Line.MEDIUM);
        return x.bytes();
    }

    private static int field(Xlsx x, int r, String label, String value) {
        x.merge("A" + r + ":F" + r);
        x.set("A" + r, label + "  " + value);
        return r + 1;
    }

    private static String or(String v, String fallback) {
        return v == null || v.isBlank() ? fallback : v;
    }

    private static String str(Object v) {
        return v == null ? "" : v.toString();
    }

    private static String date(Object v) {
        return v instanceof Date d ? d.toLocalDate().format(LONG) : "";
    }
}
