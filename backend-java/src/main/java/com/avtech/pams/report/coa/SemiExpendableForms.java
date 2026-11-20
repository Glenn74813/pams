package com.avtech.pams.report.coa;

import com.avtech.pams.common.ApiException;
import com.avtech.pams.common.Times;
import com.avtech.pams.report.coa.Xlsx.Edge;
import com.avtech.pams.report.coa.Xlsx.Line;
import com.avtech.pams.report.coa.Xlsx.V;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The semi-expendable forms of COA Circular 2022-004 that differ from their PPE counterparts: the Receipt of Returned
 * Semi-Expendable Property (Annex A.6), the Report of Lost, Stolen, Damaged or Destroyed Semi-Expendable Property
 * (Annex A.9) and the Inventory and Inspection Report of Unserviceable Semi-Expendable Property (Annex A.10).
 */
@Component
public class SemiExpendableForms {

    private static final String FONT = "Times New Roman";
    private static final DateTimeFormatter MDY = DateTimeFormatter.ofPattern("MM/dd/yyyy");

    private final JdbcTemplate jdbc;
    private final Signatories signatories;

    public SemiExpendableForms(JdbcTemplate jdbc, Signatories signatories) {
        this.jdbc = jdbc;
        this.signatories = signatories;
    }

    // ───────────────────────── Annex A.6 RRSP ─────────────────────────

    public byte[] rrsp(Long returnId, String entityName) {
        List<Map<String, Object>> found = jdbc.queryForList("""
                select r.*, i.name item_name, i.description item_description, p.tag_number, p.serial_number
                from semi_expendable_returns r join items i on i.id = r.item_id left join properties p on p.id = r.property_id
                where r.id = ?""", returnId);
        if (found.isEmpty()) throw ApiException.notFound("Return");
        Map<String, Object> r = found.get(0);

        Xlsx x = new Xlsx("RRSP", FONT, 10);
        x.page().paper(Xlsx.A4).landscape().fitToWidth(1).fitToHeight(0).margins(0.6, 0.6, 0.6, 0.6);
        double[] widths = {30, 9, 21, 22, 30};
        for (int i = 0; i < widths.length; i++) x.width(Xlsx.col(i + 1), widths[i]);
        x.set("E1", "Annex A.6");
        x.style("E1").italic().size(9).right();
        x.merge("A2:E2");
        x.set("A2", "RECEIPT OF RETURNED SEMI-EXPENDABLE PROPERTY");
        x.style("A2").bold().size(13).center();
        x.merge("A3:C4");
        x.set("A3", "Entity Name: " + RpciForm.or(entityName, "______________________________"));
        x.style("A3").bold().valign(V.CENTER);
        x.set("D3", "Date:");
        x.set("E3", date(r.get("return_date")));
        x.set("D4", "RRSP No.:");
        x.set("E4", str(r.get("rrsp_number")));
        x.style("D3:E4").bold();
        x.style("D3:E4").border(Edge.ALL, Line.THIN);
        x.merge("A5:E5");
        x.set("A5", "This is to acknowledge receipt of the returned Semi-expendable Property");
        x.style("A5").bold().center();
        String[] head = {"Item Description", "Quantity", "ICS No.", "End-user", "Remarks"};
        for (int i = 0; i < head.length; i++) x.set(Xlsx.col(i + 1) + "6", head[i]);
        x.style("A6:E6").bold().center().border(Edge.ALL, Line.THIN);
        String desc = str(r.get("item_name")) + (r.get("tag_number") == null ? "" : " (" + r.get("tag_number") + (r.get("serial_number") == null ? "" : ", S/N " + r.get("serial_number")) + ")");
        x.set("A7", desc);
        x.set("B7", ((Number) r.get("quantity")).intValue());
        x.set("C7", str(r.get("ics_number")));
        x.set("D7", str(r.get("end_user")));
        x.set("E7", (Boolean.TRUE.equals(r.get("serviceable")) ? "Serviceable" : "Unserviceable") + (r.get("remarks") == null ? "" : " — " + r.get("remarks")));
        x.style("A7:E7").wrap().valign(V.TOP);
        x.style("B7").center();
        for (int row = 7; row <= 14; row++) x.style("A" + row + ":E" + row).border(Edge.ALL, Line.THIN);
        x.height(7, 30);
        x.style("A1:E21").border(Edge.OUTLINE, Line.MEDIUM);

        x.set("A16", "Returned by:");
        x.set("D16", "Received by:");
        x.set("A18", str(r.get("end_user")).toUpperCase());
        x.style("A18").bold().center().border(Edge.BOTTOM, Line.THIN);
        x.set("A19", "End User");
        x.style("A19").center();
        // The custodian who recorded the return received it: their signature goes on.
        Signatories.Signatory received = user(r.get("received_by"), "Head, Property and/or Supply Division/Unit");
        if (received.image() != null) x.image("D17", received.image(), received.imageExt(), 40, 20, 2);
        x.merge("D18:E18");
        x.set("D18", received.name() == null ? "" : received.name().toUpperCase());
        x.style("D18:E18").bold().center().border(Edge.BOTTOM, Line.THIN);
        x.merge("D19:E19");
        x.set("D19", "Head, Property and/or Supply Division/Unit");
        x.style("D19").center();
        x.height(17, 34);
        x.set("A20", "Date: ____________________");
        x.merge("D20:E20");
        x.set("D20", "Date: " + date(r.get("return_date")));
        x.style("A20:E20").center();
        x.page().printArea("A1:E21");
        return x.bytes();
    }

