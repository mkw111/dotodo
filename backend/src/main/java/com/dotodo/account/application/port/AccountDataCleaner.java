package com.dotodo.account.application.port;

public interface AccountDataCleaner {
    void deleteAllFor(String accountId);
}
