package com.avtech.pams.mail;

import com.avtech.pams.common.Times;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Sends the email outbox every 20 seconds. A failed email is retried after 1, 5, 15 and 60 minutes,
 * then marked failed (Settings → Email lists it with the error and can retry it). An email stuck in
 * "sending" by a server stop goes back to the queue after 10 minutes.
 */
@Component
public class EmailSender {

    private static final Logger log = LoggerFactory.getLogger(EmailSender.class);
    static final int MAX_ATTEMPTS = 5;
    private static final int[] BACKOFF_MINUTES = {1, 5, 15, 60};
    private static final int BATCH = 50;

    private final JdbcTemplate jdbc;
    private final MailSettings mail;

    public EmailSender(JdbcTemplate jdbc, MailSettings mail) {
        this.jdbc = jdbc;
        this.mail = mail;
    }

    @Scheduled(fixedDelayString = "${pams.mail.poll-ms:20000}", initialDelay = 15000)
    public void drain() {
        try {
            if (!mail.ready()) return;
            LocalDateTime now = Times.now();
            jdbc.update("update email_outbox set status = 'pending' where status = 'sending' and next_attempt_at < ?", Timestamp.valueOf(now.minusMinutes(10)));
            List<Long> due = jdbc.queryForList("select id from email_outbox where status = 'pending' and next_attempt_at <= ? order by id",
                    Long.class, Timestamp.valueOf(now));
            if (due.isEmpty()) return;
            JavaMailSenderImpl sender = mail.sender();
            MailSettings.Account a = mail.account();
            for (Long id : due.subList(0, Math.min(BATCH, due.size()))) send(sender, a, id);
        } catch (RuntimeException e) {
            log.warn("Email queue run failed: {}", e.getMessage());
        }
    }

    /** Claims one queued email (so two servers never send it twice) and sends it. */
    void send(JavaMailSenderImpl sender, MailSettings.Account a, long id) {
        LocalDateTime now = Times.now();
        if (jdbc.update("update email_outbox set status = 'sending', next_attempt_at = ? where id = ? and status = 'pending'", Timestamp.valueOf(now), id) == 0) return;
        Map<String, Object> m = jdbc.queryForMap("select * from email_outbox where id = ?", id);
        int attempts = ((Number) m.get("attempts")).intValue() + 1;
        try {
            deliver(sender, a, (String) m.get("to_address"), (String) m.get("to_name"), (String) m.get("subject"), (String) m.get("body"),
                    (String) m.get("attachment_name"), (String) m.get("attachment_type"), (byte[]) m.get("attachment_data"));
            jdbc.update("update email_outbox set status = 'sent', attempts = ?, sent_at = ?, last_error = null where id = ?", attempts,
                    Timestamp.valueOf(Times.now()), id);
        } catch (Exception e) {
            String error = message(e);
            boolean last = attempts >= MAX_ATTEMPTS;
            jdbc.update("update email_outbox set status = ?, attempts = ?, last_error = ?, next_attempt_at = ? where id = ?", last ? "failed" : "pending",
                    attempts, error, Timestamp.valueOf(now.plusMinutes(BACKOFF_MINUTES[Math.min(attempts - 1, BACKOFF_MINUTES.length - 1)])), id);
            log.warn("Email {} to {} not sent (attempt {}): {}", id, m.get("to_address"), attempts, error);
        }
    }

    /** Sends one message now; throws when the server refuses it. */
    void deliver(JavaMailSenderImpl sender, MailSettings.Account a, String to, String toName, String subject, String body, String attachmentName,
                 String attachmentType, byte[] attachment) throws Exception {
        MimeMessage msg = sender.createMimeMessage();
        MimeMessageHelper h = new MimeMessageHelper(msg, attachment != null, "UTF-8");
        h.setFrom(new InternetAddress(a.fromAddress(), a.fromName().isBlank() ? "PAMS" : a.fromName(), "UTF-8"));
        h.setTo(toName == null || toName.isBlank() ? new InternetAddress(to) : new InternetAddress(to, toName, "UTF-8"));
        h.setSubject(subject);
        h.setText(body, false);
        if (attachment != null) h.addAttachment(attachmentName, new ByteArrayResource(attachment), attachmentType);
        sender.send(msg);
    }

    static String message(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) t = t.getCause();
        String s = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        if (e != t && e.getMessage() != null && !e.getMessage().equals(s)) s = e.getMessage() + " — " + s;
        return s.length() > 1000 ? s.substring(0, 1000) : s;
    }
}
