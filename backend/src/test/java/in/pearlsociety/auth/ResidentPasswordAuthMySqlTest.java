package in.pearlsociety.auth;

import in.pearlsociety.auth.AuthDtos.ResidentForgotPasswordRequest;
import in.pearlsociety.auth.AuthDtos.ResidentLoginRequest;
import in.pearlsociety.auth.AuthDtos.ResidentResetPasswordRequest;
import in.pearlsociety.auth.AuthDtos.ResidentSetPasswordRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest
class ResidentPasswordAuthMySqlTest {

    private static final String DISPOSABLE_DB = "pearl_respwd_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    private static final Pattern OTP_PATTERN = Pattern.compile("\\b(\\d{6})\\b");

    private static String localAdminUrl;
    private static String localUser;
    private static String localPass;
    private static boolean dbReady = false;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        String jwtSecret = Base64.getEncoder().encodeToString("pearl-respwd-test-jwt-secret-32b!".getBytes(StandardCharsets.UTF_8));
        String host = System.getenv().getOrDefault("TEST_MYSQL_HOST", "localhost");
        String port = System.getenv().getOrDefault("TEST_MYSQL_PORT", "3306");
        localUser = System.getenv().getOrDefault("TEST_MYSQL_USER", "root");
        localPass = System.getenv().getOrDefault("TEST_MYSQL_PASSWORD", "");
        localAdminUrl = "jdbc:mysql://" + host + ":" + port + "/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";

        try (Connection conn = DriverManager.getConnection(localAdminUrl, localUser, localPass);
             Statement st = conn.createStatement()) {
            st.execute("CREATE DATABASE `" + DISPOSABLE_DB + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
            dbReady = true;
        } catch (Exception ignored) {
            dbReady = false;
        }

        registry.add("spring.datasource.url", () -> "jdbc:mysql://" + host + ":" + port + "/" + DISPOSABLE_DB
                + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC");
        registry.add("spring.datasource.username", () -> localUser);
        registry.add("spring.datasource.password", () -> localPass);
        registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("pearl.auth.jwt-secret", () -> jwtSecret);
        registry.add("pearl.auth.otp-pepper", () -> "pearl-respwd-test-otp-pepper-32chars");
        registry.add("pearl.auth.email-from", () -> "noreply@respwd.pearlsociety.test");
        registry.add("management.health.mail.enabled", () -> "false");
    }

    @AfterAll
    static void tearDownDisposableDb() throws Exception {
        if (dbReady && localAdminUrl != null) {
            try (Connection conn = DriverManager.getConnection(localAdminUrl, localUser, localPass);
                 Statement st = conn.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS `" + DISPOSABLE_DB + "`");
            }
        }
    }

    @MockBean
    private JavaMailSender mailSender;

    @Autowired
    private AuthService authService;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void residentPasswordLifecycle_hashLockoutResetAndRoleIsolation() {
        Assumptions.assumeTrue(dbReady, "Local MySQL not available");

        AtomicReference<String> lastOtp = new AtomicReference<>();
        doAnswer(inv -> {
            SimpleMailMessage msg = inv.getArgument(0);
            Matcher m = OTP_PATTERN.matcher(msg.getText() == null ? "" : msg.getText());
            if (m.find()) lastOtp.set(m.group(1));
            return null;
        }).when(mailSender).send(any(SimpleMailMessage.class));

        String email = "resident.pwd@pearlsociety.test";
        KeyHolder uk = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO users (email, normalized_email, full_name, email_verified, account_status)
                    VALUES (?, ?, 'Test Resident', TRUE, 'active')
                    """, new String[]{"id"});
            ps.setString(1, email);
            ps.setString(2, email);
            return ps;
        }, uk);
        long userId = uk.getKey().longValue();

        // 1. User without password cannot log in with password (generic error)
        AuthException noPwdEx = assertThrows(AuthException.class, () ->
                authService.residentLogin(new ResidentLoginRequest(email, "SomePass123!"), "127.0.0.1"));
        assertEquals(HttpStatus.UNAUTHORIZED, noPwdEx.status());
        assertEquals("INVALID_CREDENTIALS", noPwdEx.code());

        // 2. Set password for the first time -> Argon2id hash stored, has_password = true
        authService.setOrChangeResidentPassword(userId,
                new ResidentSetPasswordRequest(null, "ResidentSecret#1"), "req-1", "127.0.0.1");
        String storedHash = jdbc.queryForObject(
                "SELECT password_hash FROM resident_credentials WHERE user_id = ?", String.class, userId);
        assertNotNull(storedHash);
        assertTrue(storedHash.startsWith("$argon2id$"));
        Map<String, Object> profile = authService.getCurrentUser(userId);
        assertEquals(true, profile.get("has_password"));

        // 3. Valid login returns resident portal session (never admin)
        AuthService.SessionResult session = authService.residentLogin(
                new ResidentLoginRequest(email, "ResidentSecret#1"), "127.0.0.1");
        assertEquals("resident", session.portal());
        assertNotNull(session.accessToken());

        // 4. Change password requires current password
        AuthException wrongCur = assertThrows(AuthException.class, () ->
                authService.setOrChangeResidentPassword(userId,
                        new ResidentSetPasswordRequest("WrongCurrent", "ResidentSecret#2"), "req-2", "127.0.0.1"));
        assertEquals(HttpStatus.UNAUTHORIZED, wrongCur.status());

        authService.setOrChangeResidentPassword(userId,
                new ResidentSetPasswordRequest("ResidentSecret#1", "ResidentSecret#2"), "req-3", "127.0.0.1");

        // 5. Forgot / Reset password via OTP revokes prior sessions and updates hash
        authService.requestResidentPasswordReset(new ResidentForgotPasswordRequest(email), "127.0.0.1");
        assertNotNull(lastOtp.get());
        authService.resetResidentPassword(
                new ResidentResetPasswordRequest(email, lastOtp.get(), "ResidentSecret#3"),
                "req-4", "127.0.0.1");

        AuthService.SessionResult afterReset = authService.residentLogin(
                new ResidentLoginRequest(email, "ResidentSecret#3"), "127.0.0.1");
        assertEquals("resident", afterReset.portal());

        // 6. Lockout after 5 failed attempts
        for (int i = 0; i < 4; i++) {
            AuthException fail = assertThrows(AuthException.class, () ->
                    authService.residentLogin(new ResidentLoginRequest(email, "BadPassword!"), "127.0.0.1"));
            assertEquals(HttpStatus.UNAUTHORIZED, fail.status());
        }
        AuthException locked = assertThrows(AuthException.class, () ->
                authService.residentLogin(new ResidentLoginRequest(email, "BadPassword!"), "127.0.0.1"));
        assertEquals(HttpStatus.LOCKED, locked.status());
        assertEquals("ACCOUNT_LOCKED", locked.code());
    }
}
