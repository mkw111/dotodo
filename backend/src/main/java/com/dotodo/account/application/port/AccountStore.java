package com.dotodo.account.application.port;

import com.dotodo.account.domain.Account;
import java.util.Optional;

public interface AccountStore {
    Optional<Account> findById(String id);
    Optional<Account> findByUsername(String username);
    Optional<Account> findByKakaoId(String kakaoId);
    boolean existsByUsername(String username);
    Account saveAndFlush(Account account);
    void delete(Account account);
}
