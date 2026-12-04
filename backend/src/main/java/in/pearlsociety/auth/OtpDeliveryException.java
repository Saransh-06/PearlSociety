package in.pearlsociety.auth;

/**
 * Thrown when SMTP delivery fails after bounded retries.
 * Intentionally distinct from {@link AuthException} so Spring's
 * {@code @Transactional(noRollbackFor = AuthException.class)} rolls back the pending OTP row.
 */
public class OtpDeliveryException extends RuntimeException {
    public OtpDeliveryException(String message) {
        super(message);
    }
}
