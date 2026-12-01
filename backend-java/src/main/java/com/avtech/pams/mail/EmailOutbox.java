package com.avtech.pams.mail;

import com.avtech.pams.common.Times;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;

/**
 * Queues emails in the same transaction as the change they report, so a rolled-back change sends
 * nothing and a committed one is sent even if the mail server is down at that moment
 * ({@link EmailSender} drains the queue).
 */
@Component
public class EmailOutbox {

    private static final Logger log = LoggerFactory.getLogger(EmailOutbox.class);

    /** The page that shows a record, by its Laravel model name (same map as the frontend's lib/links.ts). */
    private static final Map<String, String> PAGES = Map.ofEntries(
            Map.entry("PurchaseRequest", "/purchase-requests"), Map.entry("Request", "/requests"), Map.entry("Item", "/items"),
            Map.entry("ScheduledJob", "/monitoring"), Map.entry("Stock", "/warehouse"), Map.entry("Contract", "/contracts"),
            Map.entry("ContractSecurity", "/contracts"), Map.entry("Bidding", "/bidding"), Map.entry("Rfq", "/rfq"),
            Map.entry("PurchaseOrder", "/procurement"), Map.entry("InspectionAcceptanceReport", "/receiving"),
            Map.entry("StockAdjustment", "/stock-adjustments"), Map.entry("Property", "/properties"), Map.entry("DisposalRequest", "/disposal"),
            Map.entry("GatePass", "/gate-pass"), Map.entry("Supplier", "/suppliers"), Map.entry("Ppmp", "/procurement-planning"),
            Map.entry("App", "/procurement-planning"), Map.entry("PhysicalInventoryCount", "/physical"), Map.entry("Document", "/documents"),
            Map.entry("ApcpiAssessment", "/apcpi"), Map.entry("PaymentTranche", "/contracts"), Map.entry("PettyCashFund", "/petty-cash"),
            Map.entry("PettyCashVoucher", "/petty-cash"), Map.entry("PropertyMaintenance", "/maintenance"));

    private final JdbcTemplate jdbc;
    private final MailSettings mail;

    public EmailOutbox(JdbcTemplate jdbc, MailSettings mail) {
        this.jdbc = jdbc;
        this.mail = mail;
    }

    public record Attachment(String name, String contentType, byte[] data) {
    }

    /**
     * Emails an in-app notification to its person, when email is on and they have not turned it off.
     * Never throws: the notification and the change behind it stand whatever happens here.
     */
    public void notification(Long userId, String type, String title, String message, String relatedType, Long relatedId) {
        try {
            if (userId == null || !mail.ready()) return;
            List<Map<String, Object>> u = jdbc.queryForList("select email, name, is_active, email_notifications from users where id = ?", userId);
            if (u.isEmpty() || !truthy(u.get(0).get("is_active")) || !truthy(u.get(0).get("email_notifications"))) return;
            String email = (String) u.get(0).get("email");
            if (email == null || !email.contains("@")) return;
            String link = link(relatedType, type);
            String agency = mail.agency();
            String body = title + "\n\n" + (message == null ? "" : message) + "\n\n"
                    + (link == null ? "Open PAMS: " + mail.appUrl() : "Open in PAMS: " + link) + "\n\n"
                    + "-- \n" + (agency.isBlank() ? "" : agency + " · ") + "Procurement and Asset Management System (PAMS)\n"
                    + "You get these emails because PAMS notifications are on for your account. Turn them off under Settings → My account.";
            queue(userId, email, (String) u.get(0).get("name"), "[PAMS] " + title, body, null, relatedType, relatedId);
        } catch (RuntimeException e) {
            log.warn("Could not queue the email for user {}: {}", userId, e.getMessage());
        }
    }

    /** Queues one email; returns its outbox id. */
    public long queue(Long userId, String to, String toName, String subject, String body, Attachment attachment, String relatedType, Long relatedId) {
        Timestamp now = Timestamp.valueOf(Times.now());
        String s = subject.length() > 500 ? subject.substring(0, 497) + "..." : subject;
        return com.avtech.pams.common.Inserts.insert(jdbc, """
                insert into email_outbox (user_id, to_address, to_name, subject, body, attachment_name, attachment_type, attachment_data,
                                          related_type, related_id, status, attempts, next_attempt_at, created_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'pending', 0, ?, ?)""", userId, to.trim(), toName, s, body,
                attachment == null ? null : attachment.name(), attachment == null ? null : attachment.contentType(),
                // Typed, so a null attachment is a null varbinary on SQL Server rather than an nvarchar it refuses.
                new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.VARBINARY, attachment == null ? null : attachment.data()),
                relatedType, relatedId, now, now);
    }

    String link(String relatedType, String type) {
        String model = relatedType == null ? null : relatedType.substring(relatedType.lastIndexOf('\\') + 1);
        String page = model == null ? null : PAGES.get(model);
        if (page == null && "procurement_schedule".equals(type)) page = "/procurement-planning";
        return page == null ? null : mail.appUrl() + page;
    }

    private static boolean truthy(Object v) {
        return Boolean.TRUE.equals(v) || (v instanceof Number n && n.intValue() != 0);
    }
}
