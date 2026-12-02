package com.dotodo.account.infrastructure;
import com.dotodo.account.domain.Account;
import com.dotodo.account.application.port.AccountStore;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountRepository extends JpaRepository<Account, String>, AccountStore {
    Optional<Account> findByUsername(String username);
    Optional<Account> findByKakaoId(String kakaoId);
    boolean existsByUsername(String username);
}
