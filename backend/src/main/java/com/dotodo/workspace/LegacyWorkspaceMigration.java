package com.dotodo.workspace;

import com.dotodo.account.infrastructure.AccountRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class LegacyWorkspaceMigration implements ApplicationRunner {
    private final String ownerUsername;
    private final AccountRepository accounts;
    private final WorkspaceRepository workspaces;
    private final LegacyMigrationRepository migrations;
    private final ObjectMapper mapper;

    public LegacyWorkspaceMigration(@Value("${dotodo.migration.legacy-owner:}") String ownerUsername,
        AccountRepository accounts, WorkspaceRepository workspaces,
        LegacyMigrationRepository migrations, ObjectMapper mapper) {
        this.ownerUsername = ownerUsername; this.accounts = accounts;
        this.workspaces = workspaces; this.migrations = migrations; this.mapper = mapper;
    }

    @Override @Transactional
    public void run(ApplicationArguments args) throws Exception {
        if (ownerUsername.isBlank()) return;
        String accountId = accounts.findByUsername(ownerUsername.trim().toLowerCase(java.util.Locale.ROOT))
            .orElseThrow(() -> new IllegalStateException("Legacy migration owner account does not exist"))
            .getId();
        var previous = migrations.findById("personal");
        if (previous.isPresent()) {
            if (!previous.get().getAccountId().equals(accountId))
                throw new IllegalStateException("Legacy workspace was assigned to a different account");
            return;
        }
        WorkspaceDocument legacy = workspaces.findById("personal")
            .orElseThrow(() -> new IllegalStateException("Legacy workspace document does not exist"));
        var target = workspaces.findById(accountId);
        if (target.isPresent()) {
            JsonNode data = mapper.readTree(target.get().getContent());
            if (data.path("tasks").size() > 0 || data.path("habits").size() > 0 ||
                data.path("sessions").size() > 0 || data.path("rewards").size() > 0)
                throw new IllegalStateException("Target account already contains data; export it before migration");
            target.get().setContent(legacy.getContent());
            workspaces.saveAndFlush(target.get());
        } else {
            workspaces.saveAndFlush(new WorkspaceDocument(accountId, legacy.getContent()));
        }
        migrations.saveAndFlush(new LegacyMigrationRecord("personal", accountId));
    }
}
