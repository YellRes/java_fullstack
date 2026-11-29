package com.yellres.biliscout.controller;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;

@Component
public class LocalApiFilter extends OncePerRequestFilter {
    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]", "::1");
    private static final String AUTH_COOKIE = "BS_AUTH";
    private static final String AUTH_PATH = "/__biliscout_auth";
    private final boolean allowRemote;
    private final String accessPassword;
    private final String expectedCookieToken;

    public LocalApiFilter(
            @Value("${scout.allow-remote:false}") boolean allowRemote,
            @Value("${scout.access-password:}") String accessPassword) {
        this.allowRemote = allowRemote;
        this.accessPassword = accessPassword == null ? "" : accessPassword.strip();
        this.expectedCookieToken = this.accessPassword.isEmpty() ? "" : sha256("biliscout-auth:" + this.accessPassword);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String serverName = lower(request.getServerName());
        String forwardedHost = firstHost(request.getHeader("X-Forwarded-Host"));
        String origin = request.getHeader("Origin");
        String path = request.getRequestURI();

        if (AUTH_PATH.equals(path) && "POST".equalsIgnoreCase(request.getMethod())) {
            handleAuthSubmit(request, response, serverName, forwardedHost, origin);
            return;
        }

        if (!accessPassword.isEmpty() && !"/favicon.png".equals(path)
                && !isDirectLocal(request, serverName, forwardedHost, origin)) {
            if (!authorized(request)) {
                if (path.startsWith("/api/") || path.startsWith("/assets/")) {
                    response.setHeader("WWW-Authenticate", "Basic realm=\"BiliScout\", charset=\"UTF-8\"");
                    response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
                } else {
                    renderLoginPage(response, HttpServletResponse.SC_OK, false);
                }
                return;
            }
        }

        if (path.startsWith("/api/") && !allowedApiRequest(request, serverName, forwardedHost, origin)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        chain.doFilter(request, response);
    }

    private void handleAuthSubmit(HttpServletRequest request, HttpServletResponse response,
                                  String serverName, String forwardedHost, String origin) throws IOException {
        if ("cross-site".equalsIgnoreCase(request.getHeader("Sec-Fetch-Site"))
                || (origin != null && !originAllowed(origin, serverName, forwardedHost))) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        String submitted = extractPassword(request);
        if (accessPassword.isEmpty() || matchesPassword(submitted)) {
            if (!expectedCookieToken.isEmpty()) {
                boolean secure = request.isSecure()
                        || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"));
                String cookie = AUTH_COOKIE + "=" + expectedCookieToken
                        + "; Path=/; HttpOnly; SameSite=Lax; Max-Age=2592000"
                        + (secure ? "; Secure" : "");
                response.addHeader("Set-Cookie", cookie);
            }
            response.setStatus(HttpServletResponse.SC_SEE_OTHER);
            response.setHeader("Location", "/");
            return;
        }
        renderLoginPage(response, HttpServletResponse.SC_UNAUTHORIZED, true);
    }

    private String extractPassword(HttpServletRequest request) throws IOException {
        String param = request.getParameter("password");
        if (param != null) return param.strip();
        String body = new String(request.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        for (String pair : body.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String key = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                if ("password".equals(key)) {
                    return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8).strip();
                }
            }
        }
        return "";
    }

    private void renderLoginPage(HttpServletResponse response, int status, boolean invalid) throws IOException {
        response.setStatus(status);
        response.setContentType("text/html; charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        String errorBlock = invalid
                ? "<p class=\"err\" role=\"alert\">口令不正确，请重新输入。</p>"
                : "";
        response.getWriter().write("""
                <!doctype html>
                <html lang="zh-CN">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1">
                  <title>BiliScout · 访问验证</title>
                  <style>
                    * { box-sizing: border-box; }
                    body { margin: 0; min-height: 100dvh; display: grid; place-items: center; padding: 16px;
                      background: #f4f7f9; color: #1b2733; font: 15px/1.6 -apple-system, "PingFang SC", sans-serif; }
                    .card { width: 100%; max-width: 360px; background: #fff; border: 1px solid #dce4ea;
                      border-radius: 14px; padding: 24px; box-shadow: 0 2px 10px rgba(15, 23, 42, .05); }
                    .brand { display: flex; align-items: center; gap: 10px; margin-bottom: 14px; }
                    .logo { width: 36px; height: 36px; border-radius: 10px; background: #1a6d73; color: #fff;
                      display: grid; place-items: center; }
                    .tri { margin-left: 2px; border-style: solid; border-width: 5px 0 5px 9px;
                      border-color: transparent transparent transparent #fff; }
                    h1 { margin: 0; font-size: 18px; }
                    p.sub { margin: 0 0 16px; font-size: 13px; color: #5f6f7f; }
                    input { width: 100%; height: 42px; padding: 0 12px; border: 1px solid #cbd5e1; border-radius: 9px;
                      font-size: 15px; outline: none; }
                    input:focus { border-color: #1a6d73; box-shadow: 0 0 0 3px rgba(26, 109, 115, .15); }
                    button { margin-top: 12px; width: 100%; height: 42px; border: 0; border-radius: 9px;
                      background: #1a6d73; color: #fff; font-size: 15px; font-weight: 600; cursor: pointer; }
                    .err { margin: 10px 0 0; padding: 8px 10px; border-radius: 8px; background: #fffbeb;
                      border: 1px solid #fde68a; color: #92400e; font-size: 13px; }
                  </style>
                </head>
                <body>
                  <form class="card" method="post" action="/__biliscout_auth">
                    <div class="brand">
                      <span class="logo" aria-hidden="true"><span class="tri"></span></span>
                      <div><strong>BiliScout</strong><div style="font-size:12px;color:#5f6f7f">选购助手</div></div>
                    </div>
                    <h1>请输入访问口令</h1>
                    <p class="sub">当前为私人分享实例，验证一次后会自动记住。</p>
                    <input name="password" type="password" placeholder="输入访问口令" autocomplete="current-password" autofocus required>
                    """ + errorBlock + """
                    <button type="submit">进入工作台</button>
                  </form>
                </body>
                </html>
                """);
    }

    private boolean isDirectLocal(HttpServletRequest request, String serverName, String forwardedHost, String origin) {
        String forwardedFor = request.getHeader("X-Forwarded-For");
        return LOOPBACK.contains(serverName)
                && forwardedHost == null
                && (forwardedFor == null || forwardedFor.isBlank())
                && (origin == null || originAllowed(origin, serverName, null));
    }

    private boolean authorized(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (AUTH_COOKIE.equals(cookie.getName()) && cookie.getValue() != null
                        && MessageDigest.isEqual(
                                cookie.getValue().getBytes(StandardCharsets.UTF_8),
                                expectedCookieToken.getBytes(StandardCharsets.UTF_8))) {
                    return true;
                }
            }
        }
        String header = request.getHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Basic ", 0, 6)) return false;
        String decoded;
        try {
            byte[] bytes = Base64.getDecoder().decode(header.substring(6).trim());
            decoded = new String(bytes, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return false;
        }
        int colon = decoded.indexOf(':');
        return colon >= 0 && matchesPassword(decoded.substring(colon + 1));
    }

    private boolean matchesPassword(String candidate) {
        if (candidate == null) return false;
        return MessageDigest.isEqual(
                candidate.getBytes(StandardCharsets.UTF_8),
                accessPassword.getBytes(StandardCharsets.UTF_8));
    }

    private boolean allowedApiRequest(HttpServletRequest request, String serverName, String forwardedHost, String origin) {
        if ("cross-site".equalsIgnoreCase(request.getHeader("Sec-Fetch-Site"))) return false;
        if (!allowRemote && !LOOPBACK.contains(serverName)) return false;
        return origin == null || originAllowed(origin, serverName, forwardedHost);
    }

    private boolean originAllowed(String origin, String serverName, String forwardedHost) {
        try {
            URI uri = URI.create(origin);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if ((!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) || host == null) {
                return false;
            }
            String normalized = lower(host);
            if (!allowRemote) return LOOPBACK.contains(normalized);
            if (LOOPBACK.contains(normalized) && LOOPBACK.contains(serverName) && forwardedHost == null) {
                return true;
            }
            return normalized.equals(serverName) || normalized.equals(forwardedHost);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String firstHost(String header) {
        if (header == null || header.isBlank()) return null;
        String first = header.split(",", 2)[0].trim();
        if (first.startsWith("[")) {
            int end = first.indexOf(']');
            return end > 0 ? lower(first.substring(0, end + 1)) : null;
        }
        int colon = first.indexOf(':');
        return lower(colon >= 0 ? first.substring(0, colon) : first);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