    // ───────────────────────── Annex A.9 RLSDDSP ─────────────────────────

    /** One request-issued ICS line ({@code issueId}) or one tagged asset ({@code propertyId}). */
    public byte[] rlsddsp(Long issueId, Long propertyId, String status, String circumstances, String entityName, String fundCluster,
                          String department, String number, LocalDate reportDate, Boolean policeNotified, String policeStation, LocalDate policeDate) {
        Map<String, Object> src;
        if (issueId != null) {
            List<Map<String, Object>> f = jdbc.queryForList("""
                    select s.ics_number, s.ics_date, s.issued_date, s.quantity - s.quantity_returned qty, coalesce(s.unit_cost, i.weighted_average_cost) unit_cost,
                           i.code property_no, i.name, i.description, coalesce(s.custodian_name, u.name) officer, d.name department
                    from semi_expendable_issues s join items i on i.id = s.item_id left join users u on u.id = s.issued_to
                    left join departments d on d.id = s.department_id where s.id = ?""", issueId);
            if (f.isEmpty()) throw ApiException.notFound("Accountability record");
            src = f.get(0);
        } else {
            List<Map<String, Object>> f = jdbc.queryForList("""
                    select p.accountability_number ics_number, p.assigned_date ics_date, 1 qty, coalesce(p.acquisition_cost, i.weighted_average_cost) unit_cost,
                           p.tag_number property_no, i.name, p.serial_number description, u.name officer, d.name department
                    from properties p join items i on i.id = p.item_id left join users u on u.id = p.assigned_to
                    left join departments d on d.id = u.department_id where p.id = ?""", propertyId);
            if (f.isEmpty()) throw ApiException.notFound("Property");
            src = f.get(0);
        }

        Xlsx x = new Xlsx("RLSDDSP", FONT, 10);
        x.page().paper(Xlsx.A4).portrait().fitToWidth(1).fitToHeight(0).margins(0.7, 0.6, 0.6, 0.7);
        double[] widths = {16, 14, 22, 12, 14, 18};
        for (int i = 0; i < widths.length; i++) x.width(Xlsx.col(i + 1), widths[i]);
        x.set("F1", "Annex A.9");
        x.style("F1").italic().size(9).right();
        x.merge("A3:F3");
        x.set("A3", "REPORT OF LOST, STOLEN, DAMAGED OR DESTROYED SEMI-EXPENDABLE PROPERTY");
        x.style("A3").bold().size(12).center().wrap();
        x.height(3, 32);
        x.merge("A5:D5");
        x.set("A5", "Entity Name : " + RpciForm.or(entityName, "__________________________"));
        x.merge("E5:F5");
        x.set("E5", "Fund Cluster: " + RpciForm.or(fundCluster, "____________"));
        x.style("A5:F5").bold();

        String officer = str(src.get("officer"));
        String[][] left = {
                {"Department/Office : ", RpciForm.or(department, str(src.get("department")))},
                {"Accountable Officer : ", officer},
                {"Designation : ", ""},
        };
        String[][] right = {
                {"RLSDDSP No. : ", RpciForm.or(number, "____________")},
                {"RLSDDSP Date : ", (reportDate == null ? LocalDate.now(Times.ZONE) : reportDate).format(MDY)},
                {"ICS No. : ", str(src.get("ics_number"))},
                {"ICS Date : ", date(src.get("ics_date") != null ? src.get("ics_date") : src.get("issued_date"))},
        };
        for (int i = 0; i < 4; i++) {
            int row = 6 + i;
            if (i < left.length) {
                x.merge("A" + row + ":D" + row);
                x.set("A" + row, left[i][0] + left[i][1]);
            }
            x.merge("E" + row + ":F" + row);
            x.set("E" + row, right[i][0] + right[i][1]);
        }
        x.merge("A9:D9");
        x.set("A9", "Police Notified :  [" + (Boolean.TRUE.equals(policeNotified) ? "✓" : " ") + "] Yes   [" + (Boolean.FALSE.equals(policeNotified) ? "✓" : " ")
                + "] No     Police Station : " + RpciForm.or(policeStation, "______________") + "   Date : "
                + (policeDate == null ? "__________" : policeDate.format(MDY)));
        x.style("A6:D9").border(Edge.OUTLINE, Line.THIN);
        x.style("E6:F9").border(Edge.OUTLINE, Line.THIN);

        x.merge("A11:F11");
        x.set("A11", "Status of Semi-expendable Property : (check applicable box)");
        x.merge("A12:F12");
        x.set("A12", box("lost", status) + " Lost     " + box("stolen", status) + " Stolen     " + box("damaged", status) + " Damaged     "
                + box("destroyed", status) + " Destroyed");
        x.style("A12").center();
        x.style("A11:F12").border(Edge.OUTLINE, Line.THIN);

        x.set("A14", "Property No.");
        x.merge("B14:E14");
        x.set("B14", "Description");
        x.set("F14", "Acquisition Cost");
        x.style("A14:F14").bold().center().border(Edge.ALL, Line.THIN);
        int qty = src.get("qty") instanceof Number n ? n.intValue() : 1;
        BigDecimal cost = src.get("unit_cost") instanceof BigDecimal b ? b : BigDecimal.ZERO;
        x.set("A15", str(src.get("property_no")));
        x.merge("B15:E15");
        x.set("B15", str(src.get("name")) + (src.get("description") == null ? "" : " — " + src.get("description")) + (qty > 1 ? " (" + qty + " units)" : ""));
        x.style("B15").wrap();
        x.set("F15", cost.multiply(BigDecimal.valueOf(Math.max(1, qty))).setScale(2, RoundingMode.HALF_UP).doubleValue());
        x.style("F15").numberFormat("#,##0.00");
        for (int row = 15; row <= 19; row++) {
            if (row > 15) x.merge("B" + row + ":E" + row);
            x.style("A" + row + ":F" + row).border(Edge.ALL, Line.THIN);
        }

        x.merge("A21:F21");
        x.set("A21", "Circumstances:");
        x.style("A21").bold();
        x.merge("A22:F25");
        x.set("A22", circumstances);
        x.style("A22").wrap().valign(V.TOP);
        x.style("A21:F25").border(Edge.OUTLINE, Line.THIN);

        x.merge("A27:C28");
        x.set("A27", "I hereby certify that the item/s and circumstances stated above are true and correct.");
        x.style("A27").wrap().valign(V.TOP);
        x.merge("D27:F27");
        x.set("D27", "Noted by:");
        x.merge("A30:C30");
        x.set("A30", officer.toUpperCase());
        x.style("A30:C30").bold().center().border(Edge.BOTTOM, Line.THIN);
        x.merge("A31:C31");
        x.set("A31", "Signature over Printed Name of the Accountable Officer");
        x.style("A31").size(9).center();
        x.merge("D30:F30");
        x.style("D30:F30").border(Edge.BOTTOM, Line.THIN);
        x.merge("D31:F31");
        x.set("D31", "Signature over Printed Name of the Immediate Supervisor");
        x.style("D31").size(9).center();
        x.merge("A33:C33");
        x.set("A33", "Date: ________________");
        x.merge("D33:F33");
        x.set("D33", "Date: ________________");
        x.style("A33:F33").center();
        x.set("A35", "Government Issued ID : ____________________");
        x.set("A36", "ID No. : ____________________");
        x.set("A37", "Date Issued : ____________________");
        x.style("A27:C37").border(Edge.OUTLINE, Line.THIN);
        x.style("D27:F37").border(Edge.OUTLINE, Line.THIN);

        x.merge("A39:F40");
        x.set("A39", "SUBSCRIBED AND SWORN to before me this _____ day of _____________, affiant exhibiting the above government issued identification card.");
        x.style("A39").wrap().valign(V.TOP);
        x.style("A39").bold();
        x.set("A42", "Doc. No. ________");
        x.set("A43", "Page No. ________");
        x.set("A44", "Book No. ________");
        x.set("A45", "Series of ________");
        x.merge("D43:F43");
        x.style("D43:F43").border(Edge.BOTTOM, Line.THIN);
        x.merge("D44:F44");
        x.set("D44", "Notary Public");
        x.style("D44").center();
        x.style("A39:F46").border(Edge.OUTLINE, Line.THIN);
        x.page().printArea("A1:F46");
        return x.bytes();
    }

