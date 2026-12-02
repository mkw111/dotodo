package com.dotodo.account.infrastructure;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "desktop_login_tickets")
public class DesktopTicket {
    @Id @Column(length = 64) private String ticketHash;
    @Column(nullable = false, length = 36) private String accountId;
    @Column(nullable = false) private Instant expiresAt;
    @Column(nullable = false, length = 10) private String client;
    protected DesktopTicket() {}
    public DesktopTicket(String ticketHash, String accountId, Instant expiresAt, String client) {
        this.ticketHash = ticketHash; this.accountId = accountId; this.expiresAt = expiresAt; this.client = client;
    }
    public String getAccountId() { return accountId; }
    public Instant getExpiresAt() { return expiresAt; }
    public String getClient() { return client; }
}
