package com.avtech.pams.rfq;

import com.avtech.pams.audit.AuditService;
import com.avtech.pams.auth.CurrentUser;
import com.avtech.pams.common.ApiException;
import com.avtech.pams.common.Times;
import com.avtech.pams.mail.EmailOutbox;
import com.avtech.pams.mail.MailSettings;
import com.avtech.pams.report.coa.XlsxPdf;
import com.avtech.pams.report.outgoing.RfqForms;
import com.avtech.pams.setting.SettingService;
import com.avtech.pams.supplier.Supplier;
import com.avtech.pams.supplier.SupplierRepository;
import com.avtech.pams.user.User;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Emails an issued RFQ to suppliers in the register, with the RFQ form attached as a PDF, at the
 * address kept in the supplier module (TPB TOR B 3.7). Each email goes through the outbox, so the
 * RFQ shows who it was sent to and whether it went out.
 */
@RestController
public class RfqMailController {

    private static final String TYPE = "App\\Models\\Rfq";
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("MMMM d, yyyy, h:mm a", Locale.ENGLISH);

    private final RfqRepository rfqs;
    private final SupplierRepository suppliers;
    private final RfqForms forms;
    private final EmailOutbox outbox;
    private final MailSettings mail;
    private final SettingService settings;
    private final AuditService audit;
    private final CurrentUser current;
    private final JdbcTemplate jdbc;

    public RfqMailController(RfqRepository rfqs, SupplierRepository suppliers, RfqForms forms, EmailOutbox outbox, MailSettings mail,
                             SettingService settings, AuditService audit, CurrentUser current, JdbcTemplate jdbc) {
        this.rfqs = rfqs;
        this.suppliers = suppliers;
        this.forms = forms;
        this.outbox = outbox;
        this.mail = mail;
        this.settings = settings;
        this.audit = audit;
        this.current = current;
        this.jdbc = jdbc;
    }

    public record EmailInput(List<Long> supplierIds, String message) {
    }

    @PostMapping("/api/rfq/{id}/email-suppliers")
    @PreAuthorize("@perm.any('create_rfq')")
    @Transactional
    public Map<String, Object> email(@PathVariable Long id, @RequestBody EmailInput in) {
        Rfq r = rfqs.findById(id).orElseThrow(() -> ApiException.notFound("RFQ"));
        if (!Rfq.ISSUED.equals(r.getStatus())) throw ApiException.of(HttpStatus.CONFLICT, "Only an issued RFQ open for quotations can be emailed to suppliers.");
        if (r.getDeadline() != null && !r.getDeadline().isAfter(Times.now())) {
            throw ApiException.of(HttpStatus.CONFLICT, "The deadline for quotations has passed.");
        }
        if (!mail.ready()) throw ApiException.of(HttpStatus.CONFLICT, "Email is not set up. Turn it on in Settings → Email first.");
        List<Long> ids = in.supplierIds() == null ? List.of() : new ArrayList<>(new LinkedHashSet<>(in.supplierIds()));
        if (ids.isEmpty()) throw ApiException.validation("supplier_ids", "Choose the suppliers to send the RFQ to.");
        if (ids.size() > 50) throw ApiException.validation("supplier_ids", "Send to at most 50 suppliers at a time.");
        String note = in.message() == null || in.message().isBlank() ? null : in.message().trim();
        if (note != null && note.length() > 2000) throw ApiException.validation("message", "Keep the message within 2,000 characters.");
        LocalDate today = LocalDate.now(Times.ZONE);
        List<Supplier> to = new ArrayList<>();
        for (Long sid : ids) {
            Supplier s = suppliers.findById(sid).orElseThrow(() -> ApiException.validation("supplier_ids", "A chosen supplier no longer exists."));
            if (!s.isActive()) throw ApiException.validation("supplier_ids", s.getName() + " is inactive in the supplier register.");
            if (s.activeSanction(today) != null) throw ApiException.validation("supplier_ids", s.getName() + " is blacklisted or suspended and cannot be invited.");
            if (s.getEmail() == null || !s.getEmail().trim().matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
                throw ApiException.validation("supplier_ids", s.getName() + " has no email address in the supplier register.");
            }
            to.add(s);
        }
        byte[] pdf = XlsxPdf.convert(forms.request(id));
        User me = current.user();
        String agency = settings.get("agency_name", "");
        String subject = "Request for Quotation " + r.getRfqNumber() + (r.getTitle() == null ? "" : ": " + r.getTitle());
        for (Supplier s : to) {
            String body = "Dear " + s.getName() + ",\n\n"
                    + (agency.isBlank() ? "We" : agency) + " invite" + (agency.isBlank() ? "" : "s") + " you to submit your quotation for "
                    + (r.getTitle() == null ? "the items" : r.getTitle()) + " under Request for Quotation " + r.getRfqNumber()
                    + " (" + r.getProcurementMethod() + "). The RFQ form is attached.\n\n"
                    + (r.getDeadline() == null ? "" : "Deadline for quotations: " + r.getDeadline().format(WHEN) + ".\n\n")
                    + (note == null ? "" : note + "\n\n")
                    + "Please fill in the attached form, sign it and submit it as stated in the RFQ.\n\n"
                    + "Thank you,\n" + me.getName() + (agency.isBlank() ? "" : "\n" + agency) + "\n" + me.getEmail();
            outbox.queue(null, s.getEmail().trim(), s.getName(), subject, body,
                    new EmailOutbox.Attachment("RFQ_" + r.getRfqNumber() + ".pdf", "application/pdf", pdf), TYPE, r.getId());
        }
        audit.record("emailed", TYPE, r.getId(), "RFQ " + r.getRfqNumber() + " emailed to " + to.size() + " supplier(s): "
                + String.join(", ", to.stream().map(Supplier::getName).toList()), null, Map.of("suppliers", to.stream().map(Supplier::getName).toList()));
        return Map.of("message", "RFQ " + r.getRfqNumber() + " queued for " + to.size() + " supplier(s); it goes out within a minute.", "queued", to.size());
    }

