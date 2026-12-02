package com.dotodo.account.infrastructure;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "kakao_login_attempts")
public class KakaoAttempt {
    @Id @Column(length = 64) private String stateHash;
    @Column(nullable = false) private Instant expiresAt;
    @Column(nullable = false, length = 10) private String client;
    protected KakaoAttempt() {}
    public KakaoAttempt(String stateHash, Instant expiresAt, String client) {
        this.stateHash = stateHash; this.expiresAt = expiresAt; this.client = client;
    }
    public Instant getExpiresAt() { return expiresAt; }
    public String getClient() { return client; }
}
