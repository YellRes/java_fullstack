package com.yellres.biliscout.controller;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.concurrent.Semaphore;

@Component
class AccountPasswords {
    private static final int ITERATIONS = 600_000;
    private static final String ALGORITHM = "PBKDF2WithHmacSHA256";
    private static final HexFormat HEX = HexFormat.of();
    private final SecureRandom random = new SecureRandom();
    private final Semaphore workers = new Semaphore(4);
    private final String dummyHash = encode("unused account password");

    String encode(String password) {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        return HEX.formatHex(salt) + ":" + HEX.formatHex(derive(password, salt));
    }

    boolean matches(String password, String storedHash) {
        // Unknown and unactivated accounts take the same password-verification path.
        String[] parts = (storedHash == null ? dummyHash : storedHash).split(":", 2);
        byte[] actual = derive(password, HEX.parseHex(parts[0]));
        return MessageDigest.isEqual(actual, HEX.parseHex(parts[1])) && storedHash != null;
    }

    private byte[] derive(String password, byte[] salt) {
        if (!workers.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "登录请求过多，请稍后再试。");
        }
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256);
        try {
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not process an account password", e);
        } finally {
            spec.clearPassword();
            workers.release();
        }
    }
}
