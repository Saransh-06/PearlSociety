package in.pearlsociety.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Brevo HTTPS transactional email adapter for OTP delivery.
 * Never logs API keys, recipient emails, OTP codes, or full provider payloads.
 */
@Component
@ConditionalOnProperty(name = "pearl.mail.provider", havingValue = "brevo")
public class BrevoEmailSender implements EmailSender {
    private static final Logger log = LoggerFactory.getLogger(BrevoEmailSender.class);
    private static final int MAX_TRANSIENT_RETRIES = 1;

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String apiKey;
    private final String senderEmail;
    private final String senderName;
    private final String endpoint;
    private final int timeoutSeconds;
    private final long retryDelayMs;

    @Autowired
    public BrevoEmailSender(
            ObjectMapper objectMapper,
            @Value("${pearl.mail.brevo.api-key:}") String apiKey,
            @Value("${pearl.mail.brevo.sender-email:}") String senderEmail,
            @Value("${pearl.mail.brevo.sender-name:Pearl Society}") String senderName,
            @Value("${pearl.mail.brevo.endpoint:https://api.brevo.com/v3/smtp/email}") String endpoint,
            @Value("${pearl.mail.brevo.timeout-seconds:10}") int timeoutSeconds) {
        this(objectMapper,
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(),
                apiKey, senderEmail, senderName, endpoint, timeoutSeconds, 200L);
    }

    BrevoEmailSender(
            ObjectMapper objectMapper,
            HttpClient httpClient,
            String apiKey,
            String senderEmail,
            String senderName,
            String endpoint,
            int timeoutSeconds,
            long retryDelayMs) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.senderEmail = senderEmail == null ? "" : senderEmail.trim();
        this.senderName = (senderName == null || senderName.isBlank()) ? "Pearl Society" : senderName.trim();
        this.endpoint = (endpoint == null || endpoint.isBlank())
                ? "https://api.brevo.com/v3/smtp/email"
                : endpoint.trim();
        this.timeoutSeconds = Math.max(2, timeoutSeconds);
        this.retryDelayMs = Math.max(0L, retryDelayMs);
    }

    @Override
    public boolean isConfigured() {
        return !apiKey.isBlank() && !senderEmail.isBlank();
    }

    @Override
    public void send(String email, String code, String purpose) {
        String label = switch (purpose) {
            case "login" -> "sign-in";
            case "admin_login" -> "admin sign-in";
            case "password_reset" -> "admin password reset";
            default -> "email verification";
        };
        String textContent = "Your Pearl Society " + label
                + " code is " + code + ". It expires in 5 minutes. If you did not request it, ignore this email.";
        dispatchEmail(email, "Pearl Society verification code", textContent, purpose);
    }

    @Override
    public void sendTransactionalEmail(String toEmail, String subject, String textBody) {
        dispatchEmail(toEmail, subject, textBody, "transactional");
    }

    private void dispatchEmail(String email, String subject, String textContent, String purpose) {
        if (!isConfigured()) {
            throw new IllegalStateException("BREVO_API_KEY and BREVO_SENDER_EMAIL must be configured before sending email");
        }

        String payload;
        try {
            payload = objectMapper.writeValueAsString(Map.of(
                    "sender", Map.of("name", senderName, "email", senderEmail),
                    "to", List.of(Map.of("email", email)),
                    "subject", subject,
                    "textContent", textContent));
        } catch (Exception e) {
            throw new OtpDeliveryException("Unable to send email right now. Please try again shortly.");
        }

        int attempt = 0;
        while (true) {
            attempt++;
            try {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(endpoint))
                        .timeout(Duration.ofSeconds(timeoutSeconds))
                        .header("api-key", apiKey)
                        .header("Content-Type", "application/json")
                        .header("Accept", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(payload))
                        .build();

                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                int status = response.statusCode();
                if (status >= 200 && status < 300) {
                    log.info("Brevo OTP email dispatched purpose={} attempt={} status={}", purpose, attempt, status);
                    return;
                }
                if (isRetryableStatus(status) && attempt <= MAX_TRANSIENT_RETRIES) {
                    log.warn("Transient Brevo failure purpose={} attempt={} status={}; retrying", purpose, attempt, status);
                    sleepQuietly();
                    continue;
                }
                log.error("Brevo email failed purpose={} attempt={} status={}", purpose, attempt, status);
                throw new OtpDeliveryException("Unable to send verification email right now. Please try again shortly.");
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new OtpDeliveryException("Unable to send verification email right now. Please try again shortly.");
            } catch (IOException ioe) {
                if (attempt <= MAX_TRANSIENT_RETRIES) {
                    log.warn("Transient Brevo IO failure purpose={} attempt={} errorType={}; retrying",
                            purpose, attempt, ioe.getClass().getSimpleName());
                    sleepQuietly();
                    continue;
                }
                log.error("Brevo email transport failed purpose={} attempts={} errorType={}",
                        purpose, attempt, ioe.getClass().getSimpleName());
                throw new OtpDeliveryException("Unable to send verification email right now. Please try again shortly.");
            }
        }
    }

    private static boolean isRetryableStatus(int status) {
        return status == 429 || status >= 500;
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
