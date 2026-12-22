package dev.tearsmilk.prisonyfy.auth;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

public final class Passwords {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALGO = "PBKDF2WithHmacSHA256";

    private Passwords() {
    }

    public static String hash(String password, int iterations) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        byte[] dk = derive(password, salt, iterations);
        Base64.Encoder b = Base64.getEncoder();
        return "pbkdf2$" + iterations + "$" + b.encodeToString(salt) + "$" + b.encodeToString(dk);
    }

    public static boolean verify(String password, String stored) {
        if (password == null || stored == null) {
            return false;
        }
        String[] parts = stored.split("\\$");
        if (parts.length != 4 || !parts[0].equals("pbkdf2")) {
            return false;
        }
        try {
            int it = Integer.parseInt(parts[1]);
            Base64.Decoder d = Base64.getDecoder();
            byte[] salt = d.decode(parts[2]);
            byte[] expected = d.decode(parts[3]);
            return MessageDigest.isEqual(expected, derive(password, salt, it));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static byte[] derive(String password, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, 256);
        try {
            return SecretKeyFactory.getInstance(ALGO).generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        } finally {
            spec.clearPassword();
        }
    }

    public static String problem(String password, String name, int min, int max) {
        if (password.length() < min) {
            return "password-short";
        }
        if (password.length() > max) {
            return "password-long";
        }
        if (password.equalsIgnoreCase(name)) {
            return "password-name";
        }
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (c < 33 || c > 126) {
                return "password-chars";
            }
        }
        return null;
    }
}
