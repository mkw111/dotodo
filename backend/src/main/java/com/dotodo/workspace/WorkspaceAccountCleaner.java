package com.dotodo.workspace;

import com.dotodo.account.application.port.AccountDataCleaner;
import org.springframework.stereotype.Component;

@Component
public class WorkspaceAccountCleaner implements AccountDataCleaner {
    private final WorkspaceRepository workspaces;
    private final LegacyMigrationRepository migrations;

    public WorkspaceAccountCleaner(WorkspaceRepository workspaces, LegacyMigrationRepository migrations) {
        this.workspaces = workspaces;
        this.migrations = migrations;
    }

    @Override
    public void deleteAllFor(String accountId) {
        migrations.deleteByAccountId(accountId);
        workspaces.deleteById(accountId);
    }
}
