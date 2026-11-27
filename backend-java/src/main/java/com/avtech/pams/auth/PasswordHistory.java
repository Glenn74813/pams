package com.avtech.pams.auth;

import com.avtech.pams.common.ApiException;
import com.avtech.pams.common.Times;
import com.avtech.pams.setting.SettingService;
import com.avtech.pams.user.User;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.List;

/**
 * Password history (TOR General 10.6): a new password may not be the current one or any of the
 * last N, N being set in Settings (0 turns the check off). Each change files the old hash away.
 */
@Component
public class PasswordHistory {

    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final SettingService settings;

    public PasswordHistory(JdbcTemplate jdbc, PasswordEncoder encoder, SettingService settings) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.settings = settings;
    }

    /** Refuses {@code password} when it matches the user's current password or one of the remembered ones. */
    public void check(String field, User user, String password) {
        int keep = settings.passwordHistoryCount();
        if (keep == 0 || user.getId() == null) return;
        if (user.getPasswordHash() != null && encoder.matches(password, user.getPasswordHash())) {
            throw ApiException.validation(field, "Choose a new password, different from the current one.");
        }
        // The current password counts as one of the N.
        List<String> earlier = jdbc.queryForList(
                "select password_hash from password_histories where user_id = ? order by id desc", String.class, user.getId());
        for (String hash : earlier.subList(0, Math.min(earlier.size(), Math.max(0, keep - 1)))) {
            if (encoder.matches(password, hash)) {
                throw ApiException.validation(field, "That password was used recently on this account. Choose one that is not among its last " + keep + " passwords.");
            }
        }
    }

    /** Files the password being replaced, keeping only as many as the setting asks for. */
    public void remember(User user, String oldHash) {
        if (oldHash == null || user.getId() == null) return;
        jdbc.update("insert into password_histories (user_id, password_hash, created_at) values (?, ?, ?)", user.getId(), oldHash,
                Timestamp.valueOf(Times.now()));
        int keep = Math.max(settings.passwordHistoryCount(), 1);
        List<Long> ids = jdbc.queryForList("select id from password_histories where user_id = ? order by id desc", Long.class, user.getId());
        if (ids.size() > keep) {
            for (Long id : ids.subList(keep, ids.size())) jdbc.update("delete from password_histories where id = ?", id);
        }
    }

    /** Before the user row itself goes (SQL Server has no cascade on this key). */
    public void forget(Long userId) {
        jdbc.update("delete from password_histories where user_id = ?", userId);
    }
}
