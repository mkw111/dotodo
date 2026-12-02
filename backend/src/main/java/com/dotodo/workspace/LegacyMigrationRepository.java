package com.dotodo.workspace;

import org.springframework.data.jpa.repository.JpaRepository;
public interface LegacyMigrationRepository extends JpaRepository<LegacyMigrationRecord, String> {
    void deleteByAccountId(String accountId);
}
