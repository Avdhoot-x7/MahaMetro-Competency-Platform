package in.mahametro.competency.auth;

import java.security.SecureRandom;

/**
 * Enforces password complexity across self-service password change, admin resets,
 * and production bootstrap credentials.
 */
public final class PasswordPolicy {

    private static final String UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final String LOWER = "abcdefghijkmnopqrstuvwxyz";
    private static final String DIGITS = "23456789";
    private static final String SPECIAL = "@#$%&*!?";
    private static final String ALL = UPPER + LOWER + DIGITS + SPECIAL;
    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordPolicy() {
    }

    /** Returns null if compliant, or a human-readable validation error message. */
    public static String validate(String raw) {
        if (raw == null || raw.length() < 10) {
            return "Password must be at least 10 characters long.";
        }
        boolean hasUpper = false, hasLower = false, hasDigit = false, hasSpecial = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isUpperCase(c)) hasUpper = true;
            else if (Character.isLowerCase(c)) hasLower = true;
            else if (Character.isDigit(c)) hasDigit = true;
            else if (!Character.isWhitespace(c)) hasSpecial = true;
        }
        if (!hasUpper || !hasLower || !hasDigit || !hasSpecial) {
            return "Password must include uppercase, lowercase, digit, and special characters (min 10 chars).";
        }
        return null;
    }

    public static boolean isStrong(String raw) {
        return validate(raw) == null;
    }

    public static String generateStrongTempPassword() {
        char[] out = new char[12];
        out[0] = UPPER.charAt(RANDOM.nextInt(UPPER.length()));
        out[1] = LOWER.charAt(RANDOM.nextInt(LOWER.length()));
        out[2] = DIGITS.charAt(RANDOM.nextInt(DIGITS.length()));
        out[3] = SPECIAL.charAt(RANDOM.nextInt(SPECIAL.length()));
        for (int i = 4; i < out.length; i++) {
            out[i] = ALL.charAt(RANDOM.nextInt(ALL.length()));
        }
        for (int i = out.length - 1; i > 0; i--) {
            int j = RANDOM.nextInt(i + 1);
            char tmp = out[i];
            out[i] = out[j];
            out[j] = tmp;
        }
        return new String(out);
    }
}
