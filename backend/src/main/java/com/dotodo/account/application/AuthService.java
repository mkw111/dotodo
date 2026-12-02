package com.dotodo.account.application;

import com.dotodo.account.domain.Account;
import com.dotodo.account.domain.AccountSession;
import com.dotodo.account.application.port.AccountStore;
import com.dotodo.account.application.port.SessionStore;
import com.dotodo.account.application.port.KakaoUnlinker;
import com.dotodo.account.application.port.AccountDataCleaner;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AuthService {
    public static final String COOKIE_NAME = "DOTODO_SESSION";
    public static final String ACCOUNT_ATTRIBUTE = "dotodo.account";
    public static final String SESSION_ATTRIBUTE = "dotodo.session";
    public static final String BEARER_ATTRIBUTE = "dotodo.bearer";
    public record Grant(Account account, AccountSession session, String token) {}

    private final AccountStore accounts;
    private final SessionStore sessions;
    private final AccountDataCleaner cleaner;
    private final KakaoUnlinker kakao;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(12);
    private final SecureRandom random = new SecureRandom();

    public AuthService(AccountStore accounts, SessionStore sessions, AccountDataCleaner cleaner,
                       KakaoUnlinker kakao) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.cleaner = cleaner;
        this.kakao = kakao;
    }

    @Transactional
    public Grant register(String username, String password, String displayName, boolean remember) {
        String normalized = normalizeUsername(username);
        validatePassword(password);
        String name = normalizeDisplayName(displayName);
        if (accounts.existsByUsername(normalized))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 사용 중인 아이디예요.");
        try {
            Account account = accounts.saveAndFlush(new Account(normalized, encoder.encode(password), name));
            return issue(account, remember);
        } catch (DataIntegrityViolationException error) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 사용 중인 아이디예요.");
        }
    }

    @Transactional
    public Grant login(String username, String password, boolean remember) {
        String normalized = username == null ? "" : username.trim().toLowerCase(java.util.Locale.ROOT);
        Account account = accounts.findByUsername(normalized).orElse(null);
        if (account == null || account.getPasswordHash() == null || password == null ||
            !encoder.matches(password, account.getPasswordHash()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "아이디 또는 비밀번호를 확인해 주세요.");
        return issue(account, remember);
    }

    @Transactional
    public Account kakaoAccount(String kakaoId, String nickname) {
        return accounts.findByKakaoId(kakaoId).orElseGet(() -> {
            String username = "kakao_" + kakaoId;
            if (accounts.existsByUsername(username)) username = "kakao_" + java.util.UUID.randomUUID().toString().substring(0, 12);
            Account account = Account.kakao(username, kakaoId, nickname);
            return accounts.saveAndFlush(account);
        });
    }

    @Transactional
    public Grant issueForAccountId(String accountId, boolean remember) {
        Account account = accounts.findById(accountId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "계정을 찾을 수 없어요."));
        return issue(account, remember);
    }

    @Transactional
    public Grant issue(Account account, boolean remember) {
        String token = randomToken();
        String csrf = randomToken();
        Duration duration = remember ? Duration.ofDays(30) : Duration.ofHours(12);
        AccountSession session = sessions.save(new AccountSession(hash(token), account.getId(), Instant.now().plus(duration), csrf, remember));
        return new Grant(account, session, token);
    }

    public Optional<Grant> resolve(HttpServletRequest request) {
        String token = null;
        boolean bearer = false;
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            token = header.substring(7);
            bearer = true;
        } else if (request.getCookies() != null) {
            for (Cookie cookie : request.getCookies()) {
                if (COOKIE_NAME.equals(cookie.getName())) { token = cookie.getValue(); break; }
            }
        }
        if (token == null || token.length() > 256) return Optional.empty();
        Optional<AccountSession> session = sessions.findById(hash(token));
        if (session.isEmpty() || !session.get().isActiveAt(Instant.now())) return Optional.empty();
        Optional<Account> account = accounts.findById(session.get().getAccountId());
        if (account.isEmpty()) return Optional.empty();
        request.setAttribute(ACCOUNT_ATTRIBUTE, account.get());
        request.setAttribute(SESSION_ATTRIBUTE, session.get());
        request.setAttribute(BEARER_ATTRIBUTE, bearer);
        return Optional.of(new Grant(account.get(), session.get(), token));
    }

    public Account account(HttpServletRequest request) {
        Account account = (Account) request.getAttribute(ACCOUNT_ATTRIBUTE);
        if (account == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "로그인이 필요해요.");
        return account;
    }

    public AccountSession session(HttpServletRequest request) {
        AccountSession session = (AccountSession) request.getAttribute(SESSION_ATTRIBUTE);
        if (session == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "로그인이 필요해요.");
        return session;
    }

    @Transactional
    public void logout(HttpServletRequest request) {
        sessions.deleteById(session(request).getTokenHash());
    }

    @Transactional
    public Account update(HttpServletRequest request, String username, String displayName,
                          String currentPassword, String newPassword) {
        Account account = account(request);
        if (username != null) {
            String normalized = normalizeUsername(username);
            if (!normalized.equals(account.getUsername()) && accounts.existsByUsername(normalized))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 사용 중인 아이디예요.");
            account.changeProfile(normalized, account.getDisplayName());
        }
        if (displayName != null) account.changeProfile(account.getUsername(), normalizeDisplayName(displayName));
        if (newPassword != null && !newPassword.isBlank()) {
            validatePassword(newPassword);
            if (account.getPasswordHash() != null &&
                (currentPassword == null || !encoder.matches(currentPassword, account.getPasswordHash())))
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "현재 비밀번호를 확인해 주세요.");
            account.changePasswordHash(encoder.encode(newPassword));
            sessions.deleteByAccountId(account.getId());
        }
        try {
            return accounts.saveAndFlush(account);
        } catch (DataIntegrityViolationException error) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 사용 중인 아이디예요.");
        }
    }

    @Transactional
    public void withdraw(HttpServletRequest request, String confirmation, String password) {
        Account account = account(request);
        if (!account.getUsername().equals(confirmation))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "아이디를 정확히 입력해 주세요.");
        if (account.getPasswordHash() != null &&
            (password == null || !encoder.matches(password, account.getPasswordHash())))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "비밀번호를 확인해 주세요.");
        if (account.getKakaoId() != null) kakao.unlink(account.getKakaoId());
        sessions.deleteByAccountId(account.getId());
        cleaner.deleteAllFor(account.getId());
        accounts.delete(account);
    }

    public static String hash(String raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception error) { throw new IllegalStateException(error); }
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String normalizeUsername(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(java.util.Locale.ROOT);
        if (!normalized.matches("[a-z0-9._-]{3,32}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "아이디는 영문 소문자·숫자·._-로 3~32자여야 해요.");
        return normalized;
    }

    private String normalizeDisplayName(String value) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty() || normalized.length() > 40)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "이름은 1~40자로 입력해 주세요.");
        return normalized;
    }

    private void validatePassword(String value) {
        if (value == null || value.length() < 8 || value.length() > 128)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "비밀번호는 8~128자로 입력해 주세요.");
    }
}
