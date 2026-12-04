package in.pearlsociety.storage;

import in.pearlsociety.auth.AuthException;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * Detects supported MIME types strictly from file bytes (magic headers / UTF-8 text checks),
 * never trusting client-supplied Content-Type or file extensions.
 */
public final class FileSniffer {
    public static final int MAX_PROOF_BYTES = 5 * 1024 * 1024;      // 5 MB
    public static final int MAX_STATEMENT_BYTES = 10 * 1024 * 1024; // 10 MB

    private FileSniffer() {}

    public static String detectProofMimeType(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "EMPTY_FILE", "Uploaded file is empty");
        }
        if (bytes.length > MAX_PROOF_BYTES) {
            throw new AuthException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "Payment proof exceeds 5 MB limit");
        }
        if (isPng(bytes)) return "image/png";
        if (isJpeg(bytes)) return "image/jpeg";
        if (isWebp(bytes)) return "image/webp";
        if (isPdf(bytes)) return "application/pdf";
        throw new AuthException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "INVALID_MIME_TYPE",
                "Unsupported payment proof format. Allowed: PNG, JPEG, WEBP, PDF");
    }

    public static String detectBankStatementType(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "EMPTY_FILE", "Bank statement file is empty");
        }
        if (bytes.length > MAX_STATEMENT_BYTES) {
            throw new AuthException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "Bank statement exceeds 10 MB limit");
        }
        if (isPdf(bytes)) return "pdf";
        if (isZip(bytes)) return "xlsx";
        if (isPng(bytes)) return "png";
        if (isJpeg(bytes)) return "jpg";
        if (isWebp(bytes)) return "webp";
        if (isLegacyOle2(bytes)) {
            throw new AuthException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "INVALID_FORMAT",
                    "Legacy binary .xls spreadsheets are not supported; please export as .xlsx, .csv, or .pdf");
        }
        if (isTextCsv(bytes)) return "csv";
        throw new AuthException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "INVALID_FORMAT",
                "Unsupported bank statement format. Allowed: CSV, XLSX, PDF, PNG, JPEG, WEBP");
    }

    public static String mimeTypeForStatementSource(String sourceType) {
        return switch (sourceType) {
            case "pdf" -> "application/pdf";
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "png" -> "image/png";
            case "jpg" -> "image/jpeg";
            case "webp" -> "image/webp";
            case "csv" -> "text/csv";
            default -> "application/octet-stream";
        };
    }

    public static String extensionForMime(String mimeType) {
        return switch (mimeType) {
            case "image/png" -> "png";
            case "image/jpeg" -> "jpg";
            case "image/webp" -> "webp";
            case "application/pdf" -> "pdf";
            case "text/csv" -> "csv";
            default -> "bin";
        };
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static boolean isPng(byte[] b) {
        return b.length >= 8
                && (b[0] & 0xFF) == 0x89 && b[1] == 0x50 && b[2] == 0x4E && b[3] == 0x47
                && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A;
    }

    private static boolean isJpeg(byte[] b) {
        return b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF;
    }

    private static boolean isWebp(byte[] b) {
        return b.length >= 12
                && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P';
    }

    private static boolean isPdf(byte[] b) {
        return b.length >= 5 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F' && b[4] == '-';
    }

    private static boolean isZip(byte[] b) {
        return b.length >= 4 && b[0] == 'P' && b[1] == 'K' && b[2] == 0x03 && b[3] == 0x04;
    }

    private static boolean isLegacyOle2(byte[] b) {
        return b.length >= 8
                && (b[0] & 0xFF) == 0xD0 && (b[1] & 0xFF) == 0xCF
                && (b[2] & 0xFF) == 0x11 && (b[3] & 0xFF) == 0xE0;
    }

    private static boolean isTextCsv(byte[] b) {
        int checkLen = Math.min(b.length, 4096);
        for (int i = 0; i < checkLen; i++) {
            int c = b[i] & 0xFF;
            if (c == 0) return false; // binary NUL byte
        }
        String sample = new String(b, 0, checkLen, StandardCharsets.UTF_8);
        return sample.contains(",") || sample.contains("\n") || sample.contains(";") || sample.contains("\t");
    }
}
