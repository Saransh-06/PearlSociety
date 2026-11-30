package in.pearlsociety.config;

import io.jsonwebtoken.io.Decoders;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Fails startup fast in the {@code cloud} profile if required production secrets,
 * database settings, private GCS bucket, or secure cookie/CORS settings are missing.
 * Never logs or includes secret values in error messages.
 */
@Component
@Profile("cloud")
public class ProductionConfigValidator implements InitializingBean {

    private final Environment env;

    public ProductionConfigValidator(Environment env) {
        this.env = env;
    }

    @Override
    public void afterPropertiesSet() {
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

        requireNonBlank("SMTP_USERNAME", env.getProperty("spring.mail.username", ""), errors);
        requireNonBlank("SMTP_PASSWORD", env.getProperty("spring.mail.password", ""), errors);
        requireNonBlank("SMTP_FROM", env.getProperty("pearl.auth.email-from", ""), errors);

        String storageProvider = env.getProperty("pearl.storage.provider", "");
        if (!"gcs".equalsIgnoreCase(storageProvider)) {
            errors.add("PROOF_STORAGE_PROVIDER (must be 'gcs' in cloud profile)");
        }
        requireNonBlank("GCS_BUCKET", env.getProperty("pearl.storage.bucket", ""), errors);

        boolean secureCookie = Boolean.parseBoolean(env.getProperty("pearl.auth.refresh-cookie-secure", "false"));
        if (!secureCookie) {
            errors.add("REFRESH_COOKIE_SECURE (must be true in cloud profile)");
        }

        String corsOrigins = env.getProperty("pearl.cors.allowed-origins", "");
        if (corsOrigins.isBlank() || corsOrigins.contains("*")) {
            errors.add("CORS_ALLOWED_ORIGINS (must be explicit non-wildcard origin(s))");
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
