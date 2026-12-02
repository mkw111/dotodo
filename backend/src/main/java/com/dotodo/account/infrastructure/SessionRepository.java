package com.dotodo.account.infrastructure;
import com.dotodo.account.domain.AccountSession;
import com.dotodo.account.application.port.SessionStore;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SessionRepository extends JpaRepository<AccountSession, String>, SessionStore {
    void deleteByAccountId(String accountId);
}
