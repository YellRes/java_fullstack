package com.yellres.biliscout.controller;

import com.yellres.biliscout.common.Result;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;

@RestController
@RequestMapping("/api/account")
class AccountController {
    private static final String SESSION_COOKIE = "BS_SESSION";
    private static final String TOKEN_PATTERN = "[A-Za-z0-9_-]{43}";
    private static final String INVALID_CREDENTIALS = "用户名或密码不正确。";
    private static final int MIN_PASSWORD_LENGTH = 5;
    private static final Duration SESSION_AGE = Duration.ofDays(7);
    private static final SecureRandom RANDOM = new SecureRandom();

    record Profile(long id, String name) {}
    record Credentials(@NotBlank(message = "请输入用户名") @Size(max = 60, message = "用户名最多 60 个字符")
                       String name,
                       @NotNull(message = "请输入密码") @Size(min = 1, max = 128, message = "密码长度须为 1 到 128 个字符")
                       String password) {
        Credentials {
            if (name != null) name = name.strip();
        }
    }

    record Activation(@NotNull @Valid Credentials credentials,
                      @NotBlank @Pattern(regexp = TOKEN_PATTERN, message = "激活码格式不正确") String code) {
        Activation {
            if (code != null) code = code.strip();
        }
    }

    private record Account(Profile profile, String passwordHash) {}
    private record Session(Profile profile, String token) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final AccountPasswords passwords;
    private final AccountRateLimit rateLimit;

