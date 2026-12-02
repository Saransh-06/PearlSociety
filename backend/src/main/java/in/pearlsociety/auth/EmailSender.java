package in.pearlsociety.auth;

/**
 * Provider-agnostic OTP / transactional email sender abstraction.
 */
public interface EmailSender {
    void send(String email, String code, String purpose);

    default boolean isConfigured() {
        return true;
    }

    default void sendTransactionalEmail(String toEmail, String subject, String textBody) {
        throw new IllegalStateException("Transactional email is not implemented by this sender");
    }
}
