package com.dotodo.account.application.port;

import com.dotodo.account.domain.AccountSession;
import java.util.Optional;

public interface SessionStore {
    Optional<AccountSession> findById(String tokenHash);
    AccountSession save(AccountSession session);
    void deleteById(String tokenHash);
    void deleteByAccountId(String accountId);
}