    AccountController(JdbcTemplate jdbc, TransactionTemplate transactions,
                      AccountPasswords passwords, AccountRateLimit rateLimit) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.passwords = passwords;
        this.rateLimit = rateLimit;
    }

    @GetMapping
    Result<Profile> current(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return new Result<>(0, "success", profile(cookie(request, SESSION_COOKIE)));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    Result<Profile> signIn(@Valid @RequestBody Credentials input,
                           HttpServletRequest request, HttpServletResponse response) {
        checkCredentialRequest(input, request, response);
        Account account = findAccount(input.name());
        if (!passwords.matches(input.password(), account == null ? null : account.passwordHash())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS);
        }
        pruneExpiredSessions();
        Session session = transactions.execute(status -> startSession(account.profile(), request));
        return sendSession(session, request, response);
    }

    @PostMapping(path = "/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    Result<Profile> register(@Valid @RequestBody Credentials input,
                             HttpServletRequest request, HttpServletResponse response) {
        checkCredentialRequest(input, request, response);
        String passwordHash = newPasswordHash(input.password());
        pruneExpiredSessions();
        Session session = transactions.execute(status -> {
            try {
                jdbc.update("INSERT INTO scout_account (display_name, password_hash) VALUES (?, ?)",
                        input.name(), passwordHash);
            } catch (DuplicateKeyException e) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "该用户名已被使用。");
            }
            return startSession(findAccount(input.name()).profile(), request);
        });
        response.setStatus(HttpStatus.CREATED.value());
        return sendSession(session, request, response);
    }

    @PostMapping(path = "/activate", consumes = MediaType.APPLICATION_JSON_VALUE)
    Result<Profile> activate(@Valid @RequestBody Activation input,
                             HttpServletRequest request, HttpServletResponse response) {
        Credentials credentials = input.credentials();
        checkCredentialRequest(credentials, request, response);
        String passwordHash = newPasswordHash(credentials.password());
        pruneExpiredSessions();
        Session session = transactions.execute(status -> {
            Account account = findAccount(credentials.name());
            if (account == null || account.passwordHash() != null) throw invalidActivation();

            long accountId = account.profile().id();
            int consumed = jdbc.update("""
                    DELETE FROM scout_account_activation WHERE account_id = ? AND token_hash = ? AND expires_at > ?
                    """, accountId, hash(input.code()), Timestamp.from(Instant.now()));
            if (consumed != 1) throw invalidActivation();
            int updated = jdbc.update("""
                    UPDATE scout_account SET password_hash = ? WHERE id = ? AND password_hash IS NULL
                    """, passwordHash, accountId);
            if (updated != 1) throw invalidActivation();

            jdbc.update("DELETE FROM scout_session WHERE account_id = ?", accountId);
            return startSession(account.profile(), request);
        });
        return sendSession(session, request, response);
    }

    private void checkCredentialRequest(Credentials input, HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        if (!secure(request) && !directLocal(request)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请使用 HTTPS 地址登录。");
        }
        rateLimit.check(request.getRemoteAddr(), input.name());
    }

    private String newPasswordHash(String password) {
        if (password.isBlank() || password.codePointCount(0, password.length()) < MIN_PASSWORD_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "请输入至少 " + MIN_PASSWORD_LENGTH + " 个字符的密码。");
        }
        return passwords.encode(password);
    }

    private Account findAccount(String name) {
        return jdbc.query("""
                SELECT id, display_name, password_hash FROM scout_account WHERE display_name = ?
                """, (row, i) -> new Account(new Profile(row.getLong(1), row.getString(2)), row.getString(3)),
                name).stream().findFirst().orElse(null);
    }

    private void pruneExpiredSessions() {
        jdbc.update("DELETE FROM scout_session WHERE expires_at <= ?", Timestamp.from(Instant.now()));
    }

    private Session startSession(Profile account, HttpServletRequest request) {
        deleteSession(cookie(request, SESSION_COOKIE));
        Instant now = Instant.now();
        String token = randomToken();
        jdbc.update("""
                INSERT INTO scout_session (token_hash, account_id, expires_at, credential_verified)
                VALUES (?, ?, ?, TRUE)
                """, hash(token), account.id(), Timestamp.from(now.plus(SESSION_AGE)));
        return new Session(account, token);
    }

    private static Result<Profile> sendSession(Session session, HttpServletRequest request, HttpServletResponse response) {
        Objects.requireNonNull(session);
        setCookie(response, request, SESSION_COOKIE, session.token(), SESSION_AGE);
        return new Result<>(0, "success", session.profile());
    }

    private static ResponseStatusException invalidActivation() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "用户名或激活码无效，或者激活码已过期。");
    }

    @PostMapping("/logout")
    Result<Void> signOut(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        deleteSession(cookie(request, SESSION_COOKIE));
        setCookie(response, request, SESSION_COOKIE, "", Duration.ZERO);
        return new Result<>(0, "success", null);
    }

    long requireAccount(HttpServletRequest request) {
        Profile account = profile(cookie(request, SESSION_COOKIE));
        if (account == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请先登录。");
        return account.id();
    }

    private static String cookie(HttpServletRequest request, String name) {
        if (!secure(request) && !directLocal(request)) return null;
        String expected = secure(request) ? "__Host-" + name : name;
        if (request.getCookies() != null) {
            for (var cookie : request.getCookies()) {
                if (expected.equals(cookie.getName())) return cookie.getValue();
            }
        }
        return null;
    }

    private static boolean directLocal(HttpServletRequest request) {
        return switch (request.getServerName().toLowerCase(Locale.ROOT)) {
            case "localhost", "127.0.0.1", "::1", "[::1]" ->
                    request.getHeader("X-Forwarded-For") == null && request.getHeader("X-Forwarded-Host") == null;
            default -> false;
        };
    }

    private static boolean secure(HttpServletRequest request) {
        return request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"));
    }

    private Profile profile(String session) {
        if (!validToken(session)) return null;
        return jdbc.query("""
                SELECT a.id, a.display_name
                FROM scout_session s JOIN scout_account a ON a.id = s.account_id
                WHERE s.token_hash = ? AND s.expires_at > ? AND s.credential_verified = TRUE
                  AND a.password_hash IS NOT NULL
                """, (row, i) -> new Profile(row.getLong(1), row.getString(2)),
                hash(session), Timestamp.from(Instant.now())).stream().findFirst().orElse(null);
    }

    private void deleteSession(String session) {
        if (validToken(session)) jdbc.update("DELETE FROM scout_session WHERE token_hash = ?", hash(session));
    }

    private static void setCookie(HttpServletResponse response, HttpServletRequest request,
                                  String name, String token, Duration maxAge) {
        boolean secure = secure(request);
        response.addHeader("Set-Cookie", ResponseCookie.from(secure ? "__Host-" + name : name, token)
                .httpOnly(true).secure(secure)
                .sameSite("Strict").path("/").maxAge(maxAge).build().toString());
    }

    private static boolean validToken(String token) {
        return token != null && token.matches(TOKEN_PATTERN);
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
