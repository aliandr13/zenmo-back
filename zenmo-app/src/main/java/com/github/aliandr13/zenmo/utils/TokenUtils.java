package com.github.aliandr13.zenmo.utils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import lombok.experimental.UtilityClass;

/**
 * Random secret tokens (refresh tokens, links in emails). Only the hash of a token is stored.
 */
@UtilityClass
public class TokenUtils {

    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * Creates a random token, safe to use in a URL.
     *
     * @param bytes number of random bytes
     */
    public static String randomToken(int bytes) {
        byte[] random = new byte[bytes];
        RANDOM.nextBytes(random);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(random);
    }

    /**
     * SHA-256 of a token as lower-case hex. No salt or slow hash is needed: the tokens are random, not passwords.
     */
    public static String hash(String token) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
