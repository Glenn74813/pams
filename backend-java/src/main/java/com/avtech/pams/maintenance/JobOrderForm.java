package com.avtech.pams.maintenance;

import com.avtech.pams.common.ApiException;
import com.avtech.pams.report.coa.Signatories;
import com.avtech.pams.report.coa.Xlsx;
import com.avtech.pams.report.coa.Xlsx.Edge;
import com.avtech.pams.report.coa.Xlsx.Line;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Job Order for repair or maintenance of an asset (TOR C 23.1-23.3): the asset and its holder, the
 * kind and scope of work, when it is due, and — once done — who did it, when, at what cost, with the
 * requesting, approving and accepting signatures.
 */
@Component
public class JobOrderForm {

    private static final String FONT = "Arial";
    private static final DateTimeFormatter LONG = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH);

    private final JdbcTemplate jdbc;
    private final Signatories signatories;

    public JobOrderForm(JdbcTemplate jdbc, Signatories signatories) {
        this.jdbc = jdbc;
        this.signatories = signatories;
    }

    public byte[] generate(long id, String entityName) {
        List<Map<String, Object>> found = jdbc.queryForList("""
                select m.job_order_number, m.maintenance_type, m.description, m.scheduled_date, m.interval_months, m.status, m.completed_date,
                       m.performed_by, m.cost, m.remarks, p.tag_number, p.serial_number, p.brand, p.accountability_number, i.code as item_code,
                       i.name as item_name, h.name as holder, d.name as department, l.name as location, c.name as created_name
                from property_maintenance m
                join properties p on p.id = m.property_id
                join items i on i.id = p.item_id
                left join users h on h.id = p.assigned_to
                left join departments d on d.id = h.department_id
                left join asset_locations l on l.id = p.location_id
                left join users c on c.id = m.created_by
                where m.id = ?""", id);
        if (found.isEmpty()) throw ApiException.notFound("Maintenance");
        Map<String, Object> m = found.get(0);

        Xlsx x = new Xlsx("Job Order");
        x.defaultFont(FONT, 10);
        x.page().portrait().paper(Xlsx.A4).fitToWidth(1).fitToHeight(1).margins(0.6, 0.6, 0.6, 0.6);
        String[] widths = {"A:18", "B:22", "C:18", "D:22"};
        for (String w : widths) x.width(w.split(":")[0], Double.parseDouble(w.split(":")[1]));

        x.merge("A1:D1");
        x.set("A1", or(entityName, "______________________________"));
        x.style("A1").bold().size(12).center();
        x.merge("A3:D3");
        x.set("A3", "JOB ORDER");
        x.style("A3").bold().size(14).center();
        x.merge("A4:D4");
        x.set("A4", "Repair / Maintenance of Property");
        x.style("A4").italic().center();

        int r = 6;
        r = pair(x, r, "Job Order No.:", str(m.get("job_order_number")), "Date:", date(m.get("scheduled_date")));
        r = pair(x, r, "Type of Work:", label((String) m.get("maintenance_type")), "Status:", label((String) m.get("status")));
        r++;
        x.merge("A" + r + ":D" + r);
        x.set("A" + r, "PROPERTY");
        x.style("A" + r + ":D" + r).bold().center().border(Edge.ALL, Line.THIN);
        r++;
        int box = r;
        r = pair(x, r, "Property No.:", str(m.get("tag_number")), "Stock No.:", str(m.get("item_code")));
        r = pair(x, r, "Description:", str(m.get("item_name")) + (m.get("brand") == null ? "" : " (" + m.get("brand") + ")"), "Serial No.:", str(m.get("serial_number")));
        r = pair(x, r, "Accountable Officer:", str(m.get("holder")), "PAR / ICS No.:", str(m.get("accountability_number")));
        r = pair(x, r, "Office:", str(m.get("department")), "Location:", str(m.get("location")));
        x.style("A" + box + ":D" + (r - 1)).border(Edge.ALL, Line.THIN);
        r++;

        x.merge("A" + r + ":D" + r);
        x.set("A" + r, "SCOPE / DESCRIPTION OF WORK");
        x.style("A" + r + ":D" + r).bold().center().border(Edge.ALL, Line.THIN);
        r++;
        x.merge("A" + r + ":D" + (r + 3));
        String scope = str(m.get("description"));
        if (m.get("interval_months") != null) scope += "\n(Repeats every " + m.get("interval_months") + " month(s).)";
        if (m.get("remarks") != null) scope += "\nRemarks: " + m.get("remarks");
        x.set("A" + r, scope);
        x.style("A" + r + ":D" + (r + 3)).wrap().valign(Xlsx.V.TOP).border(Edge.OUTLINE, Line.THIN);
        r += 5;

        x.merge("A" + r + ":D" + r);
        x.set("A" + r, "WORK DONE");
        x.style("A" + r + ":D" + r).bold().center().border(Edge.ALL, Line.THIN);
        r++;
        int done = r;
        r = pair(x, r, "Performed by:", str(m.get("performed_by")), "Date Completed:", date(m.get("completed_date")));
        Object cost = m.get("cost");
        r = pair(x, r, "Cost (₱):", cost instanceof BigDecimal b ? String.format(Locale.ENGLISH, "%,.2f", b) : "", "", "");
        x.style("A" + done + ":D" + (r - 1)).border(Edge.ALL, Line.THIN);
        r += 2;

        Signatories.Signatory property = signatories.resolve("property_officer");
        Signatories.Signatory head = signatories.resolve("head_of_agency");
        x.set("A" + r, "Requested by:");
        x.set("C" + r, "Approved by:");
        r += 3;
        sign(x, r, "A", "B", (String) m.get("created_name"), or(property.designation(), "Property Officer"));
        sign(x, r, "C", "D", head.name(), or(head.designation(), "Head of Agency"));
        r += 3;
        x.set("A" + r, "Work accepted by (accountable officer):");
        r += 3;
        sign(x, r, "A", "B", (String) m.get("holder"), "Signature over Printed Name / Date");
        return x.bytes();
    }

    private static int pair(Xlsx x, int r, String l1, String v1, String l2, String v2) {
        x.set("A" + r, l1);
        x.style("A" + r).bold();
        x.set("B" + r, v1);
        x.set("C" + r, l2);
        x.style("C" + r).bold();
        x.set("D" + r, v2);
        x.style("A" + r + ":D" + r).wrap().vcenter();
        return r + 1;
    }

    private static void sign(Xlsx x, int r, String from, String to, String name, String designation) {
        x.merge(from + r + ":" + to + r);
        x.set(from + r, or(name, "______________________________"));
        x.style(from + r + ":" + to + r).bold().center().border(Edge.BOTTOM, Line.THIN);
        x.merge(from + (r + 1) + ":" + to + (r + 1));
        x.set(from + (r + 1), designation);
        x.style(from + (r + 1)).italic().center();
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

    private static String label(String v) {
        if (v == null || v.isEmpty()) return "";
        String s = v.replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
