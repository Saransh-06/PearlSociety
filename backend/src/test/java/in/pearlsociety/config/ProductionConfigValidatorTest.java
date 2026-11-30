package in.pearlsociety.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class ProductionConfigValidatorTest {

    @Test
    void afterPropertiesSet_missingSettings_throwsWithoutPrintingValues() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("pearl.auth.jwt-secret", "short-secret-value")
                .withProperty("pearl.auth.otp-pepper", "short")
                .withProperty("pearl.storage.provider", "local")
                .withProperty("pearl.auth.refresh-cookie-secure", "false")
                .withProperty("pearl.cors.allowed-origins", "*");

        ProductionConfigValidator validator = new ProductionConfigValidator(env);
        IllegalStateException ex = assertThrows(IllegalStateException.class, validator::afterPropertiesSet);
        String msg = ex.getMessage();
        assertTrue(msg.contains("JWT_SECRET"));
        assertTrue(msg.contains("OTP_PEPPER"));
        assertTrue(msg.contains("GCS_BUCKET"));
        assertTrue(msg.contains("DB_PASSWORD"));
        assertTrue(msg.contains("SMTP_PASSWORD"));
        assertFalse(msg.contains("short-secret-value"));
    }

    @Test
    void afterPropertiesSet_validCloudSettings_passes() {
        String validJwt = Base64.getEncoder().encodeToString(new byte[32]);
        MockEnvironment env = new MockEnvironment()
                .withProperty("pearl.auth.jwt-secret", validJwt)
                .withProperty("pearl.auth.otp-pepper", "0123456789abcdef0123456789abcdef")
                .withProperty("DB_HOST", "10.0.0.5")
                .withProperty("spring.datasource.username", "pearl_app")
                .withProperty("spring.datasource.password", "super-secret-db-pass")
                .withProperty("spring.mail.username", "noreply@pearlsociety.in")
                .withProperty("spring.mail.password", "app-password-placeholder")
                .withProperty("pearl.auth.email-from", "noreply@pearlsociety.in")
                .withProperty("pearl.storage.provider", "gcs")
                .withProperty("pearl.storage.bucket", "pearl-society-proofs-prod")
                .withProperty("pearl.auth.refresh-cookie-secure", "true")
                .withProperty("pearl.cors.allowed-origins", "https://pearlsociety.in");

        ProductionConfigValidator validator = new ProductionConfigValidator(env);
        assertDoesNotThrow(validator::afterPropertiesSet);
    }
}
