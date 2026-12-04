package in.pearlsociety.society;

import in.pearlsociety.auth.AuthException;
import in.pearlsociety.auth.AuthService;
import in.pearlsociety.auth.OtpDeliveryException;
import in.pearlsociety.society.SocietyRegistrationDtos.BuildingSeed;
import in.pearlsociety.society.SocietyRegistrationDtos.CreateInvitationRequest;
import in.pearlsociety.society.SocietyRegistrationDtos.FlatSeed;
import in.pearlsociety.society.SocietyRegistrationDtos.SocietyRegisterRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Invitation-gated society registration and platform-operator invitation management.
 * Disabled cleanly when {@code PLATFORM_OPERATOR_TOKEN} or {@code INVITATION_TOKEN_PEPPER}
 * are not configured, without affecting startup or existing society operations.
 */
@Service
public class SocietyRegistrationService {

    private static final Logger log = LoggerFactory.getLogger(SocietyRegistrationService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MIN_SECRET_LENGTH = 32;
    private static final int DEFAULT_INVITE_HOURS = 48;
    private static final int RATE_WINDOW_SECONDS = 900; // 15 minutes
    private static final int MAX_VALIDATE_PER_WINDOW = 15;
    private static final int MAX_REGISTER_PER_WINDOW = 10;

    private final JdbcTemplate jdbc;
    private final AuthService authService;
    private final Argon2PasswordEncoder passwordEncoder;
    private final String operatorToken;
    private final String invitationPepper;
    private final Map<String, Deque<Long>> rateWindows = new ConcurrentHashMap<>();

    @Autowired
    public SocietyRegistrationService(
            JdbcTemplate jdbc,
            @Autowired(required = false) AuthService authService,
            @Value("${pearl.platform.operator-token:}") String operatorToken,
            @Value("${pearl.platform.invitation-pepper:}") String invitationPepper) {
        this.jdbc = jdbc;
        this.authService = authService;
        this.passwordEncoder = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
        this.operatorToken = operatorToken == null ? "" : operatorToken.trim();
        this.invitationPepper = invitationPepper == null ? "" : invitationPepper.trim();
    }

    public boolean isEnabled() {
        return operatorToken.length() >= MIN_SECRET_LENGTH
                && invitationPepper.length() >= MIN_SECRET_LENGTH;
    }

    public void requireOperatorToken(String providedHeader) {
        if (!isEnabled()) {
            throw new AuthException(HttpStatus.SERVICE_UNAVAILABLE, "REGISTRATION_DISABLED",
                    "Platform operator registration is not configured");
        }
        if (providedHeader == null || providedHeader.isBlank()) {
            throw new AuthException(HttpStatus.UNAUTHORIZED, "OPERATOR_UNAUTHORIZED",
                    "Operator authorization is required");
        }
        byte[] expected = operatorToken.getBytes(StandardCharsets.UTF_8);
        byte[] actual = providedHeader.trim().getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new AuthException(HttpStatus.UNAUTHORIZED, "OPERATOR_UNAUTHORIZED",
                    "Operator authorization is required");
        }
    }

    @Transactional
    public Map<String, Object> createInvitation(String operatorHeader, CreateInvitationRequest req, String requestId, String ip) {
        requireOperatorToken(operatorHeader);
        int hours = (req != null && req.expires_in_hours() != null) ? req.expires_in_hours() : DEFAULT_INVITE_HOURS;
        String hint = (req != null && req.society_name_hint() != null && !req.society_name_hint().isBlank())
                ? req.society_name_hint().trim()
                : null;

        byte[] rawBytes = new byte[32];
        RANDOM.nextBytes(rawBytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(rawBytes);
        String tokenHash = hmacToken(rawToken);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime expiresAt = now.plusHours(hours);

        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO society_registration_invitations
                        (token_hash, society_name_hint, expires_at, created_ip)
                    VALUES (?, ?, ?, ?)
                    """, new String[]{"id"});
            ps.setString(1, tokenHash);
            if (hint != null) ps.setString(2, hint);
            else ps.setNull(2, Types.VARCHAR);
            ps.setTimestamp(3, Timestamp.valueOf(expiresAt));
            if (ip != null) ps.setString(4, ip);
            else ps.setNull(4, Types.VARCHAR);
            return ps;
        }, keyHolder);
        long invitationId = keyHolder.getKey().longValue();

        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (NULL, NULL, 'society_invitation.created', 'society_registration_invitation', ?,
                        JSON_OBJECT('expires_at', ?, 'hint', ?), ?, ?)
                """, invitationId, expiresAt.toString(), hint, requestId, ip);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("invitation_id", invitationId);
        out.put("invite_token", rawToken);
        out.put("expires_at", expiresAt.toString());
        out.put("society_name_hint", hint);
        out.put("registration_path", "/?invite=" + rawToken);
        return out;
    }

