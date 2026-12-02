package com.dotodo.account.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "account_sessions", indexes = @Index(name = "idx_account_sessions_owner", columnList = "accountId"))
public class AccountSession {
    @Id @Column(length = 64) private String tokenHash;
    @Column(nullable = false, length = 36) private String accountId;
    @Column(nullable = false) private Instant expiresAt;
    @Column(nullable = false, length = 64) private String csrfToken;
    private boolean remembered;

    protected AccountSession() {}
    public AccountSession(String tokenHash, String accountId, Instant expiresAt, String csrfToken, boolean remembered) {
        this.tokenHash = tokenHash;
        this.accountId = accountId;
        this.expiresAt = expiresAt;
        this.csrfToken = csrfToken;
        this.remembered = remembered;
    }
    public String getTokenHash() { return tokenHash; }
    public String getAccountId() { return accountId; }
    public Instant getExpiresAt() { return expiresAt; }
    public boolean isActiveAt(Instant instant) { return expiresAt.isAfter(instant); }
    public String getCsrfToken() { return csrfToken; }
    public boolean isRemembered() { return remembered; }
}
