package com.avtech.pams.user;

import com.avtech.pams.common.Timestamped;
import com.avtech.pams.department.Department;
import com.avtech.pams.role.Role;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

@Entity
@Table(name = "users")
public class User extends Timestamped {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;

    private String email;

    @Column(name = "email_verified_at")
    private LocalDateTime emailVerifiedAt;

    @Column(name = "password")
    private String passwordHash;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "role_id")
    private Role role;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "department_id")
    private Department department;

    @Column(name = "two_factor_secret")
    private String twoFactorSecret;

    @Column(name = "two_factor_enabled", nullable = false)
    private boolean twoFactorEnabled;

    /** Notifications are also emailed to this person (Settings → My account). */
    @Column(name = "email_notifications", nullable = false)
    private boolean emailNotifications = true;

    public boolean isEmailNotifications() { return emailNotifications; }
    public void setEmailNotifications(boolean emailNotifications) { this.emailNotifications = emailNotifications; }

    @Column(name = "password_changed_at")
    private LocalDateTime passwordChangedAt;

    @Column(name = "signature_path")
    private String signaturePath;

    /** A deactivated account cannot sign in and its tokens stop working; its records stay. */
    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    /** Failed sign-ins before this moment no longer count towards a lockout (an administrator unlocked it). */
    @Column(name = "lockout_cleared_at")
    private LocalDateTime lockoutClearedAt;

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public LocalDateTime getLockoutClearedAt() {
        return lockoutClearedAt;
    }

    public void setLockoutClearedAt(LocalDateTime lockoutClearedAt) {
        this.lockoutClearedAt = lockoutClearedAt;
    }

    /** True when password expiry is on and the password is older than the limit (accounts never changed count from creation). */
    public boolean passwordExpired(int expiryDays) {
        if (expiryDays <= 0) return false;
        LocalDateTime since = passwordChangedAt != null ? passwordChangedAt : getCreatedAt();
        return since != null && since.isBefore(com.avtech.pams.common.Times.now().minusDays(expiryDays));
    }

    public boolean isSuperAdmin() {
        return role != null && role.isSuperAdmin();
    }

    public boolean hasPermission(String permission) {
        return role != null && role.hasPermission(permission);
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public LocalDateTime getEmailVerifiedAt() {
        return emailVerifiedAt;
    }

    public void setEmailVerifiedAt(LocalDateTime emailVerifiedAt) {
        this.emailVerifiedAt = emailVerifiedAt;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public Role getRole() {
        return role;
    }

    public void setRole(Role role) {
        this.role = role;
    }

    public Department getDepartment() {
        return department;
    }

    public void setDepartment(Department department) {
        this.department = department;
    }

    public String getTwoFactorSecret() {
        return twoFactorSecret;
    }

    public void setTwoFactorSecret(String twoFactorSecret) {
        this.twoFactorSecret = twoFactorSecret;
    }

    public boolean isTwoFactorEnabled() {
        return twoFactorEnabled;
    }

    public void setTwoFactorEnabled(boolean twoFactorEnabled) {
        this.twoFactorEnabled = twoFactorEnabled;
    }

    public LocalDateTime getPasswordChangedAt() {
        return passwordChangedAt;
    }

    public void setPasswordChangedAt(LocalDateTime passwordChangedAt) {
        this.passwordChangedAt = passwordChangedAt;
    }

    public String getSignaturePath() {
        return signaturePath;
    }

    public void setSignaturePath(String signaturePath) {
        this.signaturePath = signaturePath;
    }
}
