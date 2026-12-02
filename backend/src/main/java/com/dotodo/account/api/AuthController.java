package com.dotodo.account.api;

import com.dotodo.account.application.AuthService;
import com.dotodo.account.domain.Account;
import com.dotodo.account.infrastructure.KakaoOAuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    public record RegisterRequest(String username, String password, String displayName, Boolean remember) {}
    public record LoginRequest(String username, String password, Boolean remember) {}
    public record ProfileRequest(String username, String displayName, String currentPassword, String newPassword) {}
    public record WithdrawRequest(String confirmation, String password) {}
    public record DesktopExchangeRequest(String ticket) {}
    public record AccountResponse(String username, String displayName, boolean kakao, boolean remembered, String csrfToken, String token) {}

    private final AuthService auth;
    private final KakaoOAuthService kakao;
    private final String cookiePath;
    private final String frontendUrl;
    public AuthController(AuthService auth, KakaoOAuthService kakao,
        @Value("${dotodo.auth.cookie-path:/}") String cookiePath,
        @Value("${dotodo.auth.frontend-url:/}") String frontendUrl) {
        this.auth = auth;
        this.kakao = kakao;
        this.cookiePath = cookiePath;
        this.frontendUrl = frontendUrl;
    }

    @GetMapping("/config")
    public Map<String, Boolean> config() { return Map.of("kakaoEnabled", kakao.enabled()); }

    @PostMapping("/register") @ResponseStatus(HttpStatus.CREATED)
    public AccountResponse register(@RequestBody RegisterRequest input, HttpServletRequest request, HttpServletResponse response) {
        boolean remember = Boolean.TRUE.equals(input.remember());
        AuthService.Grant grant = auth.register(input.username(), input.password(), input.displayName(), remember);
        setCookie(request, response, grant.token(), remember);
        return account(grant, nativeClient(request));
    }

    @PostMapping("/login")
    public AccountResponse login(@RequestBody LoginRequest input, HttpServletRequest request, HttpServletResponse response) {
        boolean remember = Boolean.TRUE.equals(input.remember());
        AuthService.Grant grant = auth.login(input.username(), input.password(), remember);
        setCookie(request, response, grant.token(), remember);
        return account(grant, nativeClient(request));
    }

    @GetMapping("/me")
    public AccountResponse me(HttpServletRequest request) {
        Account current = auth.account(request);
        return new AccountResponse(current.getUsername(), current.getDisplayName(), current.getKakaoId() != null,
            auth.session(request).isRemembered(),
            auth.session(request).getCsrfToken(), null);
    }

    @PostMapping("/logout") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        auth.logout(request);
        clearCookie(request, response);
    }

    @PutMapping("/me")
    public AccountResponse update(@RequestBody ProfileRequest input, HttpServletRequest request, HttpServletResponse response) {
        Account current = auth.update(request, input.username(), input.displayName(), input.currentPassword(), input.newPassword());
        if (input.newPassword() != null && !input.newPassword().isBlank()) clearCookie(request, response);
        return new AccountResponse(current.getUsername(), current.getDisplayName(), current.getKakaoId() != null,
            auth.session(request).isRemembered(),
            input.newPassword() != null && !input.newPassword().isBlank() ? null : auth.session(request).getCsrfToken(), null);
    }

    @DeleteMapping("/me") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void withdraw(@RequestBody WithdrawRequest input, HttpServletRequest request, HttpServletResponse response) {
        auth.withdraw(request, input.confirmation(), input.password());
        clearCookie(request, response);
    }

    @GetMapping("/kakao/start")
    public void kakaoStart(@RequestParam(defaultValue = "false") boolean desktop,
        @RequestParam(defaultValue = "false") boolean mobile,
        HttpServletRequest request, HttpServletResponse response) throws IOException {
        String state = kakao.start(desktop ? "desktop" : mobile ? "mobile" : "web");
        ResponseCookie cookie = ResponseCookie.from("DOTODO_KAKAO_STATE", state)
            .httpOnly(true).secure(secure(request)).sameSite("Lax").path(cookiePath)
            .maxAge(Duration.ofMinutes(5)).build();
        response.addHeader("Set-Cookie", cookie.toString());
        response.sendRedirect(kakao.authorizeUrl(state));
    }

    @GetMapping("/kakao/callback")
    public void kakaoCallback(@RequestParam(required = false) String code,
        @RequestParam(required = false) String state,
        @RequestParam(required = false) String error,
        HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (error != null || code == null || state == null) {
            response.sendRedirect(frontendUrl + "?kakaoError=cancelled");
            return;
        }
        String cookieState = null;
        if (request.getCookies() != null) for (Cookie cookie : request.getCookies()) {
            if ("DOTODO_KAKAO_STATE".equals(cookie.getName())) cookieState = cookie.getValue();
        }
        if (cookieState == null || !MessageDigest.isEqual(
                cookieState.getBytes(StandardCharsets.UTF_8), state.getBytes(StandardCharsets.UTF_8))) {
            response.sendRedirect(frontendUrl + "?kakaoError=state");
            return;
        }
        String client = kakao.consumeState(state);
        KakaoOAuthService.Identity identity = kakao.exchange(code);
        Account account = auth.kakaoAccount(identity.id(), identity.nickname());
        clearKakaoCookie(request, response);
        if (!client.equals("web")) {
            String ticket = kakao.issueTicket(account.getId(), client);
            response.sendRedirect("dotodo://auth?ticket=" + ticket);
        } else {
            AuthService.Grant grant = auth.issue(account, true);
            setCookie(request, response, grant.token(), true);
            response.sendRedirect(frontendUrl);
        }
    }

    @PostMapping("/kakao/desktop-exchange")
    public AccountResponse desktopExchange(@RequestBody DesktopExchangeRequest input, HttpServletRequest request) {
        if (!nativeClient(request)) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN);
        String accountId = kakao.consumeTicket(input.ticket(), "desktop");
        return account(auth.issueForAccountId(accountId, true), true);
    }

    @PostMapping("/kakao/mobile-exchange")
    public AccountResponse mobileExchange(@RequestBody DesktopExchangeRequest input,
        HttpServletRequest request, HttpServletResponse response) {
        String accountId = kakao.consumeTicket(input.ticket(), "mobile");
        AuthService.Grant grant = auth.issueForAccountId(accountId, true);
        setCookie(request, response, grant.token(), true);
        return account(grant, false);
    }

    @PostMapping("/widget-token")
    public Map<String, String> widgetToken(HttpServletRequest request) {
        AuthService.Grant grant = auth.issue(auth.account(request), auth.session(request).isRemembered());
        return Map.of("token", grant.token(), "username", grant.account().getUsername());
    }

    private AccountResponse account(AuthService.Grant grant, boolean nativeClient) {
        Account current = grant.account();
        return new AccountResponse(current.getUsername(), current.getDisplayName(), current.getKakaoId() != null,
            grant.session().isRemembered(),
            grant.session().getCsrfToken(), nativeClient ? grant.token() : null);
    }

    private boolean nativeClient(HttpServletRequest request) {
        return "1".equals(request.getHeader("X-Dotodo-Native"));
    }

    private void setCookie(HttpServletRequest request, HttpServletResponse response, String token, boolean remember) {
        ResponseCookie cookie = ResponseCookie.from(AuthService.COOKIE_NAME, token)
            .httpOnly(true).secure(secure(request)).sameSite("Lax").path(cookiePath)
            .maxAge(remember ? Duration.ofDays(30) : Duration.ofSeconds(-1)).build();
        response.addHeader("Set-Cookie", cookie.toString());
        response.setHeader("Cache-Control", "no-store");
    }

    private void clearCookie(HttpServletRequest request, HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie.from(AuthService.COOKIE_NAME, "")
            .httpOnly(true).secure(secure(request)).sameSite("Lax").path(cookiePath)
            .maxAge(Duration.ZERO).build();
        response.addHeader("Set-Cookie", cookie.toString());
        response.setHeader("Cache-Control", "no-store");
    }

    private void clearKakaoCookie(HttpServletRequest request, HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie.from("DOTODO_KAKAO_STATE", "")
            .httpOnly(true).secure(secure(request)).sameSite("Lax").path(cookiePath)
            .maxAge(Duration.ZERO).build();
        response.addHeader("Set-Cookie", cookie.toString());
    }

    private boolean secure(HttpServletRequest request) {
        return request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"));
    }
}
