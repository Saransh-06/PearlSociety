package in.pearlsociety.auth;

/**
 * Provider-agnostic OTP / transactional email sender abstraction.
 */
public interface EmailSender {
    void send(String email, String code, String purpose);
}
