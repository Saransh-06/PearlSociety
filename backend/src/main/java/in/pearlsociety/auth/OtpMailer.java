package in.pearlsociety.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Google SMTP transport for OTP emails (local / SMTP fallback).
 * Never logs recipient addresses, OTP codes, passwords, or raw mail exception bodies.
 */
@Component
@ConditionalOnProperty(name = "pearl.mail.provider", havingValue = "smtp", matchIfMissing = true)
public class OtpMailer implements EmailSender {
    private static final Logger log = LoggerFactory.getLogger(OtpMailer.class);
    private static final int MAX_TRANSIENT_RETRIES = 1;

    private final JavaMailSender mailSender;
    private final String from;
    private final long retryDelayMs;

    @Autowired
    public OtpMailer(JavaMailSender mailSender, @Value("${pearl.auth.email-from:}") String from) {
        this(mailSender, from, 150L);
    }

    OtpMailer(JavaMailSender mailSender, String from, long retryDelayMs) {
        this.mailSender = mailSender;
        this.from = from;
        this.retryDelayMs = Math.max(0L, retryDelayMs);
    }

    @Override
    public boolean isConfigured() {
        return from != null && !from.isBlank();
    }

    @Override
    public void send(String email, String code, String purpose) {
        String label = switch (purpose) {
            case "login" -> "sign-in";
            case "admin_login" -> "admin sign-in";
            case "password_reset" -> "admin password reset";
            default -> "email verification";
        };
        String text = "Your Pearl Society " + label
                + " code is " + code + ". It expires in 5 minutes. If you did not request it, ignore this email.";
        dispatchEmail(email, "Pearl Society verification code", text, purpose);
    }

    @Override
    public void sendTransactionalEmail(String toEmail, String subject, String textBody) {
        dispatchEmail(toEmail, subject, textBody, "transactional");
    }

    private void dispatchEmail(String email, String subject, String text, String purpose) {
        if (!isConfigured()) {
            throw new IllegalStateException("SMTP_FROM must be configured before sending email");
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(email);
        message.setSubject(subject);
        message.setText(text);

        int attempt = 0;
        while (true) {
            attempt++;
            try {
                mailSender.send(message);
                log.info("OTP email dispatched purpose={} attempt={}", purpose, attempt);
                return;
            } catch (MailAuthenticationException authEx) {
                log.error("SMTP authentication failed purpose={} errorType={}",
                        purpose, authEx.getClass().getSimpleName());
                throw new OtpDeliveryException("Unable to send verification email right now. Please try again shortly.");
            } catch (MailException mailEx) {
                if (attempt <= MAX_TRANSIENT_RETRIES) {
                    log.warn("Transient SMTP delivery failure purpose={} attempt={} errorType={}; retrying",
                            purpose, attempt, mailEx.getClass().getSimpleName());
                    sleepQuietly();
                    continue;
                }
                log.error("SMTP delivery failed after retries purpose={} attempts={} errorType={}",
                        purpose, attempt, mailEx.getClass().getSimpleName());
                throw new OtpDeliveryException("Unable to send verification email right now. Please try again shortly.");
            }
        }
    }

    private void sleepQuietly() {
        if (retryDelayMs <= 0) return;
        try {
            Thread.sleep(retryDelayMs);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }
}
