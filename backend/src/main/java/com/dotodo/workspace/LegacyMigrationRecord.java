package com.dotodo.workspace;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "legacy_workspace_migrations")
public class LegacyMigrationRecord {
    @Id private String sourceId;
    @Column(nullable = false, length = 36) private String accountId;
    @Column(nullable = false) private Instant migratedAt;
    protected LegacyMigrationRecord() {}
    public LegacyMigrationRecord(String sourceId, String accountId) {
        this.sourceId = sourceId; this.accountId = accountId; this.migratedAt = Instant.now();
    }
    public String getAccountId() { return accountId; }
}
