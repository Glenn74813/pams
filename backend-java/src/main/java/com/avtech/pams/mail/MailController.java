package com.avtech.pams.mail;

import com.avtech.pams.audit.AuditService;
import com.avtech.pams.auth.CurrentUser;
import com.avtech.pams.common.ApiException;
import com.avtech.pams.common.PageResponse;
import com.avtech.pams.common.Times;
import com.avtech.pams.user.User;
import com.avtech.pams.user.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Settings → Email: the SMTP account, a test email, the outbox of sent and failed emails; and each person's own opt-out. */
@RestController
public class MailController {

    private static final String MANAGE = "@perm.any('edit_settings', 'manage_system_settings')";
    private static final Set<String> SECURITY = Set.of("starttls", "ssl", "none");

    private final MailSettings mail;
    private final EmailSender sender;
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final CurrentUser current;
    private final UserRepository users;

    public MailController(MailSettings mail, EmailSender sender, JdbcTemplate jdbc, AuditService audit, CurrentUser current, UserRepository users) {
        this.mail = mail;
        this.sender = sender;
        this.jdbc = jdbc;
        this.audit = audit;
        this.current = current;
        this.users = users;
    }

    public record MailView(boolean enabled, String host, int port, String security, String username, boolean hasPassword, String fromAddress,
                           String fromName, boolean ready, long pending, long failed, long sentToday) {
    }

    @GetMapping("/api/settings/mail")
    @PreAuthorize(MANAGE)
    public MailView show() {
        MailSettings.Account a = mail.account();
        return new MailView(a.enabled(), a.host(), a.port(), a.security(), a.username(), a.hasPassword(), a.fromAddress(), a.fromName(), mail.ready(),
                count("status in ('pending', 'sending')"), count("status = 'failed'"),
                count("status = 'sent' and sent_at >= ?", Timestamp.valueOf(Times.now().toLocalDate().atStartOfDay())));
    }

    /** {@code password} is write-only: omitted or empty keeps the stored one; clearPassword removes it. */
    public record MailInput(Boolean enabled, String host, Integer port, String security, String username, String password, Boolean clearPassword,
                            String fromAddress, String fromName) {
    }

    @PutMapping("/api/settings/mail")
    @PreAuthorize(MANAGE)
    @Transactional
    public MailView update(@RequestBody MailInput in) {
        boolean enabled = Boolean.TRUE.equals(in.enabled());
        String host = text(in.host(), 255);
        int port = in.port() == null ? 587 : in.port();
        String security = in.security() == null || in.security().isBlank() ? "starttls" : in.security().trim();
        String username = text(in.username(), 255);
        String from = text(in.fromAddress(), 255);
        String fromName = text(in.fromName(), 255);
        if (host != null && !host.matches("[A-Za-z0-9.-]+")) throw ApiException.validation("host", "Enter the mail server's host name, e.g. smtp.gmail.com.");
        if (port < 1 || port > 65535) throw ApiException.validation("port", "The port is between 1 and 65535 (usually 587, 465 or 25).");
        if (!SECURITY.contains(security)) throw ApiException.validation("security", "Choose STARTTLS, SSL/TLS or none.");
        if (from != null && !from.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) throw ApiException.validation("from_address", "Enter the sender's email address.");
        if (enabled && host == null) throw ApiException.validation("host", "Enter the mail server before turning email on.");
        if (enabled && from == null) throw ApiException.validation("from_address", "Enter the sender's address before turning email on.");
        if (in.password() != null && in.password().length() > 500) throw ApiException.validation("password", "The password is too long.");
        MailSettings.Account before = mail.account();
        mail.save(enabled, host == null ? "" : host, port, security, username == null ? "" : username, in.password(),
                Boolean.TRUE.equals(in.clearPassword()), from == null ? "" : from, fromName == null ? "" : fromName);
        MailSettings.Account after = mail.account();
        audit.record("updated", "App\\Models\\Setting", null, "Updated the email settings" + (before.enabled() != after.enabled()
                        ? (after.enabled() ? " (email turned on)" : " (email turned off)") : ""),
                snapshot(before), snapshot(after));
        return show();
    }

    public record TestInput(String to) {
    }

    /** Sends a test email straight away (not through the queue), so a wrong setting shows its error here. */
    @PostMapping("/api/settings/mail/test")
    @PreAuthorize(MANAGE)
    public Map<String, Object> test(@RequestBody(required = false) TestInput in) {
        MailSettings.Account a = mail.account();
        if (a.host().isBlank() || a.fromAddress().isBlank()) throw ApiException.validation("host", "Save the mail server and sender first.");
        User me = current.user();
        String to = in != null && in.to() != null && !in.to().isBlank() ? in.to().trim() : me.getEmail();
        if (!to.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) throw ApiException.validation("to", "Enter the address to send the test to.");
        try {
            sender.deliver(mail.sender(), a, to, null, "[PAMS] Test email", "This is a test email from PAMS, sent by " + me.getName()
                    + ".\n\nIf you received it, the email settings work.\n\nOpen PAMS: " + mail.appUrl(), null, null, null);
        } catch (Exception e) {
            throw ApiException.of(HttpStatus.BAD_GATEWAY, "The mail server did not accept the test email: " + EmailSender.message(e));
        }
        audit.record("updated", "App\\Models\\Setting", null, "Sent a test email to " + to, null, null);
        return Map.of("message", "Test email sent to " + to + ".");
    }

