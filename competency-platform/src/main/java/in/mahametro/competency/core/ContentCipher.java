package in.mahametro.competency.core;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Encrypts question wording, options and solutions before they reach the database (AES-256-GCM).
 *
 * A database copy, backup file or SQL console therefore shows only ciphertext. The key comes from the
 * {@code CONTENT_KEY} environment variable (32 random bytes, Base64) and must be stored apart from the
 * database backups: losing it makes the question bank unreadable.
 *
 * Stored values look like {@code enc:v1:<base64(iv | ciphertext | tag)>}. Values without that prefix are
 * read as plain text, so rows written before encryption was switched on keep working until they are
 * re-encrypted at start-up.
 */
@Component
public class ContentCipher {

    public static final String PREFIX = "enc:v1:";
    private static final Logger log = LoggerFactory.getLogger(ContentCipher.class);
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Shared with the JPA converter, which Hibernate creates outside Spring. */
    private static volatile SecretKeySpec activeKey;

    public ContentCipher(@Value("${app.content-key:}") String base64Key) {
        configure(base64Key);
    }

    /** Sets the key; a blank key turns encryption off (development without a key). */
    public static void configure(String base64Key) {
        if (base64Key == null || base64Key.isBlank()) {
            activeKey = null;
            log.warn("No CONTENT_KEY configured: question text is stored without encryption.");
            return;
        }
        byte[] raw = Base64.getDecoder().decode(base64Key.trim());
        if (raw.length != 32) {
            throw new IllegalStateException("CONTENT_KEY must be 32 bytes, Base64 encoded (openssl rand -base64 32).");
        }
        activeKey = new SecretKeySpec(raw, "AES");
    }

    public static boolean isEnabled() {
        return activeKey != null;
    }

    public static boolean isEncrypted(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    /** Short fingerprint of the key, safe to log, so operators can tell which key a server is using. */
    public static String keyFingerprint() {
        if (activeKey == null) {
            return "none";
        }
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(activeKey.getEncoded());
            return Base64.getEncoder().encodeToString(d).substring(0, 8);
        } catch (GeneralSecurityException e) {
            return "unknown";
        }
    }

    public static String encrypt(String plain) {
        if (plain == null || activeKey == null || isEncrypted(plain)) {
            return plain;
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, activeKey, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            ByteBuffer buf = ByteBuffer.allocate(iv.length + ct.length).put(iv).put(ct);
            return PREFIX + Base64.getEncoder().encodeToString(buf.array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not encrypt question content", e);
        }
    }

    public static String decrypt(String stored) {
        if (!isEncrypted(stored)) {
            return stored;
        }
        if (activeKey == null) {
            throw new IllegalStateException("Question content is encrypted but no CONTENT_KEY is configured.");
        }
        try {
            byte[] all = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, activeKey, new GCMParameterSpec(TAG_BITS, all, 0, IV_BYTES));
            byte[] pt = c.doFinal(all, IV_BYTES, all.length - IV_BYTES);
            return new String(pt, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Question content could not be decrypted: wrong CONTENT_KEY?", e);
        }
    }
}
