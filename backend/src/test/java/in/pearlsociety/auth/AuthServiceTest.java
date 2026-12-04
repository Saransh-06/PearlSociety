package in.pearlsociety.auth;

import in.pearlsociety.auth.AuthDtos.SignupRequest;
import in.pearlsociety.auth.AuthDtos.VerifyOtpRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final String PEPPER = "test-otp-pepper-at-least-32-characters-long";

    @Mock
    private JdbcTemplate jdbc;
    @Mock
    private OtpMailer mailer;
    @Mock
    private JwtService jwtService;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(jdbc, mailer, jwtService, PEPPER, 7);
    }

    @Test
    void signup_newUser_issuesOtpAndSendsEmail() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(jdbc.queryForMap(contains("FROM email_otp_limits"), eq("alice@example.com"), eq("signup_verification")))
                .thenReturn(Map.of("window_started_at", Timestamp.valueOf(now), "request_count", 0));
        when(jdbc.queryForList(contains("FROM users WHERE normalized_email"), eq("alice@example.com")))
                .thenReturn(List.of(Map.of(
                        "id", 10L, "email", "alice@example.com", "normalized_email", "alice@example.com",
                        "full_name", "Alice", "email_verified", false, "account_status", "active")));

        authService.signup(new SignupRequest("Alice@Example.com", "Alice", "+919820012345"), "127.0.0.1");

        verify(mailer).send(eq("alice@example.com"), argThat(code -> code.matches("\\d{6}")), eq("signup_verification"));
    }

    @Test
    void signup_existingVerifiedUser_doesNotSendOtpAndDoesNotThrow() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(jdbc.update(contains("INSERT INTO users"), any(), any(), any(), any()))
                .thenThrow(new DuplicateKeyException("duplicate"));
        when(jdbc.queryForMap(contains("FROM email_otp_limits"), eq("alice@example.com"), eq("signup_verification")))
                .thenReturn(Map.of("window_started_at", Timestamp.valueOf(now), "request_count", 0));
        when(jdbc.queryForList(contains("FROM users WHERE normalized_email"), eq("alice@example.com")))
                .thenReturn(List.of(Map.of(
                        "id", 10L, "email", "alice@example.com", "normalized_email", "alice@example.com",
                        "full_name", "Alice", "email_verified", true, "account_status", "active")));

        assertDoesNotThrow(() ->
                authService.signup(new SignupRequest("alice@example.com", "Alice", null), "127.0.0.1"));
        verifyNoInteractions(mailer);
    }

    @Test
    void requestOtp_cooldownWithin60Seconds_throwsRateLimited() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(jdbc.queryForMap(contains("FROM email_otp_limits"), eq("alice@example.com"), eq("login")))
                .thenReturn(Map.of(
                        "window_started_at", Timestamp.valueOf(now.minusMinutes(2)),
                        "request_count", 1,
                        "last_requested_at", Timestamp.valueOf(now.minusSeconds(20))));

        AuthException ex = assertThrows(AuthException.class,
                () -> authService.requestOtp("alice@example.com", "login", "127.0.0.1"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.status());
        assertEquals("RATE_LIMITED", ex.code());
        verifyNoInteractions(mailer);
    }

    @Test
    void requestOtp_exceeding3RequestsInWindow_throwsRateLimited() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(jdbc.queryForMap(contains("FROM email_otp_limits"), eq("alice@example.com"), eq("login")))
                .thenReturn(Map.of(
                        "window_started_at", Timestamp.valueOf(now.minusMinutes(5)),
                        "request_count", 3,
                        "last_requested_at", Timestamp.valueOf(now.minusMinutes(2))));

        AuthException ex = assertThrows(AuthException.class,
                () -> authService.requestOtp("alice@example.com", "login", "127.0.0.1"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.status());
        assertEquals("RATE_LIMITED", ex.code());
    }

    @Test
    void verifyOtp_expiredCode_returnsOtpExpiredAndInvalidates() {
        LocalDateTime past = LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1);
        when(jdbc.queryForList(contains("FROM email_otps"), eq("alice@example.com"), eq("login")))
                .thenReturn(List.of(Map.of(
                        "id", 55L, "user_id", 10L, "otp_hash", hmac("123456"),
                        "attempts", 0, "max_attempts", 5, "expires_at", past)));

        AuthService.VerifyResult result = authService.verifyOtp(new VerifyOtpRequest("alice@example.com", "123456", "login"));

        assertFalse(result.success());
        assertEquals("OTP_EXPIRED", result.errorCode());
        verify(jdbc).update(contains("UPDATE email_otps SET invalidated_at"), any(), eq(55L));
    }

    @Test
    void verifyOtp_wrongCode_incrementsAttemptsAndLocksAtMax() {
        LocalDateTime future = LocalDateTime.now(ZoneOffset.UTC).plusMinutes(4);
        when(jdbc.queryForList(contains("FROM email_otps"), eq("alice@example.com"), eq("login")))
                .thenReturn(List.of(Map.of(
                        "id", 55L, "user_id", 10L, "otp_hash", hmac("654321"),
                        "attempts", 4, "max_attempts", 5, "expires_at", future)));

        AuthService.VerifyResult result = authService.verifyOtp(new VerifyOtpRequest("alice@example.com", "000000", "login"));

        assertFalse(result.success());
        assertEquals("OTP_MAX_ATTEMPTS", result.errorCode());
        verify(jdbc).update(contains("UPDATE email_otps SET attempts = ?, invalidated_at = ?"), eq(5), notNull(), eq(55L));
    }

    @Test
    void verifyOtp_validSignupCode_marksVerifiedConsumesOtpAndIssuesSession() {
        LocalDateTime future = LocalDateTime.now(ZoneOffset.UTC).plusMinutes(4);
        when(jdbc.queryForList(contains("FROM email_otps"), eq("alice@example.com"), eq("signup_verification")))
                .thenReturn(List.of(Map.of(
                        "id", 55L, "user_id", 10L, "otp_hash", hmac("123456"),
                        "attempts", 0, "max_attempts", 5, "expires_at", future)));
        when(jdbc.queryForList(contains("FROM users WHERE id = ?"), eq(10L)))
                .thenReturn(List.of(Map.of(
                        "id", 10L, "email", "alice@example.com", "normalized_email", "alice@example.com",
                        "full_name", "Alice", "email_verified", false, "account_status", "active")));
        when(jwtService.issueAccessToken(10L)).thenReturn("jwt-access-token");

        AuthService.VerifyResult result = authService.verifyOtp(new VerifyOtpRequest("alice@example.com", "123456", "signup_verification"));

        assertTrue(result.success());
        assertEquals("jwt-access-token", result.session().accessToken());
        verify(jdbc).update(contains("UPDATE users SET email_verified = TRUE"), any(), eq(10L));
        verify(jdbc).update(contains("UPDATE email_otps SET consumed_at"), any(), eq(55L));
        verify(jdbc).update(contains("INSERT INTO auth_sessions"), anyString(), eq(10L), anyString(), any(), any());
    }

    @Test
    void verifyOtp_noActiveOtpRow_returnsInvalidOtp() {
        when(jdbc.queryForList(contains("FROM email_otps"), eq("alice@example.com"), eq("login")))
                .thenReturn(List.of());

        AuthService.VerifyResult result = authService.verifyOtp(new VerifyOtpRequest("alice@example.com", "123456", "login"));
        assertFalse(result.success());
        assertEquals("INVALID_OTP", result.errorCode());
    }

    @Test
    void refresh_validToken_rotatesSecretAndIssuesNewAccessToken() {
        String sessionId = UUID.randomUUID().toString();
        String oldSecret = "abcdefghijklmnopqrstuvwxyz1234567890ABCD";
        LocalDateTime future = LocalDateTime.now(ZoneOffset.UTC).plusDays(5);

        Map<String, Object> sessionRow = new HashMap<>();
        sessionRow.put("id", sessionId);
        sessionRow.put("user_id", 10L);
        sessionRow.put("refresh_token_hash", sha256(oldSecret));
        sessionRow.put("expires_at", future);
        sessionRow.put("revoked_at", null);

        when(jdbc.queryForList(contains("FROM auth_sessions WHERE id = ?"), eq(sessionId)))
                .thenReturn(List.of(sessionRow));
        when(jdbc.queryForList(contains("FROM users WHERE id = ?"), eq(10L)))
                .thenReturn(List.of(Map.of(
                        "id", 10L, "email", "alice@example.com", "normalized_email", "alice@example.com",
                        "full_name", "Alice", "email_verified", true, "account_status", "active")));
        when(jwtService.issueAccessToken(10L)).thenReturn("new-access-jwt");

        AuthService.SessionResult rotated = authService.refresh(sessionId + "." + oldSecret);

        assertNotNull(rotated);
        assertEquals("new-access-jwt", rotated.accessToken());
        assertTrue(rotated.refreshCookie().startsWith(sessionId + "."));
        assertNotEquals(sessionId + "." + oldSecret, rotated.refreshCookie());

        ArgumentCaptor<String> hashCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(contains("UPDATE auth_sessions SET refresh_token_hash = ?"),
                hashCaptor.capture(), any(), any(), eq(sessionId));
        assertNotEquals(sha256(oldSecret), hashCaptor.getValue());
    }

    @Test
    void refresh_replayedOldToken_revokesSessionAndReturnsNull() {
        String sessionId = UUID.randomUUID().toString();
        String currentSecret = "currentSecret123456789012345678901234567890";
        String replayedSecret = "replayedSecret1234567890123456789012345678";
        LocalDateTime future = LocalDateTime.now(ZoneOffset.UTC).plusDays(5);

        Map<String, Object> sessionRow = new HashMap<>();
        sessionRow.put("id", sessionId);
        sessionRow.put("user_id", 10L);
        sessionRow.put("refresh_token_hash", sha256(currentSecret));
        sessionRow.put("expires_at", future);
        sessionRow.put("revoked_at", null);

        when(jdbc.queryForList(contains("FROM auth_sessions WHERE id = ?"), eq(sessionId)))
                .thenReturn(List.of(sessionRow));

        AuthService.SessionResult result = authService.refresh(sessionId + "." + replayedSecret);

        assertNull(result);
        verify(jdbc).update(contains("UPDATE auth_sessions SET revoked_at = ?"), any(), eq(sessionId));
    }

    @Test
    void requestOtp_loginPurposeForUnverifiedUser_doesNotSendEmail() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(jdbc.queryForMap(contains("FROM email_otp_limits"), eq("alice@example.com"), eq("login")))
                .thenReturn(Map.of("window_started_at", Timestamp.valueOf(now), "request_count", 0));
        when(jdbc.queryForList(contains("FROM users WHERE normalized_email"), eq("alice@example.com")))
                .thenReturn(List.of(Map.of(
                        "id", 10L, "email", "alice@example.com", "normalized_email", "alice@example.com",
                        "full_name", "Alice", "email_verified", false, "account_status", "active")));

        assertDoesNotThrow(() -> authService.requestOtp("alice@example.com", "login", "127.0.0.1"));
        verifyNoInteractions(mailer);
    }

    @Test
    void residentSignup_newEmail_insertsPendingSignupAndSendsOtp() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(jdbc.queryForObject(contains("FROM societies WHERE id = ?"), eq(Integer.class), eq(1L))).thenReturn(1);
        when(jdbc.queryForObject(contains("FROM buildings WHERE id = ?"), eq(Integer.class), eq(2L), eq(1L))).thenReturn(1);
        when(jdbc.queryForList(contains("SELECT id, building_id FROM flats"), eq(4L), eq(1L)))
                .thenReturn(List.of(Map.of("id", 4L, "building_id", 2L)));
        when(jdbc.queryForMap(contains("FROM email_otp_limits"), eq("alice@example.com"), eq("signup_verification")))
                .thenReturn(Map.of("window_started_at", Timestamp.valueOf(now), "request_count", 0));
        when(jdbc.queryForList(contains("FROM users WHERE normalized_email"), eq("alice@example.com")))
                .thenReturn(List.of());

        authService.residentSignup(
                new AuthDtos.ResidentSignupRequest("Alice", " Alice@Example.com ", null, 1L, 2L, 4L),
                "127.0.0.1");

        verify(jdbc).update(contains("INSERT INTO pending_resident_signups"),
                anyString(), eq("alice@example.com"), eq("Alice"), isNull(), eq(1L), eq(2L), eq(4L), isNull(), any());
        verify(mailer).send(eq("alice@example.com"), argThat(c -> c.matches("\\d{6}")), eq("signup_verification"));
    }

    @Test
    void residentSignup_existingUser_returnsSilentlyWithoutOtp() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(jdbc.queryForObject(contains("FROM societies WHERE id = ?"), eq(Integer.class), eq(1L))).thenReturn(1);
        when(jdbc.queryForObject(contains("FROM buildings WHERE id = ?"), eq(Integer.class), eq(2L), eq(1L))).thenReturn(1);
        when(jdbc.queryForList(contains("SELECT id, building_id FROM flats"), eq(4L), eq(1L)))
                .thenReturn(List.of(Map.of("id", 4L, "building_id", 2L)));
        when(jdbc.queryForMap(contains("FROM email_otp_limits"), eq("alice@example.com"), eq("signup_verification")))
                .thenReturn(Map.of("window_started_at", Timestamp.valueOf(now), "request_count", 0));
        when(jdbc.queryForList(contains("FROM users WHERE normalized_email"), eq("alice@example.com")))
                .thenReturn(List.of(Map.of("id", 10L, "email", "alice@example.com", "normalized_email", "alice@example.com",
                        "full_name", "Alice", "email_verified", true, "account_status", "active")));

        assertDoesNotThrow(() -> authService.residentSignup(
                new AuthDtos.ResidentSignupRequest("Alice", "alice@example.com", null, 1L, 2L, 4L),
                "127.0.0.1"));
        verifyNoInteractions(mailer);
    }

    @Test
    void adminLogin_validPassword_sendsAdminOtpWithoutSession() {
        String hash = org.springframework.security.crypto.argon2.Argon2PasswordEncoder
                .defaultsForSpringSecurity_v5_8().encode("StrongAdminPass123!");
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        Map<String, Object> adminRow = new HashMap<>();
        adminRow.put("user_id", 1L);
        adminRow.put("email_verified", true);
        adminRow.put("account_status", "active");
        adminRow.put("membership_id", 10L);
        adminRow.put("role", "admin");
        adminRow.put("membership_status", "active");
        adminRow.put("society_active", true);
        adminRow.put("cred_id", 5L);
        adminRow.put("password_hash", hash);
        adminRow.put("must_change_password", true);
        adminRow.put("failed_attempts", 0);
        adminRow.put("locked_until", null);

        when(jdbc.queryForList(contains("FROM users u"), eq(1L), eq("admin@example.com")))
                .thenReturn(List.of(adminRow));
        when(jdbc.queryForMap(contains("FROM email_otp_limits"), eq("admin@example.com"), eq("admin_login")))
                .thenReturn(Map.of("window_started_at", Timestamp.valueOf(now), "request_count", 0));

        Map<String, Object> res = authService.adminLogin(
                new AuthDtos.AdminLoginRequest(1L, "admin@example.com", "StrongAdminPass123!"), "127.0.0.1");

        assertEquals("admin_login", res.get("purpose"));
        assertEquals(true, res.get("must_change_password"));
        verify(mailer).send(eq("admin@example.com"), argThat(c -> c.matches("\\d{6}")), eq("admin_login"));
        verifyNoInteractions(jwtService);
    }

    @Test
    void adminLogin_wrongPasswordOnFifthAttempt_locksAccount() {
        String hash = org.springframework.security.crypto.argon2.Argon2PasswordEncoder
                .defaultsForSpringSecurity_v5_8().encode("StrongAdminPass123!");
        Map<String, Object> adminRow = new HashMap<>();
        adminRow.put("user_id", 1L);
        adminRow.put("email_verified", true);
        adminRow.put("account_status", "active");
        adminRow.put("membership_id", 10L);
        adminRow.put("role", "admin");
        adminRow.put("membership_status", "active");
        adminRow.put("society_active", true);
        adminRow.put("cred_id", 5L);
        adminRow.put("password_hash", hash);
        adminRow.put("must_change_password", false);
        adminRow.put("failed_attempts", 4);
        adminRow.put("locked_until", null);

        when(jdbc.queryForList(contains("FROM users u"), eq(1L), eq("admin@example.com")))
                .thenReturn(List.of(adminRow));

        AuthException ex = assertThrows(AuthException.class, () -> authService.adminLogin(
                new AuthDtos.AdminLoginRequest(1L, "admin@example.com", "WrongPass"), "127.0.0.1"));
        assertEquals(HttpStatus.LOCKED, ex.status());
        assertEquals("ACCOUNT_LOCKED", ex.code());
        verify(jdbc).update(contains("UPDATE admin_credentials"), eq(5), any(), notNull(), any(), eq(5L));
    }

    @Test
    void adminLogin_wrongSociety_throwsInvalidCredentials() {
        when(jdbc.queryForList(contains("FROM users u"), eq(99L), eq("admin@example.com")))
                .thenReturn(List.of());

        AuthException ex = assertThrows(AuthException.class, () -> authService.adminLogin(
                new AuthDtos.AdminLoginRequest(99L, "admin@example.com", "Anything"), "127.0.0.1"));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.status());
        assertEquals("INVALID_CREDENTIALS", ex.code());
    }

    @Test
    void requestAdminPasswordReset_unconfiguredMailer_throws503() {
        when(mailer.isConfigured()).thenReturn(false);

        AuthException ex = assertThrows(AuthException.class, () -> authService.requestAdminPasswordReset(
                new AuthDtos.AdminForgotPasswordRequest(1L, "admin@example.com"), "127.0.0.1"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.status());
        assertEquals("EMAIL_NOT_CONFIGURED", ex.code());
    }

    @Test
    void requestAdminPasswordReset_nonAdminOrRateLimited_genericOr429() {
        when(mailer.isConfigured()).thenReturn(true);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(jdbc.queryForMap(contains("FROM email_otp_limits"), eq("unknown@example.com"), eq("password_reset")))
                .thenReturn(Map.of("window_started_at", Timestamp.valueOf(now), "request_count", 0));
        when(jdbc.queryForList(contains("FROM users u"), eq(1L), eq("unknown@example.com")))
                .thenReturn(List.of());

        assertDoesNotThrow(() -> authService.requestAdminPasswordReset(
                new AuthDtos.AdminForgotPasswordRequest(1L, "unknown@example.com"), "127.0.0.1"));
        verify(mailer, never()).send(anyString(), anyString(), anyString());

        when(jdbc.queryForMap(contains("FROM email_otp_limits"), eq("spam@example.com"), eq("password_reset")))
                .thenReturn(Map.of(
                        "window_started_at", Timestamp.valueOf(now),
                        "request_count", 3,
                        "last_requested_at", Timestamp.valueOf(now.minusSeconds(90))));

        AuthException rateEx = assertThrows(AuthException.class, () -> authService.requestAdminPasswordReset(
                new AuthDtos.AdminForgotPasswordRequest(1L, "spam@example.com"), "127.0.0.1"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, rateEx.status());
    }

    @Test
    void resetAdminPassword_expiredCode_failsWithoutUpdatingPassword() {
        when(mailer.isConfigured()).thenReturn(true);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(jdbc.queryForList(contains("FROM email_otps"), eq("admin@example.com")))
                .thenReturn(List.of(Map.of(
                        "id", 88L, "user_id", 10L, "otp_hash", hmac("123456"),
                        "attempts", 0, "max_attempts", 5,
                        "expires_at", Timestamp.valueOf(now.minusMinutes(1)))));

        AuthException ex = assertThrows(AuthException.class, () -> authService.resetAdminPassword(
                new AuthDtos.AdminResetPasswordRequest(1L, "admin@example.com", "123456", "NewStrongPass#123"),
                "req-rst1", "127.0.0.1"));
        assertEquals(HttpStatus.BAD_REQUEST, ex.status());
        assertEquals("INVALID_RESET_CODE", ex.code());
        verify(jdbc, never()).update(contains("UPDATE admin_credentials"), any(), any(), any(), any());
    }

    @Test
    void resetAdminPassword_validCode_hashesWithArgon2ConsumesOtpRevokesSessionsAndPreservesRole() {
        when(mailer.isConfigured()).thenReturn(true);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        when(jdbc.queryForList(contains("FROM email_otps"), eq("admin@example.com")))
                .thenReturn(List.of(Map.of(
                        "id", 89L, "user_id", 10L, "otp_hash", hmac("654321"),
                        "attempts", 0, "max_attempts", 5,
                        "expires_at", Timestamp.valueOf(now.plusMinutes(4)))));
        when(jdbc.queryForList(contains("FROM users u"), eq(1L), eq("admin@example.com")))
                .thenReturn(List.of(Map.of("user_id", 10L, "cred_id", 5L)));

        authService.resetAdminPassword(
                new AuthDtos.AdminResetPasswordRequest(1L, "admin@example.com", "654321", "NewStrongPass#123"),
                "req-rst2", "127.0.0.1");

        org.mockito.ArgumentCaptor<String> hashCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(contains("UPDATE admin_credentials"), hashCaptor.capture(), any(), any(), eq(5L));
        assertTrue(hashCaptor.getValue().startsWith("$argon2id$"));
        assertFalse(hashCaptor.getValue().contains("NewStrongPass#123"));

        verify(jdbc).update(contains("UPDATE email_otps SET consumed_at"), any(), eq(89L));
        verify(jdbc).update(contains("UPDATE auth_sessions"), any(), eq(10L));
        verify(jdbc).update(contains("auth.admin_password_reset"), eq(1L), eq(10L), eq(5L), eq("req-rst2"), eq("127.0.0.1"));
        verify(jdbc, never()).update(contains("UPDATE society_memberships"), any(Object[].class));
        verify(jdbc, never()).update(contains("UPDATE users"), any(Object[].class));
    }

    private static String hmac(String otp) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(PEPPER.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(otp.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
