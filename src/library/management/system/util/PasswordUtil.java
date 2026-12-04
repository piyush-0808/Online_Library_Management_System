package library.management.system.util;

import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HexFormat;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.spec.InvalidKeySpecException;

/** Password hashing and verification using versioned schemes. */
public final class PasswordUtil {

    public static final String CURRENT_SCHEME = "PBKDF2WithHmacSHA256";
    public static final String LEGACY_SCHEME = "LEGACY_SHA256_SALT_PREFIX";
    public static final int CURRENT_ITERATIONS = 600_000;
    public static final int DERIVED_KEY_BITS = 256;

    private static final int SALT_LENGTH_BYTES = 16;
    private static final int MAX_ACCEPTED_ITERATIONS = 5_000_000;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    private PasswordUtil() {
        // Utility class
    }

    /** Creates a fresh hash with a random 128-bit salt and the current work factor. */
    public static PasswordHash hashPassword(String password) {
        if (password == null) throw new IllegalArgumentException("Password is required.");
        char[] chars = password.toCharArray();
        try { return hashPassword(chars); }
        finally { Arrays.fill(chars, '\0'); }
    }

    public static PasswordHash hashPassword(char[] password) {
        String salt = generateSalt();
        String hash = hashPassword(password, salt, CURRENT_ITERATIONS);
        return new PasswordHash(hash, salt, CURRENT_SCHEME, CURRENT_ITERATIONS);
    }

    /** Creates a fresh, cryptographically random 128-bit salt encoded as lowercase hex. */
    public static String generateSalt() {
        byte[] salt = new byte[SALT_LENGTH_BYTES];
        SECURE_RANDOM.nextBytes(salt);
        try {
            return HEX.formatHex(salt);
        } finally {
            Arrays.fill(salt, (byte) 0);
        }
    }

    /** Compatibility overload using the current PBKDF2 settings. */
    public static String hashPassword(String password, String salt) {
        return hashPassword(password, salt, CURRENT_ITERATIONS);
    }

    /** Derives a 256-bit PBKDF2 hash for a supplied salt and iteration count. */
    public static String hashPassword(String password, String salt, int iterations) {
        if (password == null) throw new IllegalArgumentException("Password and salt are required.");
        char[] chars = password.toCharArray();
        try { return hashPassword(chars, salt, iterations); }
        finally { Arrays.fill(chars, '\0'); }
    }

    public static String hashPassword(char[] password, String salt, int iterations) {
        if (password == null || salt == null || salt.isBlank()) {
            throw new IllegalArgumentException("Password and salt are required.");
        }
        if (iterations < 1 || iterations > MAX_ACCEPTED_ITERATIONS) {
            throw new IllegalArgumentException("PBKDF2 iteration count is outside the supported range.");
        }

        byte[] saltBytes = decodeHex(salt);
        if (saltBytes.length != SALT_LENGTH_BYTES) {
            Arrays.fill(saltBytes, (byte) 0);
            throw new IllegalArgumentException("Password salt must be 16 bytes.");
        }

        PBEKeySpec keySpec = new PBEKeySpec(
                password, saltBytes, iterations, DERIVED_KEY_BITS);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance(CURRENT_SCHEME);
            byte[] derived = factory.generateSecret(keySpec).getEncoded();
            try {
                return HEX.formatHex(derived);
            } finally {
                Arrays.fill(derived, (byte) 0);
            }
        } catch (NoSuchAlgorithmException | InvalidKeySpecException ex) {
            throw new IllegalStateException("PBKDF2WithHmacSHA256 is unavailable.", ex);
        } finally {
            keySpec.clearPassword();
            Arrays.fill(saltBytes, (byte) 0);
        }
    }

    /** Verifies a hash using the explicitly stored scheme and work factor. */
    public static boolean verifyPassword(
            String password,
            String salt,
            String expectedHash,
            String scheme,
            int iterations) {
        if (password == null) return false;
        char[] chars = password.toCharArray();
        try { return verifyPassword(chars, salt, expectedHash, scheme, iterations); }
        finally { Arrays.fill(chars, '\0'); }
    }

    public static boolean verifyPassword(
            char[] password, String salt, String expectedHash,
            String scheme, int iterations) {
        if (password == null || salt == null || expectedHash == null || scheme == null) {
            return false;
        }

        if (LEGACY_SCHEME.equals(scheme)) {
            return verifyLegacySha256(password, salt, expectedHash);
        }
        if (!CURRENT_SCHEME.equals(scheme)
                || iterations < 1 || iterations > MAX_ACCEPTED_ITERATIONS) {
            return false;
        }

        try {
            byte[] expected = decodeHex(expectedHash);
            if (expected.length != DERIVED_KEY_BITS / Byte.SIZE) {
                Arrays.fill(expected, (byte) 0);
                return false;
            }
            byte[] actual = decodeHex(hashPassword(password, salt, iterations));
            try {
                return MessageDigest.isEqual(actual, expected);
            } finally {
                Arrays.fill(actual, (byte) 0);
                Arrays.fill(expected, (byte) 0);
            }
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    /** Compatibility overload using the current PBKDF2 settings. */
    public static boolean verifyPassword(String password, String salt, String expectedHash) {
        return verifyPassword(
                password, salt, expectedHash, CURRENT_SCHEME, CURRENT_ITERATIONS);
    }

    /** True for a valid legacy hash or a PBKDF2 hash below the current work factor. */
    public static boolean needsUpgrade(String scheme, int iterations) {
        return LEGACY_SCHEME.equals(scheme)
                || (CURRENT_SCHEME.equals(scheme) && iterations < CURRENT_ITERATIONS);
    }

    private static boolean verifyLegacySha256(
            String password, String salt, String expectedHash) {
        if (password == null) return false;
        char[] chars = password.toCharArray();
        try { return verifyLegacySha256(chars, salt, expectedHash); }
        finally { Arrays.fill(chars, '\0'); }
    }

    private static boolean verifyLegacySha256(
            char[] password, String salt, String expectedHash) {
        try {
            byte[] expected = decodeHex(expectedHash);
            if (expected.length != 32) {
                Arrays.fill(expected, (byte) 0);
                return false;
            }
            byte[] saltBytes = salt.getBytes(StandardCharsets.UTF_8);
            ByteBuffer encoded = StandardCharsets.UTF_8.newEncoder()
                    .encode(CharBuffer.wrap(password));
            byte[] input = new byte[saltBytes.length + encoded.remaining()];
            System.arraycopy(saltBytes, 0, input, 0, saltBytes.length);
            int passwordLength = encoded.remaining();
            encoded.get(input, saltBytes.length, passwordLength);
            if (encoded.hasArray()) {
                Arrays.fill(encoded.array(), (byte) 0);
            }
            Arrays.fill(saltBytes, (byte) 0);
            byte[] actual = MessageDigest.getInstance("SHA-256").digest(input);
            Arrays.fill(input, (byte) 0);
            try {
                return MessageDigest.isEqual(actual, expected);
            } finally {
                Arrays.fill(actual, (byte) 0);
                Arrays.fill(expected, (byte) 0);
            }
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable.", ex);
        } catch (CharacterCodingException ex) {
            return false;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static byte[] decodeHex(String value) {
        try {
            return HEX.parseHex(value);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Password hash data is not valid hexadecimal.", ex);
        }
    }

    public record PasswordHash(
            String hash,
            String salt,
            String scheme,
            int iterations) { }
}