    public record OutboxView(Long id, String toAddress, String toName, String subject, String status, int attempts, String lastError,
                             OffsetDateTime createdAt, OffsetDateTime sentAt, String attachmentName) {
    }

    @GetMapping("/api/settings/mail/outbox")
    @PreAuthorize(MANAGE)
    public PageResponse<OutboxView> outbox(@RequestParam(defaultValue = "1") int page, @RequestParam(required = false) String status,
                                           @RequestParam(required = false) String search) {
        StringBuilder where = new StringBuilder(" where 1 = 1");
        List<Object> args = new ArrayList<>();
        if (status != null && !status.isBlank()) {
            if (!Set.of("pending", "sending", "sent", "failed").contains(status)) throw ApiException.validation("status", "Unknown status.");
            where.append(" and status = ?");
            args.add(status);
        }
        if (search != null && !search.isBlank()) {
            where.append(" and (lower(to_address) like ? or lower(subject) like ?)");
            String q = "%" + search.trim().toLowerCase() + "%";
            args.add(q);
            args.add(q);
        }
        Long total = jdbc.queryForObject("select count(*) from email_outbox" + where, Long.class, args.toArray());
        int size = 20, p = Math.max(1, page);
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add((p - 1) * size);
        pageArgs.add(size);
        List<OutboxView> rows = jdbc.query("select id, to_address, to_name, subject, status, attempts, last_error, created_at, sent_at, attachment_name from email_outbox"
                + where + " order by id desc offset ? rows fetch next ? rows only", (rs, i) -> new OutboxView(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getInt(6), rs.getString(7), Times.toOffset(rs.getTimestamp(8).toLocalDateTime()),
                rs.getTimestamp(9) == null ? null : Times.toOffset(rs.getTimestamp(9).toLocalDateTime()), rs.getString(10)), pageArgs.toArray());
        long t = total == null ? 0 : total;
        return new PageResponse<>(rows, new PageResponse.Pagination(t, size, p, (int) Math.max(1, (t + size - 1) / size)));
    }

    /** Puts a failed email back in the queue, for another round of attempts. */
    @PostMapping("/api/settings/mail/outbox/{id}/retry")
    @PreAuthorize(MANAGE)
    @Transactional
    public Map<String, Object> retry(@PathVariable Long id) {
        int n = jdbc.update("update email_outbox set status = 'pending', attempts = 0, next_attempt_at = ? where id = ? and status = 'failed'",
                Timestamp.valueOf(Times.now()), id);
        if (n == 0) throw ApiException.of(HttpStatus.CONFLICT, "Only a failed email can be retried.");
        return Map.of("message", "The email is queued again.");
    }

    public record OptInput(Boolean enabled) {
    }

    /** Each person turns notification emails on or off for themself. */
    @PutMapping("/api/auth/email-notifications")
    @Transactional
    public Map<String, Object> optIn(@RequestBody OptInput in) {
        if (in.enabled() == null) throw ApiException.validation("enabled", "Say whether to email notifications.");
        User u = users.findById(current.user().getId()).orElseThrow();
        boolean was = u.isEmailNotifications();
        u.setEmailNotifications(in.enabled());
        if (was != in.enabled()) {
            audit.record("updated", AuditService.USER, u.getId(), u.getName() + " turned notification emails " + (in.enabled() ? "on" : "off"),
                    Map.of("email_notifications", was), Map.of("email_notifications", in.enabled()));
        }
        return Map.of("message", in.enabled() ? "Notifications will also be emailed to you." : "Notifications will no longer be emailed to you.",
                "email_notifications", in.enabled());
    }

    private long count(String where, Object... args) {
        Long n = jdbc.queryForObject("select count(*) from email_outbox where " + where, Long.class, args);
        return n == null ? 0 : n;
    }

    private static Map<String, Object> snapshot(MailSettings.Account a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", a.enabled());
        m.put("host", a.host());
        m.put("port", a.port());
        m.put("security", a.security());
        m.put("username", a.username());
        m.put("has_password", a.hasPassword());
        m.put("from_address", a.fromAddress());
        m.put("from_name", a.fromName());
        return m;
    }

    private static String text(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        if (t.length() > max) throw ApiException.validation("host", "Keep each field within " + max + " characters.");
        return t;
    }
}
