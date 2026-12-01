package com.avtech.pams.mail;

import com.avtech.pams.integration.ExternalApiClient;
import com.avtech.pams.qr.QrService;
import com.avtech.pams.setting.SettingService;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;

import java.util.Properties;

/**
 * The SMTP account notifications are sent from (Settings → Email), kept in the settings table. The
 * password is stored encrypted with the server key, the same way as other systems' API keys.
 */
@Component
public class MailSettings {

    static final String ENABLED = "mail_enabled";
    static final String HOST = "mail_host";
    static final String PORT = "mail_port";
    static final String SECURITY = "mail_security";
    static final String USERNAME = "mail_username";
    static final String PASSWORD = "mail_password_cipher";
    static final String FROM_ADDRESS = "mail_from_address";
    static final String FROM_NAME = "mail_from_name";

    private final SettingService settings;
    private final ExternalApiClient secrets;
    private final QrService links;

    public MailSettings(SettingService settings, ExternalApiClient secrets, QrService links) {
        this.settings = settings;
        this.secrets = secrets;
        this.links = links;
    }

    public record Account(boolean enabled, String host, int port, String security, String username, boolean hasPassword, String fromAddress,
                          String fromName) {
    }

    public Account account() {
        String port = settings.get(PORT, "587");
        int p;
        try {
            p = Integer.parseInt(port.trim());
        } catch (NumberFormatException e) {
            p = 587;
        }
        return new Account("true".equals(settings.get(ENABLED, "false")), settings.get(HOST, ""), p, settings.get(SECURITY, "starttls"),
                settings.get(USERNAME, ""), !settings.get(PASSWORD, "").isBlank(), settings.get(FROM_ADDRESS, ""), settings.get(FROM_NAME, ""));
    }

    /** True when email is switched on and a server and sender are set. */
    public boolean ready() {
        Account a = account();
        return a.enabled() && !a.host().isBlank() && !a.fromAddress().isBlank();
    }

    void save(boolean enabled, String host, int port, String security, String username, String password, boolean clearPassword, String fromAddress,
              String fromName) {
        settings.put(ENABLED, String.valueOf(enabled));
        settings.put(HOST, host);
        settings.put(PORT, String.valueOf(port));
        settings.put(SECURITY, security);
        settings.put(USERNAME, username);
        settings.put(FROM_ADDRESS, fromAddress);
        settings.put(FROM_NAME, fromName);
        if (clearPassword) settings.put(PASSWORD, "");
        else if (password != null && !password.isEmpty()) settings.put(PASSWORD, secrets.encrypt(password));
    }

    /** A sender for the account as saved now; settings changes apply to the next email. */
    JavaMailSenderImpl sender() {
        Account a = account();
        JavaMailSenderImpl s = new JavaMailSenderImpl();
        s.setHost(a.host());
        s.setPort(a.port());
        s.setDefaultEncoding("UTF-8");
        if (!a.username().isBlank()) {
            s.setUsername(a.username());
            s.setPassword(secrets.decrypt(settings.get(PASSWORD, "")));
        }
        Properties p = s.getJavaMailProperties();
        p.put("mail.smtp.auth", String.valueOf(!a.username().isBlank()));
        p.put("mail.smtp.connectiontimeout", "10000");
        p.put("mail.smtp.timeout", "20000");
        p.put("mail.smtp.writetimeout", "20000");
        switch (a.security()) {
            case "ssl" -> {
                s.setProtocol("smtps");
                p.put("mail.smtps.auth", String.valueOf(!a.username().isBlank()));
                p.put("mail.smtps.connectiontimeout", "10000");
                p.put("mail.smtps.timeout", "20000");
            }
            case "starttls" -> {
                p.put("mail.smtp.starttls.enable", "true");
                p.put("mail.smtp.starttls.required", "true");
            }
            default -> {
            }
        }
        return s;
    }

    /** Where people open PAMS: Settings → System "App address", else PAMS_APP_URL. */
    String appUrl() {
        return links.appUrl();
    }

    String agency() {
        return settings.get("agency_name", "");
    }
}