    public record Recipient(Long id, String name, String email, boolean invited, String blocked) {
    }

    /** Suppliers in the register the RFQ can go to: active and not blacklisted, with an email address. Invited ones first. */
    @GetMapping("/api/rfq/{id}/email-recipients")
    @PreAuthorize("@perm.any('create_rfq')")
    @Transactional(readOnly = true)
    public List<Recipient> recipients(@PathVariable Long id) {
        Rfq r = rfqs.findById(id).orElseThrow(() -> ApiException.notFound("RFQ"));
        java.util.Set<String> invited = new java.util.HashSet<>();
        if (r.getInvitedSuppliers() != null) for (String n : r.getInvitedSuppliers().split("\\R")) if (!n.isBlank()) invited.add(n.trim().toLowerCase());
        LocalDate today = LocalDate.now(Times.ZONE);
        List<Recipient> out = new ArrayList<>();
        for (Supplier s : suppliers.findAll(org.springframework.data.domain.Sort.by("name"))) {
            if (!s.isActive()) continue;
            String email = s.getEmail() == null ? null : s.getEmail().trim();
            boolean ok = email != null && email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
            String blocked = s.activeSanction(today) != null ? "blacklisted or suspended" : !ok ? "no email address" : null;
            out.add(new Recipient(s.getId(), s.getName(), ok ? email : null, invited.contains(s.getName().trim().toLowerCase()), blocked));
        }
        out.sort(java.util.Comparator.comparing((Recipient x) -> x.blocked() != null).thenComparing(x -> !x.invited()));
        return out;
    }

    public record SentView(Long id, String toAddress, String toName, String status, String lastError, OffsetDateTime queuedAt, OffsetDateTime sentAt) {
    }

    /** Who the RFQ was emailed to, and whether each email went out. */
    @GetMapping("/api/rfq/{id}/emails")
    @PreAuthorize("@perm.any('view_rfq', 'create_rfq', 'generate_abstract', 'process_award')")
    public List<SentView> emails(@PathVariable Long id) {
        return jdbc.query("""
                select id, to_address, to_name, status, last_error, created_at, sent_at from email_outbox
                where related_type = ? and related_id = ? and user_id is null order by id""", (rs, i) -> new SentView(rs.getLong(1), rs.getString(2),
                rs.getString(3), rs.getString(4), rs.getString(5), Times.toOffset(rs.getTimestamp(6).toLocalDateTime()),
                rs.getTimestamp(7) == null ? null : Times.toOffset(rs.getTimestamp(7).toLocalDateTime())), TYPE, id);
    }
}
