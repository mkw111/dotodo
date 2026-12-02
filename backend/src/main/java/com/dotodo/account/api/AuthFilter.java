package com.dotodo.account.api;

import com.dotodo.account.application.AuthService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class AuthFilter extends OncePerRequestFilter {
    private final AuthService auth;
    public AuthFilter(AuthService auth) { this.auth = auth; }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !path.startsWith("/api/") || path.equals("/api/health") ||
            path.equals("/api/auth/login") || path.equals("/api/auth/register") ||
            path.equals("/api/auth/kakao/start") || path.equals("/api/auth/kakao/callback") ||
            path.equals("/api/auth/kakao/desktop-exchange") ||
            path.equals("/api/auth/kakao/mobile-exchange") || path.equals("/api/auth/config");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (auth.resolve(request).isEmpty()) {
            reject(response, 401, "로그인이 필요해요.");
            return;
        }
        String method = request.getMethod();
        boolean unsafe = !method.equals("GET") && !method.equals("HEAD") && !method.equals("OPTIONS");
        if (unsafe && !Boolean.TRUE.equals(request.getAttribute(AuthService.BEARER_ATTRIBUTE))) {
            String submitted = request.getHeader("X-Dotodo-CSRF");
            String expected = auth.session(request).getCsrfToken();
            if (submitted == null || !MessageDigest.isEqual(
                    submitted.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8))) {
                reject(response, 403, "보안 확인에 실패했어요. 새로고침 후 다시 시도해 주세요.");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private void reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write("{\"message\":\"" + message + "\"}");
    }
}
