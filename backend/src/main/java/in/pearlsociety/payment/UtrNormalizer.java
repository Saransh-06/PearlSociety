package in.pearlsociety.payment;

import java.util.Locale;

public final class UtrNormalizer {
    private UtrNormalizer() {}

    public static String normalize(String raw) {
        if (raw == null) return null;
        String normalized = raw.replaceAll("[\\s\\-_]+", "").trim().toUpperCase(Locale.ROOT);
        return normalized.isEmpty() ? null : normalized;
    }

    public static boolean isValidLength(String normalized) {
        return normalized != null && normalized.length() >= 6 && normalized.length() <= 32;
    }
}