    public List<Map<String, Object>> listInvitations(String operatorHeader) {
        requireOperatorToken(operatorHeader);
        return jdbc.queryForList("""
                SELECT id, society_name_hint, expires_at, used_at, revoked_at,
                       created_society_id, created_admin_user_id, created_at
                FROM society_registration_invitations
                ORDER BY id DESC
                LIMIT 100
                """);
    }

    @Transactional
    public Map<String, Object> revokeInvitation(String operatorHeader, long invitationId, String requestId, String ip) {
        requireOperatorToken(operatorHeader);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, used_at, revoked_at
                FROM society_registration_invitations
                WHERE id = ?
                FOR UPDATE
                """, invitationId);
        if (rows.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "INVITATION_NOT_FOUND", "Invitation not found");
        }
        Map<String, Object> row = rows.getFirst();
        if (row.get("used_at") != null) {
            throw new AuthException(HttpStatus.CONFLICT, "INVITATION_ALREADY_USED", "Invitation has already been redeemed");
        }
        if (row.get("revoked_at") == null) {
            jdbc.update("""
                    UPDATE society_registration_invitations
                    SET revoked_at = UTC_TIMESTAMP(6)
                    WHERE id = ? AND used_at IS NULL AND revoked_at IS NULL
                    """, invitationId);
            jdbc.update("""
                    INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, request_id, ip_address)
                    VALUES (NULL, NULL, 'society_invitation.revoked', 'society_registration_invitation', ?, ?, ?)
                    """, invitationId, requestId, ip);
        }
        return Map.of("invitation_id", invitationId, "status", "revoked");
    }

    public Map<String, Object> validateInvitation(String rawToken, String ip) {
        if (!isEnabled()) {
            throw new AuthException(HttpStatus.SERVICE_UNAVAILABLE, "REGISTRATION_DISABLED",
                    "Society registration is currently unavailable");
        }
        enforceRateLimit("validate:" + safeIp(ip), MAX_VALIDATE_PER_WINDOW);
        if (rawToken == null || rawToken.isBlank()) {
            throw invalidInvitationException();
        }
        String tokenHash = hmacToken(rawToken.trim());
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, society_name_hint, expires_at, used_at, revoked_at
                FROM society_registration_invitations
                WHERE token_hash = ?
                LIMIT 1
                """, tokenHash);
        if (rows.isEmpty()) {
            throw invalidInvitationException();
        }
        Map<String, Object> inv = rows.getFirst();
        if (!isInvitationActive(inv, LocalDateTime.now(ZoneOffset.UTC))) {
            throw invalidInvitationException();
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("valid", true);
        res.put("expires_at", String.valueOf(inv.get("expires_at")));
        if (inv.get("society_name_hint") != null) {
            res.put("society_name_hint", inv.get("society_name_hint"));
        }
        return res;
    }

    @Transactional
    public Map<String, Object> registerSociety(SocietyRegisterRequest req, String requestId, String ip) {
        if (!isEnabled()) {
            throw new AuthException(HttpStatus.SERVICE_UNAVAILABLE, "REGISTRATION_DISABLED",
                    "Society registration is currently unavailable");
        }
        enforceRateLimit("register:" + safeIp(ip), MAX_REGISTER_PER_WINDOW);

        String tokenHash = hmacToken(req.token().trim());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        List<Map<String, Object>> invRows = jdbc.queryForList("""
                SELECT id, expires_at, used_at, revoked_at
                FROM society_registration_invitations
                WHERE token_hash = ?
                FOR UPDATE
                """, tokenHash);
        if (invRows.isEmpty() || !isInvitationActive(invRows.getFirst(), now)) {
            throw invalidInvitationException();
        }
        long invitationId = ((Number) invRows.getFirst().get("id")).longValue();

        String normalizedSlug = req.society_slug().trim().toLowerCase(Locale.ROOT);
        String normalizedEmail = req.admin_email().trim().toLowerCase(Locale.ROOT);

        validateBuildingsAndFlats(req.buildings());

        Integer slugExists = jdbc.queryForObject(
                "SELECT COUNT(*) FROM societies WHERE slug = ?", Integer.class, normalizedSlug);
        Integer emailExists = jdbc.queryForObject(
                "SELECT COUNT(*) FROM users WHERE normalized_email = ?", Integer.class, normalizedEmail);
        if ((slugExists != null && slugExists > 0) || (emailExists != null && emailExists > 0)) {
            throw new AuthException(HttpStatus.CONFLICT, "REGISTRATION_CONFLICT",
                    "Registration could not be completed with the provided details.");
        }

        // 1. Create society
        KeyHolder socKey = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO societies (name, slug, registration_number, address, upi_id, active)
                    VALUES (?, ?, ?, ?, ?, TRUE)
                    """, new String[]{"id"});
            ps.setString(1, req.society_name().trim());
            ps.setString(2, normalizedSlug);
            setNullable(ps, 3, req.registration_number());
            setNullable(ps, 4, req.address());
            setNullable(ps, 5, req.upi_id());
            return ps;
        }, socKey);
        long societyId = socKey.getKey().longValue();

        // 2. Create buildings and flats
        int totalFlats = 0;
        for (BuildingSeed b : req.buildings()) {
            KeyHolder bKey = new GeneratedKeyHolder();
            jdbc.update(conn -> {
                PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO buildings (society_id, name, active)
                        VALUES (?, ?, TRUE)
                        """, new String[]{"id"});
                ps.setLong(1, societyId);
                ps.setString(2, b.name().trim());
                return ps;
            }, bKey);
            long buildingId = bKey.getKey().longValue();

            for (FlatSeed f : b.flats()) {
                jdbc.update("""
                        INSERT INTO flats (society_id, building_id, unit_number, monthly_maintenance, active)
                        VALUES (?, ?, ?, ?, TRUE)
                        """, societyId, buildingId, f.unit_number().trim(), f.monthly_maintenance());
                totalFlats++;
            }
        }

        // 3. Create unverified admin user (must verify email via OTP before adminLogin)
        KeyHolder userKey = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO users (email, normalized_email, full_name, email_verified, account_status)
                    VALUES (?, ?, ?, FALSE, 'active')
                    """, new String[]{"id"});
            ps.setString(1, req.admin_email().trim());
            ps.setString(2, normalizedEmail);
            ps.setString(3, req.admin_name().trim());
            return ps;
        }, userKey);
        long adminUserId = userKey.getKey().longValue();

        // 4. Create active admin membership
        KeyHolder memKey = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO society_memberships (society_id, user_id, role, status, approved_by, approved_at)
                    VALUES (?, ?, 'admin', 'active', ?, UTC_TIMESTAMP(6))
                    """, new String[]{"id"});
            ps.setLong(1, societyId);
            ps.setLong(2, adminUserId);
            ps.setLong(3, adminUserId);
            return ps;
        }, memKey);
        long membershipId = memKey.getKey().longValue();

        // 5. Hash password with Argon2id and store admin credentials
        String passwordHash = passwordEncoder.encode(req.admin_password());
        jdbc.update("""
                INSERT INTO admin_credentials (society_id, membership_id, password_hash, must_change_password)
                VALUES (?, ?, ?, FALSE)
                """, societyId, membershipId, passwordHash);

        // 6. Atomically consume invitation
        int consumed = jdbc.update("""
                UPDATE society_registration_invitations
                SET used_at = UTC_TIMESTAMP(6),
                    created_society_id = ?,
                    created_admin_user_id = ?,
                    redeemed_ip = ?
                WHERE id = ? AND used_at IS NULL AND revoked_at IS NULL
                """, societyId, adminUserId, ip, invitationId);
        if (consumed != 1) {
            throw invalidInvitationException();
        }

        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, 'society_invitation.redeemed', 'society_registration_invitation', ?,
                        JSON_OBJECT('slug', ?, 'buildings_count', ?, 'flats_count', ?), ?, ?)
                """, societyId, adminUserId, invitationId, normalizedSlug, req.buildings().size(), totalFlats, requestId, ip);

        boolean otpSent = false;
        if (authService != null) {
            try {
                authService.requestOtp(normalizedEmail, "signup_verification", ip);
                otpSent = true;
            } catch (OtpDeliveryException | IllegalStateException ex) {
                log.warn("Society registration verification OTP could not be delivered societyId={} errorType={}",
                        societyId, ex.getClass().getSimpleName());
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("society_id", societyId);
        result.put("society_slug", normalizedSlug);
        result.put("admin_user_id", adminUserId);
        result.put("buildings_count", req.buildings().size());
        result.put("flats_count", totalFlats);
        result.put("email_verification_required", true);
        result.put("verification_otp_sent", otpSent);
        return result;
    }

    private static void validateBuildingsAndFlats(List<BuildingSeed> buildings) {
        Set<String> buildingNames = new HashSet<>();
        Set<String> unitNumbers = new HashSet<>();
        for (BuildingSeed b : buildings) {
            String bName = b.name().trim().toLowerCase(Locale.ROOT);
            if (!buildingNames.add(bName)) {
                throw new AuthException(HttpStatus.BAD_REQUEST, "DUPLICATE_BUILDING",
                        "Building names within a society must be unique");
            }
            for (FlatSeed f : b.flats()) {
                String unit = f.unit_number().trim().toLowerCase(Locale.ROOT);
                if (!unitNumbers.add(unit)) {
                    throw new AuthException(HttpStatus.BAD_REQUEST, "DUPLICATE_FLAT",
                            "Flat unit numbers within a society must be unique");
                }
            }
        }
    }

    private static boolean isInvitationActive(Map<String, Object> inv, LocalDateTime now) {
        if (inv.get("used_at") != null || inv.get("revoked_at") != null) {
            return false;
        }
        LocalDateTime expires = toLocalDateTime(inv.get("expires_at"));
        return expires != null && expires.isAfter(now);
    }

    private static LocalDateTime toLocalDateTime(Object val) {
        if (val instanceof Timestamp ts) return ts.toLocalDateTime();
        if (val instanceof LocalDateTime ldt) return ldt;
        return null;
    }

    private String hmacToken(String rawToken) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(invitationPepper.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(rawToken.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    private void enforceRateLimit(String bucketKey, int maxRequests) {
        long nowSec = Instant.now().getEpochSecond();
        Deque<Long> window = rateWindows.computeIfAbsent(bucketKey, k -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && nowSec - window.peekFirst() >= RATE_WINDOW_SECONDS) {
                window.pollFirst();
            }
            if (window.size() >= maxRequests) {
                throw new AuthException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                        "Too many requests. Please wait before trying again.");
            }
            window.addLast(nowSec);
        }
    }

    private static String safeIp(String ip) {
        return (ip == null || ip.isBlank()) ? "unknown" : ip.trim();
    }

    private static void setNullable(PreparedStatement ps, int index, String value) throws java.sql.SQLException {
        if (value == null || value.isBlank()) ps.setNull(index, Types.VARCHAR);
        else ps.setString(index, value.trim());
    }

    private static AuthException invalidInvitationException() {
        return new AuthException(HttpStatus.BAD_REQUEST, "INVALID_INVITATION",
                "Invitation link is invalid or has expired");
    }
}
