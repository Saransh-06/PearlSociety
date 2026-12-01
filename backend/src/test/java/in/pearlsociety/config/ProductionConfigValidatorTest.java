package in.pearlsociety.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class ProductionConfigValidatorTest {

    @Test
    void validate_missingRequiredSettings_throwsWithoutPrintingValues() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("pearl.auth.jwt-secret", "short-secret-value")
                .withProperty("pearl.auth.otp-pepper", "short")
                .withProperty("pearl.storage.provider", "gcs")
                .withProperty("pearl.auth.refresh-cookie-secure", "false")
                .withProperty("pearl.cors.allowed-origins", "*");

        ProductionConfigValidator validator = new ProductionConfigValidator(env);
        IllegalStateException ex = assertThrows(IllegalStateException.class, validator::validate);
        String msg = ex.getMessage();
        assertTrue(msg.contains("JWT_SECRET"));
        assertTrue(msg.contains("OTP_PEPPER"));
        assertTrue(msg.contains("GCS_BUCKET"));
        assertTrue(msg.contains("DB_PASSWORD"));
        assertFalse(msg.contains("short-secret-value"));
    }

    @Test
    void validate_validCloudSettingsWithoutOptionalSmtpOrGemini_passes() {
        String validJwt = Base64.getEncoder().encodeToString(new byte[32]);
        MockEnvironment env = new MockEnvironment()
                .withProperty("pearl.auth.jwt-secret", validJwt)
                .withProperty("pearl.auth.otp-pepper", "0123456789abcdef0123456789abcdef")
                .withProperty("DB_HOST", "10.0.0.5")
                .withProperty("spring.datasource.username", "pearl_app")
                .withProperty("spring.datasource.password", "super-secret-db-pass")
                .withProperty("pearl.storage.provider", "local")
                .withProperty("pearl.auth.refresh-cookie-secure", "true")
                .withProperty("pearl.cors.allowed-origins", "https://pearlsociety.in");

        ProductionConfigValidator validator = new ProductionConfigValidator(env);
        assertDoesNotThrow(validator::validate);
    }
}