    // ───────────────────────── Annex A.10 IIRUSP ─────────────────────────

    /**
     * Unserviceable semi-expendable property returned in the period (from the RRSPs), and tagged semi-expendable assets
     * disposed of in it, with the mode of disposal and the sale proceeds once the disposal is completed.
     */
    public byte[] iirusp(LocalDate from, LocalDate to, String entityName, String fundCluster, String officer, String designation, String station) {
        List<Map<String, Object>> rows = new ArrayList<>();
        Set<Long> withReturn = new HashSet<>();
        for (Map<String, Object> r : jdbc.queryForList("""
                select r.rrsp_number, r.return_date, r.quantity, r.ics_number, r.end_user, r.property_id, i.code, i.name,
                       coalesce(p.acquisition_cost, s.unit_cost, i.weighted_average_cost) unit_cost, coalesce(p.acquisition_date, s.issued_date) acquired,
                       p.tag_number, d.disposal_type, d.status disposal_status, d.proceeds
                from semi_expendable_returns r join items i on i.id = r.item_id
                left join semi_expendable_issues s on s.id = r.issue_id left join properties p on p.id = r.property_id
                left join disposal_requests d on d.property_id = r.property_id and d.deleted_at is null and d.status = 'completed'
                where r.serviceable = ? and r.return_date between ? and ? order by r.return_date, r.id""", false, Date.valueOf(from), Date.valueOf(to))) {
            if (r.get("property_id") instanceof Number n) withReturn.add(n.longValue());
            rows.add(r);
        }
        for (Map<String, Object> d : jdbc.queryForList("""
                select d.disposal_date return_date, 1 quantity, p.accountability_number ics_number, null end_user, p.id property_id, i.code, i.name,
                       coalesce(p.acquisition_cost, i.weighted_average_cost) unit_cost, p.acquisition_date acquired, p.tag_number,
                       d.disposal_type, d.status disposal_status, d.proceeds, d.disposal_number rrsp_number
                from disposal_requests d join properties p on p.id = d.property_id join items i on i.id = p.item_id
                where d.deleted_at is null and d.status = 'completed' and i.is_semi_expandable = ? and d.disposal_date between ? and ?
                order by d.disposal_date, d.id""", true, Date.valueOf(from), Date.valueOf(to))) {
            if (!withReturn.contains(((Number) d.get("property_id")).longValue())) rows.add(d);
        }

        Xlsx x = new Xlsx("IIRUSP", FONT, 9);
        x.page().paper(Xlsx.LEGAL).landscape().fitToWidth(1).fitToHeight(0).margins(0.5, 0.4, 0.5, 0.4);
        double[] widths = {10, 26, 18, 6, 11, 12, 12, 12, 26, 10, 10, 11, 11, 10, 11, 10, 10};
        for (int i = 0; i < widths.length; i++) x.width(Xlsx.col(i + 1), widths[i]);
        String last = "Q";
        x.set(last + "1", "Annex A.10");
        x.style(last + "1").italic().right();
        x.merge("A2:" + last + "2");
        x.set("A2", "INVENTORY AND INSPECTION REPORT OF UNSERVICEABLE SEMI-EXPENDABLE PROPERTY");
        x.style("A2").bold().size(12).center();
        x.merge("A3:" + last + "3");
        x.set("A3", "As at " + (from.equals(to) ? to.format(MDY) : from.format(MDY) + " to " + to.format(MDY)));
        x.style("A3").center();
        x.merge("A5:F5");
        x.set("A5", "Entity Name: " + RpciForm.or(entityName, "______________________________"));
        x.merge("N5:" + last + "5");
        x.set("N5", "Fund Cluster : " + RpciForm.or(fundCluster, "____________"));
        x.style("A5:" + last + "5").bold();
        x.merge("A6:C6");
        x.set("A6", RpciForm.or(officer, ""));
        x.merge("E6:G6");
        x.set("E6", RpciForm.or(designation, ""));
        x.merge("I6:K6");
        x.set("I6", RpciForm.or(station, ""));
        x.style("A6:K6").bold().center();
        x.style("A6:C6").border(Edge.BOTTOM, Line.THIN);
        x.style("E6:G6").border(Edge.BOTTOM, Line.THIN);
        x.style("I6:K6").border(Edge.BOTTOM, Line.THIN);
        x.merge("A7:C7");
        x.set("A7", "(Name of Accountable Officer)");
        x.merge("E7:G7");
        x.set("E7", "(Designation)");
        x.merge("I7:K7");
        x.set("I7", "(Station)");
        x.style("A7:K7").italic().size(8).center();

        x.merge("A9:I9");
        x.set("A9", "INVENTORY");
        x.merge("J9:" + last + "9");
        x.set("J9", "INSPECTION and DISPOSAL");
        x.merge("J10:N10");
        x.set("J10", "DISPOSAL");
        x.merge("O10:O11");
        x.set("O10", "Appraised Value");
        x.merge("P10:Q10");
        x.set("P10", "RECORD OF SALES");
        String[] inv = {"Date Acquired", "Particulars/ Articles", "Semi-expendable Property No.", "Qty", "Unit Cost", "Total Cost",
                "Accumulated Impairment Losses", "Carrying Amount", "Remarks"};
        for (int i = 0; i < inv.length; i++) {
            x.merge(Xlsx.col(i + 1) + "10:" + Xlsx.col(i + 1) + "11");
            x.set(Xlsx.col(i + 1) + "10", inv[i]);
        }
        String[] disp = {"Sale", "Transfer", "Destruction", "Others (Specify)", "Total"};
        for (int i = 0; i < disp.length; i++) x.set(Xlsx.col(10 + i) + "11", disp[i]);
        x.set("P11", "OR No.");
        x.set("Q11", "Amount");
        int[] numbers = {1, 2, 3, 4, 5, 6, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18};
        for (int i = 0; i < numbers.length; i++) x.set(Xlsx.col(i + 1) + "12", "(" + numbers[i] + ")");
        x.style("A9:" + last + "12").bold().center().wrap().vcenter().border(Edge.ALL, Line.THIN);
        x.style("A12:" + last + "12").size(7);
        x.height(10, 24);
        x.height(11, 36);

        int row = 13;
        for (Map<String, Object> r : rows) {
            int qty = ((Number) r.get("quantity")).intValue();
            BigDecimal unit = r.get("unit_cost") instanceof BigDecimal b ? b : BigDecimal.ZERO;
            BigDecimal total = unit.multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
            x.set("A" + row, date(r.get("acquired")));
            x.set("B" + row, str(r.get("name")));
            x.set("C" + row, r.get("tag_number") != null ? str(r.get("tag_number")) : str(r.get("code")));
            x.set("D" + row, qty);
            x.set("E" + row, unit.doubleValue());
            x.set("F" + row, total.doubleValue());
            x.set("G" + row, 0d);
            x.set("H" + row, total.doubleValue());
            x.set("I" + row, (r.get("rrsp_number") == null ? "" : r.get("rrsp_number") + " · ") + (r.get("ics_number") == null ? "" : "ICS " + r.get("ics_number")));
            if ("completed".equals(r.get("disposal_status"))) {
                String type = str(r.get("disposal_type"));
                int col = switch (type) {
                    case "sale", "public_auction" -> 10;
                    case "transfer", "donation" -> 11;
                    case "destruction", "condemnation" -> 12;
                    default -> 13;
                };
                x.set(Xlsx.col(col) + row, total.doubleValue());
                x.set("N" + row, total.doubleValue());
                if (r.get("proceeds") instanceof BigDecimal p && p.signum() > 0) x.set("Q" + row, p.doubleValue());
            }
            x.style("A" + row + ":" + last + row).wrap().valign(V.TOP);
            row++;
        }
        int lastData = Math.max(row, 13 + 9);
        for (int r = 13; r < lastData; r++) x.style("A" + r + ":" + last + r).border(Edge.ALL, Line.THIN);
        x.style("E13:H" + lastData).numberFormat("#,##0.00");
        x.style("J13:Q" + lastData).numberFormat("#,##0.00");
        x.style("D13:D" + lastData).center();

        int s = lastData + 1;
        x.merge("A" + s + ":I" + (s + 1));
        x.set("A" + s, "I HEREBY request inspection and disposition, pursuant to Section 79 of P.D. No. 1445, of the property enumerated above.");
        x.style("A" + s).wrap().valign(V.TOP);
        x.merge("J" + s + ":N" + (s + 2));
        x.set("J" + s, "I CERTIFY that I have inspected each and every article enumerated in this report, and that the disposition made thereof was, "
                + "in my judgment, the best for the public interest.");
        x.style("J" + s).wrap().valign(V.TOP);
        x.merge("O" + s + ":Q" + (s + 2));
        x.set("O" + s, "I CERTIFY that I have witnessed the disposition of the articles enumerated on this report this ____ day of _____________, _____.");
        x.style("O" + s).wrap().valign(V.TOP);
        x.set("A" + (s + 3), "Requested by:");
        x.set("E" + (s + 3), "Approved by:");
        Signatories.Signatory head = signatories.resolve("head_of_agency");
        Signatories.Signatory inspector = signatories.resolve("inspector");
        Signatories.Signatory witness = signatories.resolve("coa_representative");
        int n = s + 5;
        x.merge("A" + n + ":C" + n);
        x.set("A" + n, RpciForm.or(officer, "").toUpperCase());
        x.merge("E" + n + ":H" + n);
        x.set("E" + n, head.name() == null ? "" : head.name().toUpperCase());
        x.merge("J" + n + ":N" + n);
        x.set("J" + n, inspector.name() == null ? "" : inspector.name().toUpperCase());
        x.merge("O" + n + ":Q" + n);
        x.set("O" + n, witness.name() == null ? "" : witness.name().toUpperCase());
        x.style("A" + n + ":" + last + n).bold().center();
        for (String[] rg : new String[][]{{"A", "C"}, {"E", "H"}, {"J", "N"}, {"O", "Q"}}) x.style(rg[0] + n + ":" + rg[1] + n).border(Edge.BOTTOM, Line.THIN);
        int c = n + 1;
        x.merge("A" + c + ":C" + c);
        x.set("A" + c, "(Signature over Printed Name of Accountable Officer)");
        x.merge("E" + c + ":H" + c);
        x.set("E" + c, "(Signature over Printed Name of Authorized Official)");
        x.merge("J" + c + ":N" + c);
        x.set("J" + c, "(Signature over Printed Name of Inspection Officer)");
        x.merge("O" + c + ":Q" + c);
        x.set("O" + c, "(Signature over Printed Name of Witness)");
        x.style("A" + c + ":" + last + c).size(8).center();
        x.merge("A" + (c + 1) + ":C" + (c + 1));
        x.set("A" + (c + 1), RpciForm.or(designation, "(Designation of Accountable Officer)"));
        x.style("A" + (c + 1)).size(8).center();
        x.style("A" + s + ":I" + (c + 1)).border(Edge.OUTLINE, Line.THIN);
        x.style("J" + s + ":N" + (c + 1)).border(Edge.OUTLINE, Line.THIN);
        x.style("O" + s + ":Q" + (c + 1)).border(Edge.OUTLINE, Line.THIN);
        x.page().printArea("A1:" + last + (c + 1));
        return x.bytes();
    }

    // ───────────────────────── helpers ─────────────────────────

    private Signatories.Signatory user(Object id, String designation) {
        if (!(id instanceof Number n)) return new Signatories.Signatory(null, designation, null, null);
        return signatories.ofUser(n.longValue(), designation);
    }

    private static String box(String value, String status) {
        return value.equals(status) ? "[✓]" : "[  ]";
    }

    private static String date(Object v) {
        if (v instanceof Date d) return d.toLocalDate().format(MDY);
        if (v instanceof LocalDate d) return d.format(MDY);
        if (v instanceof java.sql.Timestamp t) return t.toLocalDateTime().toLocalDate().format(MDY);
        return "";
    }

    private static String str(Object v) {
        return v == null ? "" : v.toString();
    }
}
