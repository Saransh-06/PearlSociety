package in.pearlsociety.auth;

import in.pearlsociety.auth.AuthDtos.AdminChangePasswordRequest;
import in.pearlsociety.auth.AuthDtos.AdminForgotPasswordRequest;
import in.pearlsociety.auth.AuthDtos.AdminLoginRequest;
import in.pearlsociety.auth.AuthDtos.AdminResetPasswordRequest;
import in.pearlsociety.auth.AuthDtos.ResidentForgotPasswordRequest;
import in.pearlsociety.auth.AuthDtos.ResidentLoginRequest;
import in.pearlsociety.auth.AuthDtos.ResidentResetPasswordRequest;
import in.pearlsociety.auth.AuthDtos.ResidentSetPasswordRequest;
import in.pearlsociety.auth.AuthDtos.ResidentSignupRequest;
import in.pearlsociety.auth.AuthDtos.SignupRequest;
import in.pearlsociety.auth.AuthDtos.VerifyOtpRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.PreparedStatement;
import java.sql.Types;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class AuthService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int OTP_TTL_MINUTES = 5;
    private static final int PENDING_SIGNUP_TTL_MINUTES = 15;
    private static final int REFRESH_DAYS_DEFAULT = 7;
    private static final int ADMIN_MAX_FAILED_ATTEMPTS = 5;
    private static final int ADMIN_LOCKOUT_MINUTES = 15;

    private final JdbcTemplate jdbc;
    private final EmailSender mailer;
    private final JwtService jwtService;
    private final Argon2PasswordEncoder passwordEncoder;
    private final String otpPepper;
    private final long refreshDays;

    public AuthService(JdbcTemplate jdbc, EmailSender mailer, JwtService jwtService,
                       @Value("${pearl.auth.otp-pepper:}") String otpPepper,
                       @Value("${pearl.auth.refresh-token-days:7}") long refreshDays) {
        this.jdbc = jdbc;
        this.mailer = mailer;
        this.jwtService = jwtService;
        this.passwordEncoder = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
        this.otpPepper = otpPepper;
        this.refreshDays = refreshDays > 0 ? refreshDays : REFRESH_DAYS_DEFAULT;
    }

    /**
     * Legacy signup (creates unverified user + sends OTP). Kept for backward compatibility.
     */
    @Transactional
    public void signup(SignupRequest request, String requestIp) {
        String email = normalizeEmail(request.email());
        try {
            jdbc.update("""
                    INSERT INTO users (email, normalized_email, full_name, phone)
                    VALUES (?, ?, ?, ?)
                    """, request.email().trim(), email, request.full_name().trim(), blankToNull(request.phone()));
        } catch (DuplicateKeyException ignored) {
            // Keep signup responses generic. An existing verified account is not modified.
        }
        issueOtp(email, "signup_verification", requestIp);
    }

    /**
     * Resident signup with database-selected society, building, and flat.
     * Stores details in {@code pending_resident_signups} and creates the verified user + pending
     * membership only after successful OTP verification.
     */
    @Transactional(noRollbackFor = AuthException.class)
    public void residentSignup(ResidentSignupRequest request, String requestIp) {
        String email = normalizeEmail(request.email());

        Integer societyActive = jdbc.queryForObject(
                "SELECT COUNT(*) FROM societies WHERE id = ? AND active = TRUE",
                Integer.class, request.society_id());
        if (societyActive == null || societyActive == 0) {
            throw new AuthException(HttpStatus.NOT_FOUND, "SOCIETY_NOT_FOUND", "Selected society was not found");
        }

        if (request.building_id() != null) {
            Integer buildingActive = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM buildings WHERE id = ? AND society_id = ? AND active = TRUE",
                    Integer.class, request.building_id(), request.society_id());
            if (buildingActive == null || buildingActive == 0) {
                throw new AuthException(HttpStatus.NOT_FOUND, "BUILDING_NOT_FOUND", "Selected building was not found in this society");
            }
        }

        List<Map<String, Object>> flats;
        String enteredUnit = request.flat_unit_number() != null
                ? request.flat_unit_number().trim().replaceAll("\\s+", " ")
                : "";
        if (!enteredUnit.isEmpty()) {
            flats = jdbc.queryForList("""
                    SELECT id, building_id FROM flats
                    WHERE society_id = ? AND active = TRUE
                      AND (? IS NULL OR building_id = ?)
                      AND LOWER(TRIM(unit_number)) = LOWER(?)
                    LIMIT 2
                    """, request.society_id(), request.building_id(), request.building_id(), enteredUnit);
        } else if (request.flat_id() != null) {
            flats = jdbc.queryForList("""
                    SELECT id, building_id FROM flats
                    WHERE id = ? AND society_id = ? AND active = TRUE
                    LIMIT 1
                    """, request.flat_id(), request.society_id());
        } else {
            throw new AuthException(HttpStatus.BAD_REQUEST, "FLAT_REQUIRED", "Flat number is required");
        }

        if (flats.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "FLAT_NOT_FOUND",
                    "Flat not found in the selected society and building. Please check the flat number or contact your society admin.");
        }
        if (flats.size() > 1) {
            throw new AuthException(HttpStatus.CONFLICT, "AMBIGUOUS_FLAT",
                    "Multiple flats match that number. Please select your building or contact your society admin.");
        }
        long resolvedFlatId = ((Number) flats.getFirst().get("id")).longValue();
        Object flatBuildingObj = flats.getFirst().get("building_id");
        Long flatBuildingId = flatBuildingObj instanceof Number n ? n.longValue() : null;
        if (request.building_id() != null && !request.building_id().equals(flatBuildingId)) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_FLAT_BUILDING", "Flat does not belong to the selected building");
        }

        String passwordHash = null;
        if (request.password() != null && !request.password().isEmpty()) {
            if (request.password().length() < 8 || request.password().length() > 255) {
                throw new AuthException(HttpStatus.BAD_REQUEST, "WEAK_PASSWORD",
                        "Password must be between 8 and 255 characters");
            }
            passwordHash = passwordEncoder.encode(request.password());
        }

        enforceRequestLimit(email, "signup_verification");

        // Do not reveal whether the email is already registered, and never overwrite existing credentials.
        Map<String, Object> existingUser = findUser(email);
        if (existingUser != null) {
            return;
        }

        LocalDateTime now = utcNow();
        LocalDateTime expires = now.plusMinutes(PENDING_SIGNUP_TTL_MINUTES);
        String fullName = request.full_name().trim();
        String phone = blankToNull(request.phone());

        int updated = jdbc.update("""
                UPDATE pending_resident_signups
                SET email = ?, full_name = ?, phone = ?, society_id = ?, building_id = ?, flat_id = ?,
                    password_hash = ?, expires_at = ?, consumed_at = NULL, updated_at = ?
                WHERE normalized_email = ?
                """,
                request.email().trim(), fullName, phone, request.society_id(), flatBuildingId, resolvedFlatId,
                passwordHash, timestamp(expires), timestamp(now), email);
        if (updated == 0) {
            jdbc.update("""
                    INSERT INTO pending_resident_signups
                        (email, normalized_email, full_name, phone, society_id, building_id, flat_id, password_hash, expires_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    request.email().trim(), email, fullName, phone, request.society_id(), flatBuildingId,
                    resolvedFlatId, passwordHash, timestamp(expires));
        }

        issueRawOtp(null, email, "signup_verification", requestIp, now);
    }

    @Transactional(noRollbackFor = AuthException.class)
    public void requestOtp(String rawEmail, String purpose, String requestIp) {
        String email = normalizeEmail(rawEmail);
        if (!"login".equals(purpose) && !"signup_verification".equals(purpose) && !"admin_login".equals(purpose)) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_PURPOSE", "Unsupported OTP purpose");
        }
        issueOtp(email, purpose, requestIp);
    }

    /**
     * Step 1 of Society Admin login: validates society, active admin/treasurer membership,
     * Argon2id password hash, and lockout/throttling before sending an {@code admin_login} OTP.
     * Never issues a session token here.
     */
    @Transactional(noRollbackFor = AuthException.class)
    public Map<String, Object> adminLogin(AdminLoginRequest request, String requestIp) {
        String email = normalizeEmail(request.email());
        LocalDateTime now = utcNow();

        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT u.id AS user_id, u.email_verified, u.account_status,
                       sm.id AS membership_id, sm.role, sm.status AS membership_status,
                       s.active AS society_active,
                       ac.id AS cred_id, ac.password_hash, ac.must_change_password,
                       ac.failed_attempts, ac.locked_until
                FROM users u
                JOIN society_memberships sm ON sm.user_id = u.id AND sm.society_id = ?
                JOIN societies s ON s.id = sm.society_id
                JOIN admin_credentials ac ON ac.membership_id = sm.id AND ac.society_id = sm.society_id
                WHERE u.normalized_email = ?
                LIMIT 1
                FOR UPDATE
                """, request.society_id(), email);

        if (rows.isEmpty()) {
            throw new AuthException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid society credentials");
        }

        Map<String, Object> row = rows.getFirst();
        long credId = ((Number) row.get("cred_id")).longValue();
        LocalDateTime lockedUntil = toLocalDateTime(row.get("locked_until"));
        if (lockedUntil != null && lockedUntil.isAfter(now)) {
            throw new AuthException(HttpStatus.LOCKED, "ACCOUNT_LOCKED",
                    "Account is temporarily locked due to failed login attempts. Try again later.");
        }

        boolean eligible = "active".equals(row.get("account_status"))
                && Boolean.TRUE.equals(row.get("email_verified"))
                && Boolean.TRUE.equals(row.get("society_active"))
                && "active".equals(row.get("membership_status"))
                && ("admin".equals(row.get("role")) || "treasurer".equals(row.get("role")));

        String storedHash = (String) row.get("password_hash");
        boolean passwordOk = eligible && passwordEncoder.matches(request.password(), storedHash);

        if (!passwordOk) {
            int nextAttempts = ((Number) row.get("failed_attempts")).intValue() + 1;
            LocalDateTime nextLock = nextAttempts >= ADMIN_MAX_FAILED_ATTEMPTS
                    ? now.plusMinutes(ADMIN_LOCKOUT_MINUTES)
                    : null;
            jdbc.update("""
                    UPDATE admin_credentials
                    SET failed_attempts = ?, last_failed_at = ?, locked_until = ?, updated_at = ?
                    WHERE id = ?
                    """, nextAttempts, timestamp(now), nextLock != null ? timestamp(nextLock) : null, timestamp(now), credId);
            long failedUserId = ((Number) row.get("user_id")).longValue();
            auditAdminAuth(request.society_id(), failedUserId,
                    nextLock != null ? "auth.admin_account_locked" : "auth.admin_login_failed",
                    nextLock != null ? "Account locked after failed attempts" : "Invalid admin credentials",
                    requestIp);
            if (nextLock != null) {
                throw new AuthException(HttpStatus.LOCKED, "ACCOUNT_LOCKED",
                        "Account is temporarily locked due to failed login attempts. Try again later.");
            }
            throw new AuthException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid society credentials");
        }

        jdbc.update("""
                UPDATE admin_credentials
                SET failed_attempts = 0, locked_until = NULL, updated_at = ?
                WHERE id = ?
                """, timestamp(now), credId);

        enforceRequestLimit(email, "admin_login");
        long userId = ((Number) row.get("user_id")).longValue();
        issueRawOtp(userId, email, "admin_login", requestIp, now);
        auditAdminAuth(request.society_id(), userId, "auth.admin_otp_sent", "Admin password verified and OTP issued", requestIp);

        return Map.of(
                "message", "Verification code sent to your provisioned admin email.",
                "purpose", "admin_login",
                "society_id", request.society_id(),
                "must_change_password", Boolean.TRUE.equals(row.get("must_change_password")),
                "expires_in_seconds", OTP_TTL_MINUTES * 60,
                "resend_cooldown_seconds", 60);
    }

    @Transactional
    public void changeAdminPassword(long userId, AdminChangePasswordRequest request, String requestId, String ip) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT ac.id AS cred_id, ac.password_hash
                FROM admin_credentials ac
                JOIN society_memberships sm ON sm.id = ac.membership_id AND sm.society_id = ac.society_id
                JOIN users u ON u.id = sm.user_id
                WHERE sm.user_id = ? AND sm.society_id = ? AND sm.status = 'active'
                  AND sm.role IN ('admin', 'treasurer')
                  AND u.account_status = 'active' AND u.email_verified = TRUE
                LIMIT 1
                FOR UPDATE
                """, userId, request.society_id());
        if (rows.isEmpty()) {
            throw new AuthException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Active admin credential not found for this society");
        }
        Map<String, Object> row = rows.getFirst();
        if (!passwordEncoder.matches(request.current_password(), (String) row.get("password_hash"))) {
            throw new AuthException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Current password is incorrect");
        }

        String newHash = passwordEncoder.encode(request.new_password());
        LocalDateTime now = utcNow();
        jdbc.update("""
                UPDATE admin_credentials
                SET password_hash = ?, must_change_password = FALSE, password_updated_at = ?, updated_at = ?
                WHERE id = ?
                """, newHash, timestamp(now), timestamp(now), row.get("cred_id"));

        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, request_id, ip_address)
                VALUES (?, ?, 'auth.admin_password_changed', 'admin_credential', ?, ?, ?)
                """, request.society_id(), userId, row.get("cred_id"), requestId, ip);
    }

    /**
     * Step 1 of Society Admin forgotten-password reset:
     * Applies rate limiting first and always returns without revealing whether an admin account exists.
     */
    @Transactional(noRollbackFor = AuthException.class)
    public void requestAdminPasswordReset(AdminForgotPasswordRequest request, String requestIp) {
        if (mailer == null || !mailer.isConfigured()) {
            throw new AuthException(HttpStatus.SERVICE_UNAVAILABLE, "EMAIL_NOT_CONFIGURED",
                    "Password reset is unavailable because email delivery is not configured.");
        }
        String email = normalizeEmail(request.email());
        enforceRequestLimit(email, "password_reset");

        LocalDateTime now = utcNow();
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT u.id AS user_id
                FROM users u
                JOIN society_memberships sm ON sm.user_id = u.id AND sm.society_id = ?
                JOIN societies s ON s.id = sm.society_id
                JOIN admin_credentials ac ON ac.membership_id = sm.id AND ac.society_id = sm.society_id
                WHERE u.normalized_email = ?
                  AND u.account_status = 'active'
                  AND u.email_verified = TRUE
                  AND s.active = TRUE
                  AND sm.status = 'active'
                  AND sm.role IN ('admin', 'treasurer')
                LIMIT 1
                """, request.society_id(), email);
        if (rows.isEmpty()) {
            return;
        }
        long userId = ((Number) rows.getFirst().get("user_id")).longValue();
        issueRawOtp(userId, email, "password_reset", requestIp, now);
        auditAdminAuth(request.society_id(), userId, "auth.admin_password_reset_requested",
                "Admin password reset code issued", requestIp);
    }

    /**
     * Step 2 of Society Admin forgotten-password reset:
     * Validates single-use HMAC-hashed OTP, updates Argon2id password hash, consumes OTP,
     * and revokes all active refresh sessions without altering role, membership, email, or status.
     */
    @Transactional(noRollbackFor = AuthException.class)
    public void resetAdminPassword(AdminResetPasswordRequest request, String requestId, String requestIp) {
        if (mailer == null || !mailer.isConfigured()) {
            throw new AuthException(HttpStatus.SERVICE_UNAVAILABLE, "EMAIL_NOT_CONFIGURED",
                    "Password reset is unavailable because email delivery is not configured.");
        }
        String email = normalizeEmail(request.email());
        LocalDateTime now = utcNow();

        List<Map<String, Object>> otpRows = jdbc.queryForList("""
                SELECT id, user_id, otp_hash, attempts, max_attempts, expires_at
                FROM email_otps
                WHERE normalized_email = ? AND purpose = 'password_reset'
                  AND consumed_at IS NULL AND invalidated_at IS NULL
                ORDER BY id DESC LIMIT 1 FOR UPDATE
                """, email);
        if (otpRows.isEmpty()) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_RESET_CODE", "Reset code is invalid or expired");
        }
        Map<String, Object> otp = otpRows.getFirst();
        long otpId = ((Number) otp.get("id")).longValue();
        int attempts = ((Number) otp.get("attempts")).intValue();
        int maxAttempts = ((Number) otp.get("max_attempts")).intValue();
        LocalDateTime expires = toLocalDateTime(otp.get("expires_at"));

        if (expires == null || !expires.isAfter(now)) {
            jdbc.update("UPDATE email_otps SET invalidated_at = ? WHERE id = ?", timestamp(now), otpId);
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_RESET_CODE", "Reset code is invalid or expired");
        }
        if (attempts >= maxAttempts) {
            jdbc.update("UPDATE email_otps SET invalidated_at = ? WHERE id = ?", timestamp(now), otpId);
            throw new AuthException(HttpStatus.TOO_MANY_REQUESTS, "OTP_MAX_ATTEMPTS", "Too many incorrect attempts");
        }

        byte[] expected = HexFormat.of().parseHex((String) otp.get("otp_hash"));
        byte[] supplied = HexFormat.of().parseHex(hmacOtp(request.otp()));
        if (!MessageDigest.isEqual(expected, supplied)) {
            int next = attempts + 1;
            jdbc.update("UPDATE email_otps SET attempts = ?, invalidated_at = ? WHERE id = ?",
                    next, next >= maxAttempts ? timestamp(now) : null, otpId);
            if (next >= maxAttempts) {
                throw new AuthException(HttpStatus.TOO_MANY_REQUESTS, "OTP_MAX_ATTEMPTS", "Too many incorrect attempts");
            }
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_RESET_CODE", "Reset code is invalid or expired");
        }

        List<Map<String, Object>> credRows = jdbc.queryForList("""
                SELECT u.id AS user_id, ac.id AS cred_id
                FROM users u
                JOIN society_memberships sm ON sm.user_id = u.id AND sm.society_id = ?
                JOIN societies s ON s.id = sm.society_id
                JOIN admin_credentials ac ON ac.membership_id = sm.id AND ac.society_id = sm.society_id
                WHERE u.normalized_email = ?
                  AND u.account_status = 'active'
                  AND u.email_verified = TRUE
                  AND s.active = TRUE
                  AND sm.status = 'active'
                  AND sm.role IN ('admin', 'treasurer')
                LIMIT 1
                FOR UPDATE
                """, request.society_id(), email);
        if (credRows.isEmpty()) {
            jdbc.update("UPDATE email_otps SET invalidated_at = ? WHERE id = ?", timestamp(now), otpId);
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_RESET_CODE", "Reset code is invalid or expired");
        }

        long userId = ((Number) credRows.getFirst().get("user_id")).longValue();
        long credId = ((Number) credRows.getFirst().get("cred_id")).longValue();
        String newHash = passwordEncoder.encode(request.new_password());

        jdbc.update("""
                UPDATE admin_credentials
                SET password_hash = ?, must_change_password = FALSE, failed_attempts = 0,
                    locked_until = NULL, password_updated_at = ?, updated_at = ?
                WHERE id = ?
                """, newHash, timestamp(now), timestamp(now), credId);

        jdbc.update("UPDATE email_otps SET consumed_at = ? WHERE id = ?", timestamp(now), otpId);

        jdbc.update("""
                UPDATE auth_sessions
                SET revoked_at = ?
                WHERE user_id = ? AND revoked_at IS NULL
                """, timestamp(now), userId);

        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, request_id, ip_address)
                VALUES (?, ?, 'auth.admin_password_reset', 'admin_credential', ?, ?, ?)
                """, request.society_id(), userId, credId, requestId, requestIp);
    }

    /**
     * Optional resident password login (Argon2id + per-account lockout).
     * Never grants admin portal access and never bypasses admin 2FA.
     */
    @Transactional(noRollbackFor = AuthException.class)
    public SessionResult residentLogin(ResidentLoginRequest request, String requestIp) {
        String email = normalizeEmail(request.email());
        LocalDateTime now = utcNow();

        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT u.id AS user_id, u.email_verified, u.account_status,
                       rc.id AS cred_id, rc.password_hash, rc.failed_attempts, rc.locked_until
                FROM users u
                JOIN resident_credentials rc ON rc.user_id = u.id
                WHERE u.normalized_email = ?
                LIMIT 1
                FOR UPDATE
                """, email);

        if (rows.isEmpty()) {
            throw new AuthException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password");
        }

        Map<String, Object> row = rows.getFirst();
        long credId = ((Number) row.get("cred_id")).longValue();
        long userId = ((Number) row.get("user_id")).longValue();
        LocalDateTime lockedUntil = toLocalDateTime(row.get("locked_until"));
        if (lockedUntil != null && lockedUntil.isAfter(now)) {
            throw new AuthException(HttpStatus.LOCKED, "ACCOUNT_LOCKED",
                    "Account is temporarily locked due to failed login attempts. Try again later.");
        }

        boolean eligible = "active".equals(row.get("account_status"))
                && Boolean.TRUE.equals(row.get("email_verified"));
        String storedHash = (String) row.get("password_hash");
        boolean passwordOk = eligible && passwordEncoder.matches(request.password(), storedHash);

        if (!passwordOk) {
            int nextAttempts = ((Number) row.get("failed_attempts")).intValue() + 1;
            LocalDateTime nextLock = nextAttempts >= ADMIN_MAX_FAILED_ATTEMPTS
                    ? now.plusMinutes(ADMIN_LOCKOUT_MINUTES)
                    : null;
            jdbc.update("""
                    UPDATE resident_credentials
                    SET failed_attempts = ?, last_failed_at = ?, locked_until = ?, updated_at = ?
                    WHERE id = ?
                    """, nextAttempts, timestamp(now), nextLock != null ? timestamp(nextLock) : null, timestamp(now), credId);
            if (nextLock != null) {
                throw new AuthException(HttpStatus.LOCKED, "ACCOUNT_LOCKED",
                        "Account is temporarily locked due to failed login attempts. Try again later.");
            }
            throw new AuthException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password");
        }

        jdbc.update("""
                UPDATE resident_credentials
                SET failed_attempts = 0, locked_until = NULL, updated_at = ?
                WHERE id = ?
                """, timestamp(now), credId);

        return createSession(userId, "resident", false);
    }

    @Transactional
    public void setOrChangeResidentPassword(long userId, ResidentSetPasswordRequest request, String requestId, String ip) {
        Map<String, Object> user = findUserById(userId);
        if (user == null || !"active".equals(user.get("account_status")) || !Boolean.TRUE.equals(user.get("email_verified"))) {
            throw new AuthException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Active verified account required");
        }

        LocalDateTime now = utcNow();
        List<Map<String, Object>> creds = jdbc.queryForList("""
                SELECT id, password_hash FROM resident_credentials WHERE user_id = ? LIMIT 1 FOR UPDATE
                """, userId);

        String newHash = passwordEncoder.encode(request.new_password());
        if (creds.isEmpty()) {
            jdbc.update("""
                    INSERT INTO resident_credentials (user_id, password_hash, password_updated_at, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?)
                    """, userId, newHash, timestamp(now), timestamp(now), timestamp(now));
        } else {
            String current = request.current_password();
            String existingHash = (String) creds.getFirst().get("password_hash");
            if (current == null || current.isBlank() || !passwordEncoder.matches(current, existingHash)) {
                throw new AuthException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Current password is incorrect");
            }
            long credId = ((Number) creds.getFirst().get("id")).longValue();
            jdbc.update("""
                    UPDATE resident_credentials
                    SET password_hash = ?, failed_attempts = 0, locked_until = NULL, password_updated_at = ?, updated_at = ?
                    WHERE id = ?
                    """, newHash, timestamp(now), timestamp(now), credId);
        }
    }

    @Transactional(noRollbackFor = AuthException.class)
    public void requestResidentPasswordReset(ResidentForgotPasswordRequest request, String requestIp) {
        if (mailer == null || !mailer.isConfigured()) {
            throw new AuthException(HttpStatus.SERVICE_UNAVAILABLE, "EMAIL_NOT_CONFIGURED",
                    "Password reset is unavailable because email delivery is not configured.");
        }
        String email = normalizeEmail(request.email());
        LocalDateTime now = utcNow();
        Map<String, Object> user = findUser(email);
        if (user == null || !"active".equals(user.get("account_status")) || !Boolean.TRUE.equals(user.get("email_verified"))) {
            return;
        }
        long userId = ((Number) user.get("id")).longValue();
        enforceRequestLimit(email, "password_reset");
        issueRawOtp(userId, email, "password_reset", requestIp, now);
    }

    @Transactional(noRollbackFor = AuthException.class)
    public void resetResidentPassword(ResidentResetPasswordRequest request, String requestId, String requestIp) {
        if (mailer == null || !mailer.isConfigured()) {
            throw new AuthException(HttpStatus.SERVICE_UNAVAILABLE, "EMAIL_NOT_CONFIGURED",
                    "Password reset is unavailable because email delivery is not configured.");
        }
        String email = normalizeEmail(request.email());
        LocalDateTime now = utcNow();

        List<Map<String, Object>> otpRows = jdbc.queryForList("""
                SELECT id, user_id, otp_hash, attempts, max_attempts, expires_at
                FROM email_otps
                WHERE normalized_email = ? AND purpose = 'password_reset'
                  AND consumed_at IS NULL AND invalidated_at IS NULL
                ORDER BY id DESC LIMIT 1 FOR UPDATE
                """, email);
        if (otpRows.isEmpty()) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_RESET_CODE", "Reset code is invalid or expired");
        }
        Map<String, Object> otp = otpRows.getFirst();
        long otpId = ((Number) otp.get("id")).longValue();
        int attempts = ((Number) otp.get("attempts")).intValue();
        int maxAttempts = ((Number) otp.get("max_attempts")).intValue();
        LocalDateTime expires = toLocalDateTime(otp.get("expires_at"));

        if (expires == null || !expires.isAfter(now)) {
            jdbc.update("UPDATE email_otps SET invalidated_at = ? WHERE id = ?", timestamp(now), otpId);
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_RESET_CODE", "Reset code is invalid or expired");
        }
        if (attempts >= maxAttempts) {
            jdbc.update("UPDATE email_otps SET invalidated_at = ? WHERE id = ?", timestamp(now), otpId);
            throw new AuthException(HttpStatus.TOO_MANY_REQUESTS, "OTP_MAX_ATTEMPTS", "Too many incorrect attempts");
        }

        byte[] expected = HexFormat.of().parseHex((String) otp.get("otp_hash"));
        byte[] supplied = HexFormat.of().parseHex(hmacOtp(request.otp()));
        if (!MessageDigest.isEqual(expected, supplied)) {
            int next = attempts + 1;
            jdbc.update("UPDATE email_otps SET attempts = ?, invalidated_at = ? WHERE id = ?",
                    next, next >= maxAttempts ? timestamp(now) : null, otpId);
            if (next >= maxAttempts) {
                throw new AuthException(HttpStatus.TOO_MANY_REQUESTS, "OTP_MAX_ATTEMPTS", "Too many incorrect attempts");
            }
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_RESET_CODE", "Reset code is invalid or expired");
        }

        Map<String, Object> user = findUser(email);
        if (user == null || !"active".equals(user.get("account_status")) || !Boolean.TRUE.equals(user.get("email_verified"))) {
            jdbc.update("UPDATE email_otps SET invalidated_at = ? WHERE id = ?", timestamp(now), otpId);
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_RESET_CODE", "Reset code is invalid or expired");
        }
        long userId = ((Number) user.get("id")).longValue();
        String newHash = passwordEncoder.encode(request.new_password());

        List<Map<String, Object>> creds = jdbc.queryForList(
                "SELECT id FROM resident_credentials WHERE user_id = ? LIMIT 1 FOR UPDATE", userId);
        if (creds.isEmpty()) {
            jdbc.update("""
                    INSERT INTO resident_credentials (user_id, password_hash, password_updated_at, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?)
                    """, userId, newHash, timestamp(now), timestamp(now), timestamp(now));
        } else {
            long credId = ((Number) creds.getFirst().get("id")).longValue();
            jdbc.update("""
                    UPDATE resident_credentials
                    SET password_hash = ?, failed_attempts = 0, locked_until = NULL, password_updated_at = ?, updated_at = ?
                    WHERE id = ?
                    """, newHash, timestamp(now), timestamp(now), credId);
        }

        jdbc.update("UPDATE email_otps SET consumed_at = ? WHERE id = ?", timestamp(now), otpId);
        jdbc.update("UPDATE auth_sessions SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL",
                timestamp(now), userId);
    }

    private void issueOtp(String email, String purpose, String requestIp) {
        // Apply throttling before account lookup so response timing/status does not reveal registration state.
        enforceRequestLimit(email, purpose);

        LocalDateTime now = utcNow();
        if ("signup_verification".equals(purpose)) {
            Map<String, Object> user = findUser(email);
            if (user != null) {
                if ("active".equals(user.get("account_status")) && !Boolean.TRUE.equals(user.get("email_verified"))) {
                    issueRawOtp(((Number) user.get("id")).longValue(), email, purpose, requestIp, now);
                }
                return;
            }
            List<Map<String, Object>> pending = jdbc.queryForList("""
                    SELECT id, expires_at, consumed_at FROM pending_resident_signups
                    WHERE normalized_email = ? LIMIT 1
                    """, email);
            if (!pending.isEmpty()) {
                Map<String, Object> p = pending.getFirst();
                LocalDateTime expires = toLocalDateTime(p.get("expires_at"));
                if (p.get("consumed_at") == null && expires != null && expires.isAfter(now)) {
                    issueRawOtp(null, email, purpose, requestIp, now);
                }
            }
            return;
        }

        if ("admin_login".equals(purpose)) {
            List<Map<String, Object>> admins = jdbc.queryForList("""
                    SELECT u.id
                    FROM users u
                    JOIN society_memberships sm ON sm.user_id = u.id
                    JOIN admin_credentials ac ON ac.membership_id = sm.id AND ac.society_id = sm.society_id
                    WHERE u.normalized_email = ? AND u.account_status = 'active' AND u.email_verified = TRUE
                      AND sm.status = 'active' AND sm.role IN ('admin', 'treasurer')
                      AND (ac.locked_until IS NULL OR ac.locked_until <= ?)
                    LIMIT 1
                    """, email, timestamp(now));
            if (!admins.isEmpty()) {
                issueRawOtp(((Number) admins.getFirst().get("id")).longValue(), email, purpose, requestIp, now);
            }
            return;
        }

        Map<String, Object> user = findUser(email);
        boolean eligible = user != null && "active".equals(user.get("account_status"))
                && Boolean.TRUE.equals(user.get("email_verified"));
        if (!eligible) return;

        issueRawOtp(((Number) user.get("id")).longValue(), email, purpose, requestIp, now);
    }

    private void issueRawOtp(Long userId, String email, String purpose, String requestIp, LocalDateTime now) {
        jdbc.update("""
                UPDATE email_otps SET invalidated_at = ?
                WHERE normalized_email = ? AND purpose = ? AND consumed_at IS NULL AND invalidated_at IS NULL
                """, timestamp(now), email, purpose);

        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        jdbc.update("""
                INSERT INTO email_otps (user_id, normalized_email, purpose, otp_hash, attempts,
                    max_attempts, expires_at, request_ip, created_at)
                VALUES (?, ?, ?, ?, 0, 5, ?, ?, ?)
                """, userId, email, purpose, hmacOtp(code), timestamp(now.plusMinutes(OTP_TTL_MINUTES)),
                requestIp, timestamp(now));

        // A mail failure rolls back the OTP row; the code is never logged.
        mailer.send(email, code, purpose);
    }

    private void enforceRequestLimit(String email, String purpose) {
        LocalDateTime now = utcNow();
        jdbc.update("""
                INSERT IGNORE INTO email_otp_limits
                    (normalized_email, purpose, window_started_at, request_count, last_requested_at)
                VALUES (?, ?, ?, 0, NULL)
                """, email, purpose, timestamp(now));
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT window_started_at, request_count, last_requested_at
                FROM email_otp_limits WHERE normalized_email = ? AND purpose = ? FOR UPDATE
                """, email, purpose);
        LocalDateTime started = toLocalDateTime(row.get("window_started_at"));
        LocalDateTime last = toLocalDateTime(row.get("last_requested_at"));
        if (last != null && last.isAfter(now.minusSeconds(60))) {
            throw new AuthException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Please wait before requesting another code");
        }
        int count = ((Number) row.get("request_count")).intValue();
        if (!started.isAfter(now.minusMinutes(15))) {
            started = now;
            count = 0;
        }
        if (count >= 3) {
            throw new AuthException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many code requests; try again later");
        }
        jdbc.update("""
                UPDATE email_otp_limits SET window_started_at = ?, request_count = ?, last_requested_at = ?
                WHERE normalized_email = ? AND purpose = ?
                """, timestamp(started), count + 1, timestamp(now), email, purpose);
    }

    @Transactional
    public VerifyResult verifyOtp(VerifyOtpRequest request) {
        String email = normalizeEmail(request.email());
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, user_id, otp_hash, attempts, max_attempts, expires_at
                FROM email_otps
                WHERE normalized_email = ? AND purpose = ? AND consumed_at IS NULL AND invalidated_at IS NULL
                ORDER BY id DESC LIMIT 1 FOR UPDATE
                """, email, request.purpose());
        if (rows.isEmpty()) return VerifyResult.error("INVALID_OTP", "The code is invalid or expired");
        Map<String, Object> otp = rows.getFirst();
        long otpId = ((Number) otp.get("id")).longValue();
        int attempts = ((Number) otp.get("attempts")).intValue();
        int maxAttempts = ((Number) otp.get("max_attempts")).intValue();
        LocalDateTime now = utcNow();
        LocalDateTime expires = toLocalDateTime(otp.get("expires_at"));
        if (expires == null || !expires.isAfter(now)) {
            jdbc.update("UPDATE email_otps SET invalidated_at = ? WHERE id = ?", timestamp(now), otpId);
            return VerifyResult.error("OTP_EXPIRED", "The code has expired");
        }
        if (attempts >= maxAttempts) {
            jdbc.update("UPDATE email_otps SET invalidated_at = ? WHERE id = ?", timestamp(now), otpId);
            return VerifyResult.error("OTP_MAX_ATTEMPTS", "Too many incorrect attempts");
        }
        byte[] expected = HexFormat.of().parseHex((String) otp.get("otp_hash"));
        byte[] supplied = HexFormat.of().parseHex(hmacOtp(request.otp()));
        if (!MessageDigest.isEqual(expected, supplied)) {
            int next = attempts + 1;
            jdbc.update("UPDATE email_otps SET attempts = ?, invalidated_at = ? WHERE id = ?",
                    next, next >= maxAttempts ? timestamp(now) : null, otpId);
            return VerifyResult.error(next >= maxAttempts ? "OTP_MAX_ATTEMPTS" : "INVALID_OTP",
                    next >= maxAttempts ? "Too many incorrect attempts" : "The code is invalid or expired");
        }

        if ("signup_verification".equals(request.purpose()) && otp.get("user_id") == null) {
            return completePendingResidentSignup(email, otpId, now);
        }

        Object rawUserId = otp.get("user_id");
        Map<String, Object> user = rawUserId instanceof Number num
                ? findUserById(num.longValue())
                : findUser(email);
        if (user == null || !"active".equals(user.get("account_status"))) {
            jdbc.update("UPDATE email_otps SET invalidated_at = ? WHERE id = ?", timestamp(now), otpId);
            return VerifyResult.error("INVALID_OTP", "The code is invalid or expired");
        }
        long userId = ((Number) user.get("id")).longValue();

        if ("signup_verification".equals(request.purpose())) {
            jdbc.update("UPDATE users SET email_verified = TRUE, email_verified_at = ? WHERE id = ?",
                    timestamp(now), userId);
        } else if (!Boolean.TRUE.equals(user.get("email_verified"))) {
            return VerifyResult.error("EMAIL_NOT_VERIFIED", "Verify your email before signing in");
        }

        boolean mustChangePassword = false;
        if ("admin_login".equals(request.purpose())) {
            List<Map<String, Object>> adminCreds = jdbc.queryForList("""
                    SELECT ac.must_change_password, ac.locked_until
                    FROM admin_credentials ac
                    JOIN society_memberships sm ON sm.id = ac.membership_id AND sm.society_id = ac.society_id
                    WHERE sm.user_id = ? AND sm.status = 'active' AND sm.role IN ('admin', 'treasurer')
                      AND (? IS NULL OR sm.society_id = ?)
                    LIMIT 1
                    """, userId, request.society_id(), request.society_id());
            if (adminCreds.isEmpty()) {
                jdbc.update("UPDATE email_otps SET invalidated_at = ? WHERE id = ?", timestamp(now), otpId);
                return VerifyResult.error("INVALID_OTP", "No active admin membership found for this login");
            }
            LocalDateTime lockedUntil = toLocalDateTime(adminCreds.getFirst().get("locked_until"));
            if (lockedUntil != null && lockedUntil.isAfter(now)) {
                return VerifyResult.error("ACCOUNT_LOCKED", "Account is temporarily locked");
            }
            mustChangePassword = Boolean.TRUE.equals(adminCreds.getFirst().get("must_change_password"));
        }

        jdbc.update("UPDATE email_otps SET consumed_at = ? WHERE id = ?", timestamp(now), otpId);
        SessionResult session = createSession(userId, "admin_login".equals(request.purpose()) ? "admin" : "resident", mustChangePassword);
        return VerifyResult.success(session);
    }

    private VerifyResult completePendingResidentSignup(String email, long otpId, LocalDateTime now) {
        List<Map<String, Object>> pendingRows = jdbc.queryForList("""
                SELECT id, email, normalized_email, full_name, phone, society_id, flat_id, password_hash, expires_at, consumed_at
                FROM pending_resident_signups
                WHERE normalized_email = ?
                LIMIT 1
                FOR UPDATE
                """, email);
        if (pendingRows.isEmpty()) {
            jdbc.update("UPDATE email_otps SET invalidated_at = ? WHERE id = ?", timestamp(now), otpId);
            return VerifyResult.error("INVALID_OTP", "Signup request not found or expired");
        }
        Map<String, Object> pending = pendingRows.getFirst();
        LocalDateTime pendingExpires = toLocalDateTime(pending.get("expires_at"));
        if (pending.get("consumed_at") != null || pendingExpires == null || !pendingExpires.isAfter(now)) {
            jdbc.update("UPDATE email_otps SET invalidated_at = ? WHERE id = ?", timestamp(now), otpId);
            return VerifyResult.error("OTP_EXPIRED", "Signup request has expired; please sign up again");
        }

        if (findUser(email) != null) {
            jdbc.update("UPDATE email_otps SET invalidated_at = ? WHERE id = ?", timestamp(now), otpId);
            return VerifyResult.error("INVALID_OTP", "The code is invalid or expired");
        }

        KeyHolder userKey = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO users (email, normalized_email, full_name, phone, email_verified, email_verified_at, account_status)
                    VALUES (?, ?, ?, ?, TRUE, ?, 'active')
                    """, new String[]{"id"});
            ps.setString(1, (String) pending.get("email"));
            ps.setString(2, email);
            ps.setString(3, (String) pending.get("full_name"));
            String phone = (String) pending.get("phone");
            if (phone != null) ps.setString(4, phone);
            else ps.setNull(4, Types.VARCHAR);
            ps.setObject(5, now);
            return ps;
        }, userKey);
        long userId = userKey.getKey().longValue();

        long societyId = ((Number) pending.get("society_id")).longValue();
        long flatId = ((Number) pending.get("flat_id")).longValue();

        KeyHolder membershipKey = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO society_memberships (society_id, user_id, role, status)
                    VALUES (?, ?, 'resident', 'pending')
                    """, new String[]{"id"});
            ps.setLong(1, societyId);
            ps.setLong(2, userId);
            return ps;
        }, membershipKey);
        long membershipId = membershipKey.getKey().longValue();

        jdbc.update("""
                INSERT INTO flat_members (society_id, flat_id, membership_id, is_primary)
                VALUES (?, ?, ?, TRUE)
                """, societyId, flatId, membershipId);

        String pendingPasswordHash = (String) pending.get("password_hash");
        if (pendingPasswordHash != null && !pendingPasswordHash.isBlank()) {
            jdbc.update("""
                    INSERT INTO resident_credentials (user_id, password_hash, password_updated_at, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?)
                    """, userId, pendingPasswordHash, timestamp(now), timestamp(now), timestamp(now));
        }

        jdbc.update("UPDATE pending_resident_signups SET password_hash = NULL, consumed_at = ?, updated_at = ? WHERE id = ?",
                timestamp(now), timestamp(now), pending.get("id"));
        jdbc.update("UPDATE email_otps SET user_id = ?, consumed_at = ? WHERE id = ?",
                userId, timestamp(now), otpId);

        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details)
                VALUES (?, ?, 'membership.join_requested', 'society_membership', ?, JSON_OBJECT('flat_id', ?, 'source', 'resident_signup'))
                """, societyId, userId, membershipId, flatId);

        jdbc.update("""
                INSERT INTO notifications (society_id, user_id, channel, notification_type, title, body, reference_id, reference_type)
                SELECT ?, sm.user_id, 'in_app', 'membership.join_requested', 'New resident signup request',
                       CONCAT(?, ' registered and requested approval for a flat.'), ?, 'society_membership'
                FROM society_memberships sm
                WHERE sm.society_id = ? AND sm.status = 'active' AND sm.role IN ('admin', 'treasurer')
                """, societyId, pending.get("full_name"), membershipId, societyId);

        return VerifyResult.success(createSession(userId, "resident", false));
    }

    @Transactional
    public SessionResult refresh(String cookieValue) {
        TokenParts parts = parseRefreshCookie(cookieValue);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, user_id, refresh_token_hash, expires_at, revoked_at
                FROM auth_sessions WHERE id = ? FOR UPDATE
                """, parts.sessionId());
        if (rows.isEmpty()) return null;
        Map<String, Object> row = rows.getFirst();
        long userId = ((Number) row.get("user_id")).longValue();
        String storedHash = (String) row.get("refresh_token_hash");
        String suppliedHash = sha256(parts.secret());
        LocalDateTime now = utcNow();
        LocalDateTime expires = toLocalDateTime(row.get("expires_at"));
        if (!MessageDigest.isEqual(storedHash.getBytes(StandardCharsets.US_ASCII), suppliedHash.getBytes(StandardCharsets.US_ASCII))) {
            if (row.get("revoked_at") == null) {
                jdbc.update("UPDATE auth_sessions SET revoked_at = ? WHERE id = ?", timestamp(now), parts.sessionId());
            }
            return null;
        }
        if (row.get("revoked_at") != null || expires == null || !expires.isAfter(now)) return null;
        Map<String, Object> user = findUserById(userId);
        if (user == null || !"active".equals(user.get("account_status")) || !Boolean.TRUE.equals(user.get("email_verified"))) {
            jdbc.update("UPDATE auth_sessions SET revoked_at = ? WHERE id = ?", timestamp(now), parts.sessionId());
            return null;
        }
        String nextSecret = randomToken();
        jdbc.update("""
                UPDATE auth_sessions SET refresh_token_hash = ?, expires_at = ?, last_used_at = ? WHERE id = ?
                """, sha256(nextSecret), timestamp(now.plusDays(refreshDays)), timestamp(now), parts.sessionId());
        return new SessionResult(userId, jwtService.issueAccessToken(userId), parts.sessionId() + "." + nextSecret, "resident", false);
    }

    @Transactional
    public void logout(String cookieValue) {
        if (cookieValue == null || cookieValue.isBlank()) return;
        TokenParts parts;
        try { parts = parseRefreshCookie(cookieValue); } catch (RuntimeException e) { return; }
        jdbc.update("UPDATE auth_sessions SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL",
                timestamp(utcNow()), parts.sessionId());
    }

    public Map<String, Object> getCurrentUser(long userId) {
        Map<String, Object> user = findUserById(userId);
        if (user == null) throw new AuthException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Sign in required");
        List<Map<String, Object>> memberships = jdbc.queryForList("""
                SELECT sm.id AS membership_id, sm.society_id, s.name AS society_name, s.slug,
                       sm.role, sm.status, COALESCE(ac.must_change_password, FALSE) AS must_change_password
                FROM society_memberships sm
                JOIN societies s ON s.id = sm.society_id
                LEFT JOIN admin_credentials ac ON ac.membership_id = sm.id AND ac.society_id = sm.society_id
                WHERE sm.user_id = ? ORDER BY sm.created_at
                """, userId);
        List<Map<String, Object>> flatLinks = jdbc.queryForList("""
                SELECT fm.membership_id, fm.flat_id, f.unit_number, fm.is_primary
                FROM flat_members fm
                JOIN flats f ON f.id = fm.flat_id AND f.society_id = fm.society_id
                JOIN society_memberships sm ON sm.id = fm.membership_id
                WHERE sm.user_id = ?
                ORDER BY fm.is_primary DESC, f.unit_number ASC
                """, userId);
        Map<Long, List<Map<String, Object>>> flatsByMembership = new HashMap<>();
        for (Map<String, Object> fl : flatLinks) {
            long mId = ((Number) fl.get("membership_id")).longValue();
            flatsByMembership.computeIfAbsent(mId, k -> new java.util.ArrayList<>())
                    .add(Map.of(
                            "flat_id", fl.get("flat_id"),
                            "unit_number", fl.get("unit_number"),
                            "is_primary", Boolean.TRUE.equals(fl.get("is_primary"))
                    ));
        }
        List<Map<String, Object>> enrichedMemberships = new java.util.ArrayList<>(memberships.size());
        for (Map<String, Object> m : memberships) {
            long mId = ((Number) m.get("membership_id")).longValue();
            Map<String, Object> item = new LinkedHashMap<>(m);
            item.put("must_change_password", Boolean.TRUE.equals(m.get("must_change_password")));
            item.put("flats", flatsByMembership.getOrDefault(mId, List.of()));
            enrichedMemberships.add(item);
        }
        Integer hasPwdCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM resident_credentials WHERE user_id = ?", Integer.class, userId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", user.get("id"));
        result.put("email", user.get("email"));
        result.put("full_name", user.get("full_name"));
        if (user.get("phone") != null) {
            result.put("phone", user.get("phone"));
        }
        result.put("email_verified", user.get("email_verified"));
        result.put("has_password", hasPwdCount != null && hasPwdCount > 0);
        result.put("memberships", enrichedMemberships);
        return result;
    }

    private SessionResult createSession(long userId, String portal, boolean mustChangePassword) {
        String id = UUID.randomUUID().toString();
        String secret = randomToken();
        LocalDateTime now = utcNow();
        jdbc.update("""
                INSERT INTO auth_sessions (id, user_id, refresh_token_hash, expires_at, created_at)
                VALUES (?, ?, ?, ?, ?)
                """, id, userId, sha256(secret), timestamp(now.plusDays(refreshDays)), timestamp(now));
        return new SessionResult(userId, jwtService.issueAccessToken(userId), id + "." + secret, portal, mustChangePassword);
    }

    private Map<String, Object> findUser(String email) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, email, normalized_email, full_name, phone, email_verified, account_status
                FROM users WHERE normalized_email = ? LIMIT 1
                """, email);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private Map<String, Object> findUserById(long userId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, email, normalized_email, full_name, phone, email_verified, account_status
                FROM users WHERE id = ? LIMIT 1
                """, userId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private static String normalizeEmail(String email) { return email.trim().toLowerCase(java.util.Locale.ROOT); }
    private static String blankToNull(String value) { return value == null || value.isBlank() ? null : value.trim(); }
    private static LocalDateTime utcNow() { return LocalDateTime.now(ZoneOffset.UTC); }
    private static LocalDateTime timestamp(LocalDateTime value) { return value; }

    private static LocalDateTime toLocalDateTime(Object value) {
        return switch (value) {
            case null -> null;
            case LocalDateTime ldt -> ldt;
            case java.sql.Timestamp ts -> ts.toLocalDateTime();
            case java.time.OffsetDateTime odt -> odt.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
            case java.time.Instant inst -> LocalDateTime.ofInstant(inst, ZoneOffset.UTC);
            default -> throw new IllegalStateException("Unsupported timestamp type: " + value.getClass().getName());
        };
    }

    private String hmacOtp(String otp) {
        if (otpPepper == null || otpPepper.length() < 32) {
            throw new IllegalStateException("OTP_PEPPER must be configured with at least 32 characters");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(otpPepper.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(otp.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception e) { throw new IllegalStateException("OTP digest could not be computed", e); }
    }

    private static String sha256(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static TokenParts parseRefreshCookie(String value) {
        if (value == null) throw new AuthException(HttpStatus.UNAUTHORIZED, "INVALID_SESSION", "Refresh session is invalid");
        String[] parts = value.split("\\.", 2);
        if (parts.length != 2 || parts[1].length() < 32) throw new AuthException(HttpStatus.UNAUTHORIZED, "INVALID_SESSION", "Refresh session is invalid");
        try { UUID.fromString(parts[0]); } catch (IllegalArgumentException e) {
            throw new AuthException(HttpStatus.UNAUTHORIZED, "INVALID_SESSION", "Refresh session is invalid");
        }
        return new TokenParts(parts[0], parts[1]);
    }

    private void auditAdminAuth(long societyId, Long actorUserId, String action, String note, String ip) {
        try {
            jdbc.update("""
                    INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, ip_address)
                    VALUES (?, ?, ?, 'admin_auth', ?, JSON_OBJECT('note', ?), ?)
                    """, societyId, actorUserId, action, actorUserId != null ? actorUserId : 0L, note, ip);
        } catch (Exception ignored) {
            // Never let audit-log write failure mask authentication errors.
        }
    }

    public record SessionResult(long userId, String accessToken, String refreshCookie, String portal, boolean mustChangePassword) {}
    public record VerifyResult(SessionResult session, String errorCode, String errorMessage) {
        static VerifyResult success(SessionResult session) { return new VerifyResult(session, null, null); }
        static VerifyResult error(String code, String message) { return new VerifyResult(null, code, message); }
        public boolean success() { return session != null; }
    }
    private record TokenParts(String sessionId, String secret) {}
}
