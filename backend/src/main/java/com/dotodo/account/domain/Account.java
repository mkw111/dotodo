package com.dotodo.account.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "accounts", uniqueConstraints = {
    @UniqueConstraint(name = "uq_account_username", columnNames = "username"),
    @UniqueConstraint(name = "uq_account_kakao", columnNames = "kakaoId")
})
public class Account {
    @Id private String id;
    @Column(nullable = false, length = 80) private String username;
    @Column(length = 100) private String passwordHash;
    @Column(nullable = false, length = 80) private String displayName;
    @Column(length = 80) private String kakaoId;
    @Column(nullable = false) private Instant createdAt;

    protected Account() {}
    public Account(String username, String passwordHash, String displayName) {
        requireIdentity(username, displayName);
        if (passwordHash == null || passwordHash.isBlank())
            throw new IllegalArgumentException("A local account requires a password hash");
        this.id = UUID.randomUUID().toString();
        this.username = username;
        this.passwordHash = passwordHash;
        this.displayName = displayName;
        this.createdAt = Instant.now();
    }
    public static Account kakao(String username, String kakaoId, String displayName) {
        requireIdentity(username, displayName);
        if (kakaoId == null || !kakaoId.matches("[0-9]+"))
            throw new IllegalArgumentException("A Kakao account requires a numeric provider ID");
        Account account = new Account();
        account.id = UUID.randomUUID().toString();
        account.username = username;
        account.displayName = displayName;
        account.kakaoId = kakaoId;
        account.createdAt = Instant.now();
        return account;
    }
    public void changeProfile(String username, String displayName) {
        requireIdentity(username, displayName);
        this.username = username;
        this.displayName = displayName;
    }
    public void changePasswordHash(String passwordHash) {
        if (passwordHash == null || passwordHash.isBlank())
            throw new IllegalArgumentException("Password hash is required");
        this.passwordHash = passwordHash;
    }
    private static void requireIdentity(String username, String displayName) {
        if (username == null || !username.matches("[a-z0-9._-]{3,32}"))
            throw new IllegalArgumentException("Invalid account username");
        if (displayName == null || displayName.isBlank() || displayName.length() > 40)
            throw new IllegalArgumentException("Invalid account display name");
    }
    public String getId() { return id; }
    public String getUsername() { return username; }
    public String getPasswordHash() { return passwordHash; }
    public String getDisplayName() { return displayName; }
    public String getKakaoId() { return kakaoId; }
}
