package com.dotodo.account.infrastructure;

import com.dotodo.account.application.AuthService;
import com.dotodo.account.application.port.KakaoUnlinker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class KakaoOAuthService implements KakaoUnlinker {
    public record Identity(String id, String nickname) {}
    private final KakaoAttemptRepository attempts;
    private final DesktopTicketRepository tickets;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
        .followRedirects(HttpClient.Redirect.NEVER).build();
    private final SecureRandom random = new SecureRandom();
    private final String clientId;
    private final String clientSecret;
    private final String redirectUri;
    private final String adminKey;

    public KakaoOAuthService(KakaoAttemptRepository attempts, DesktopTicketRepository tickets, ObjectMapper mapper,
        @Value("${dotodo.kakao.client-id:}") String clientId,
        @Value("${dotodo.kakao.client-secret:}") String clientSecret,
        @Value("${dotodo.kakao.redirect-uri:}") String redirectUri,
        @Value("${dotodo.kakao.admin-key:}") String adminKey) {
        this.attempts = attempts; this.tickets = tickets; this.mapper = mapper;
        this.clientId = clientId; this.clientSecret = clientSecret;
        this.redirectUri = redirectUri; this.adminKey = adminKey;
    }

    public boolean enabled() {
        return !clientId.isBlank() && !clientSecret.isBlank() &&
            !redirectUri.isBlank() && !adminKey.isBlank();
    }

    @Transactional
    public String start(String client) {
        requireConfigured();
        if (!client.equals("web") && !client.equals("desktop") && !client.equals("mobile"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "로그인 방식을 확인해 주세요.");
        String state = randomToken();
        attempts.save(new KakaoAttempt(AuthService.hash(state), Instant.now().plusSeconds(300), client));
        return state;
    }

    public String authorizeUrl(String state) {
        return "https://kauth.kakao.com/oauth/authorize?response_type=code&client_id=" + enc(clientId)
            + "&redirect_uri=" + enc(redirectUri) + "&state=" + enc(state);
    }

    @Transactional
    public String consumeState(String state) {
        KakaoAttempt attempt = attempts.findById(AuthService.hash(state))
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "카카오 로그인 요청이 만료됐어요."));
        attempts.delete(attempt);
        if (!attempt.getExpiresAt().isAfter(Instant.now()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "카카오 로그인 요청이 만료됐어요.");
        return attempt.getClient();
    }

    public Identity exchange(String code) {
        requireConfigured();
        try {
            String body = "grant_type=authorization_code&client_id=" + enc(clientId)
                + "&client_secret=" + enc(clientSecret) + "&redirect_uri=" + enc(redirectUri)
                + "&code=" + enc(code);
            HttpRequest tokenRequest = HttpRequest.newBuilder(URI.create("https://kauth.kakao.com/oauth/token"))
                .timeout(Duration.ofSeconds(12)).header("Content-Type", "application/x-www-form-urlencoded;charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            HttpResponse<String> tokenResponse = http.send(tokenRequest, HttpResponse.BodyHandlers.ofString());
            if (tokenResponse.statusCode() != 200) throw new IllegalStateException("Kakao token request failed");
            String accessToken = mapper.readTree(tokenResponse.body()).path("access_token").asText();
            if (accessToken.isBlank()) throw new IllegalStateException("Kakao token missing");
            HttpRequest userRequest = HttpRequest.newBuilder(URI.create("https://kapi.kakao.com/v2/user/me"))
                .timeout(Duration.ofSeconds(12)).header("Authorization", "Bearer " + accessToken).GET().build();
            HttpResponse<String> userResponse = http.send(userRequest, HttpResponse.BodyHandlers.ofString());
            if (userResponse.statusCode() != 200) throw new IllegalStateException("Kakao user request failed");
            JsonNode user = mapper.readTree(userResponse.body());
            String id = user.path("id").asText();
            if (!id.matches("[0-9]+")) throw new IllegalStateException("Kakao user ID missing");
            String nickname = user.path("kakao_account").path("profile").path("nickname").asText();
            if (nickname.isBlank()) nickname = user.path("properties").path("nickname").asText();
            if (nickname.isBlank()) nickname = "카카오 사용자";
            return new Identity(id, nickname.substring(0, Math.min(40, nickname.length())));
        } catch (Exception error) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "카카오 로그인에 실패했어요. 다시 시도해 주세요.");
        }
    }

    @Transactional
    public String issueTicket(String accountId, String client) {
        String ticket = randomToken();
        tickets.save(new DesktopTicket(AuthService.hash(ticket), accountId, Instant.now().plusSeconds(120), client));
        return ticket;
    }

    @Transactional
    public String consumeTicket(String ticket, String client) {
        DesktopTicket saved = tickets.findById(AuthService.hash(ticket))
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "로그인 연결이 만료됐어요."));
        tickets.delete(saved);
        if (!saved.getExpiresAt().isAfter(Instant.now()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "로그인 연결이 만료됐어요.");
        if (!saved.getClient().equals(client))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "로그인 연결 방식이 일치하지 않아요.");
        return saved.getAccountId();
    }

    @Override public void unlink(String kakaoId) {
        if (adminKey.isBlank())
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "카카오 계정 연결 해제를 설정해 주세요.");
        try {
            String body = "target_id_type=user_id&target_id=" + enc(kakaoId);
            HttpRequest request = HttpRequest.newBuilder(URI.create("https://kapi.kakao.com/v1/user/unlink"))
                .timeout(Duration.ofSeconds(12)).header("Authorization", "KakaoAK " + adminKey)
                .header("Content-Type", "application/x-www-form-urlencoded;charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            if (http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() != 200)
                throw new IllegalStateException("Kakao unlink failed");
        } catch (Exception error) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "카카오 연결 해제에 실패했어요. 다시 시도해 주세요.");
        }
    }

    private void requireConfigured() {
        if (!enabled()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "카카오 로그인이 아직 설정되지 않았어요.");
    }
    private String randomToken() {
        byte[] bytes = new byte[32]; random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    private String enc(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
}
