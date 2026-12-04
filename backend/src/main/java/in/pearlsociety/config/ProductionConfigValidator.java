package in.pearlsociety.config;

import io.jsonwebtoken.io.Decoders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Validates required {@code cloud} profile settings after Flyway and DataSource initialization
 * so missing optional integrations never obscure database or migration errors.
 * Never logs or includes secret values in error messages.
 */
@Component
@Profile("cloud")
public class ProductionConfigValidator implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ProductionConfigValidator.class);
    private final Environment env;

    public ProductionConfigValidator(Environment env) {
        this.env = env;
    }

    @Override
    public void run(ApplicationArguments args) {
        validate();
    }

    void validate() {
        List<String> errors = new ArrayList<>();

        String jwtSecret = env.getProperty("pearl.auth.jwt-secret", "");
        if (jwtSecret.isBlank()) {
            errors.add("JWT_SECRET (missing)");
        } else {
            try {
                byte[] decoded = Decoders.BASE64.decode(jwtSecret.trim());
                if (decoded.length < 32) {
                    errors.add("JWT_SECRET (must decode to at least 32 bytes)");
                }
            } catch (IllegalArgumentException | io.jsonwebtoken.io.DecodingException e) {
                errors.add("JWT_SECRET (must be valid Base64)");
            }
        }

        String otpPepper = env.getProperty("pearl.auth.otp-pepper", "");
        if (otpPepper.isBlank() || otpPepper.length() < 32) {
            errors.add("OTP_PEPPER (must be at least 32 characters)");
        }

        requireNonBlank("DB_HOST", env.getProperty("DB_HOST", ""), errors);
        requireNonBlank("DB_USER", env.getProperty("spring.datasource.username", ""), errors);
        requireNonBlank("DB_PASSWORD", env.getProperty("spring.datasource.password", ""), errors);

        String storageProvider = env.getProperty("pearl.storage.provider", "r2");
        if ("r2".equalsIgnoreCase(storageProvider)) {
            requireNonBlank("R2_BUCKET", env.getProperty("pearl.storage.r2.bucket", ""), errors);
            requireNonBlank("R2_ACCESS_KEY_ID", env.getProperty("pearl.storage.r2.access-key-id", ""), errors);
            requireNonBlank("R2_SECRET_ACCESS_KEY", env.getProperty("pearl.storage.r2.secret-access-key", ""), errors);
            String r2Endpoint = env.getProperty("pearl.storage.r2.endpoint", "");
            String r2AccountId = env.getProperty("pearl.storage.r2.account-id", "");
            if (r2Endpoint.isBlank() && r2AccountId.isBlank()) {
                errors.add("R2_ENDPOINT or R2_ACCOUNT_ID (missing)");
            }
        } else if ("gcs".equalsIgnoreCase(storageProvider)) {
            requireNonBlank("GCS_BUCKET", env.getProperty("pearl.storage.bucket", ""), errors);
        } else {
            log.warn("Cloud profile running with non-cloud proof storage provider={}", storageProvider);
        }

        boolean secureCookie = Boolean.parseBoolean(env.getProperty("pearl.auth.refresh-cookie-secure", "false"));
        if (!secureCookie) {
            errors.add("REFRESH_COOKIE_SECURE (must be true in cloud profile)");
        }

        String corsOrigins = env.getProperty("pearl.cors.allowed-origins", "");
        if (corsOrigins.isBlank() || corsOrigins.contains("*")) {
            errors.add("CORS_ALLOWED_ORIGINS (must be explicit non-wildcard origin(s))");
        }

        // Optional integrations: warn clearly without blocking DB/Flyway startup
        String mailProvider = env.getProperty("pearl.mail.provider", "brevo");
        if ("brevo".equalsIgnoreCase(mailProvider)) {
            if (env.getProperty("pearl.mail.brevo.api-key", "").isBlank()
                    || env.getProperty("pearl.mail.brevo.sender-email", "").isBlank()) {
                log.warn("Optional integration Brevo (BREVO_API_KEY/BREVO_SENDER_EMAIL) is not configured; OTP email delivery will fail with 503 until set.");
            }
        } else if (env.getProperty("spring.mail.username", "").isBlank()
                || env.getProperty("spring.mail.password", "").isBlank()
                || env.getProperty("pearl.auth.email-from", "").isBlank()) {
            log.warn("Optional integration SMTP (SMTP_USERNAME/SMTP_PASSWORD/SMTP_FROM) is not configured; OTP email delivery will fail with 503 until set.");
        }
        if (env.getProperty("pearl.ai.gemini-api-key", "").isBlank()) {
            log.warn("Optional integration GEMINI_API_KEY is not configured; proof uploads and ambiguous PDF rows will route to manual review.");
        }

        if (!errors.isEmpty()) {
            throw new IllegalStateException(
                    "Invalid cloud configuration; fix the following settings before startup: "
                            + String.join(", ", errors));
        }
    }

    private static void requireNonBlank(String name, String value, List<String> errors) {
        if (value == null || value.isBlank()) {
            errors.add(name + " (missing)");
        }
    }
}
