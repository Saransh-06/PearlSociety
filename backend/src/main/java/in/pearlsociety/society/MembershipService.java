package in.pearlsociety.society;

import in.pearlsociety.auth.AuthException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

@Service
public class MembershipService {
    private final JdbcTemplate jdbc;
    public MembershipService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<Map<String, Object>> listSocieties(String query) {
        String term = query == null ? "" : query.trim();
        return jdbc.queryForList("""
                SELECT id, name, slug, registration_number FROM societies
                WHERE active = TRUE AND (? = '' OR name LIKE CONCAT('%', ?, '%') OR slug LIKE CONCAT('%', ?, '%'))
                ORDER BY name LIMIT 50
                """, term, term, term);
    }

    @Transactional
    public Map<String, Object> requestJoin(long userId, long societyId, JoinRequestDto body, String requestId, String ip) {
        Map<String, Object> user = jdbc.query("SELECT id, full_name, email_verified FROM users WHERE id = ? AND account_status = 'active'",
                rs -> rs.next() ? Map.of("id", rs.getLong("id"), "full_name", rs.getString("full_name"), "email_verified", rs.getBoolean("email_verified")) : null,
                userId);
        if (user == null || !Boolean.TRUE.equals(user.get("email_verified"))) {
            throw new AuthException(HttpStatus.FORBIDDEN, "EMAIL_VERIFICATION_REQUIRED", "Verify your email before joining a society");
        }
        Integer societyCount = jdbc.queryForObject("SELECT COUNT(*) FROM societies WHERE id = ? AND active = TRUE", Integer.class, societyId);
        if (societyCount == null || societyCount == 0) throw new AuthException(HttpStatus.NOT_FOUND, "SOCIETY_NOT_FOUND", "Society not found");
        if (body.building_id() != null) {
            Integer bldgCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM buildings WHERE id = ? AND society_id = ? AND active = TRUE",
                    Integer.class, body.building_id(), societyId);
            if (bldgCount == null || bldgCount == 0) {
                throw new AuthException(HttpStatus.NOT_FOUND, "BUILDING_NOT_FOUND", "Selected building was not found in this society");
            }
        }
        String normalizedUnit = body.flat_unit_number().trim().replaceAll("\\s+", " ");
        List<Long> flats = jdbc.query("""
                SELECT id FROM flats
                WHERE society_id = ? AND active = TRUE
                  AND (? IS NULL OR building_id = ?)
                  AND LOWER(TRIM(unit_number)) = LOWER(?)
                LIMIT 2
                """,
                (rs, rowNum) -> rs.getLong(1), societyId, body.building_id(), body.building_id(), normalizedUnit);
        if (flats.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "FLAT_NOT_FOUND",
                    "Flat not found in the selected society and building. Please check the flat number or contact your society admin.");
        }
        if (flats.size() > 1) {
            throw new AuthException(HttpStatus.CONFLICT, "AMBIGUOUS_FLAT",
                    "Multiple flats match that unit number. Please select your building or contact your society admin.");
        }

        List<Map<String, Object>> existing = jdbc.queryForList("SELECT id, status FROM society_memberships WHERE society_id = ? AND user_id = ? FOR UPDATE", societyId, userId);
        long membershipId;
        if (!existing.isEmpty()) {
            String status = (String) existing.getFirst().get("status");
            if (!"rejected".equals(status) && !"removed".equals(status))
                throw new AuthException(HttpStatus.CONFLICT, "MEMBERSHIP_EXISTS", "A membership request or membership already exists for this society");
            membershipId = ((Number) existing.getFirst().get("id")).longValue();
            jdbc.update("DELETE FROM flat_members WHERE membership_id = ?", membershipId);
            jdbc.update("""
                    UPDATE society_memberships SET role = 'resident', status = 'pending', invited_by = NULL,
                        approved_by = NULL, approved_at = NULL, updated_at = UTC_TIMESTAMP(6)
                    WHERE id = ?
                    """, membershipId);
        } else {
            KeyHolder keyHolder = new GeneratedKeyHolder();
            jdbc.update(connection -> {
                PreparedStatement ps = connection.prepareStatement("""
                        INSERT INTO society_memberships (society_id, user_id, role, status)
                        VALUES (?, ?, 'resident', 'pending')
                        """, new String[]{"id"});
                ps.setLong(1, societyId); ps.setLong(2, userId); return ps;
            }, keyHolder);
            membershipId = keyHolder.getKey().longValue();
        }
        jdbc.update("INSERT INTO flat_members (society_id, flat_id, membership_id, is_primary) VALUES (?, ?, ?, FALSE)",
                societyId, flats.getFirst(), membershipId);
        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, 'membership.join_requested', 'society_membership', ?, JSON_OBJECT('flat_id', ?), ?, ?)
                """, societyId, userId, membershipId, flats.getFirst(), requestId, ip);
        jdbc.update("""
                INSERT INTO notifications (society_id, user_id, channel, notification_type, title, body, reference_id, reference_type)
                SELECT ?, sm.user_id, 'in_app', 'membership.join_requested', 'New resident request',
                       CONCAT(?, ' requested to join flat ', ?), ?, 'society_membership'
                FROM society_memberships sm WHERE sm.society_id = ? AND sm.status = 'active' AND sm.role IN ('admin', 'treasurer')
                """, societyId, user.get("full_name"), body.flat_unit_number().trim(), membershipId, societyId);
        return Map.of("membership_id", membershipId, "society_id", societyId, "status", "pending");
    }

    public List<Map<String, Object>> pendingRequests(long actorId, long societyId) {
        requireSocietyAdmin(actorId, societyId);
        return jdbc.queryForList("""
                SELECT sm.id AS membership_id, sm.user_id, u.full_name, u.email, sm.created_at,
                       f.id AS flat_id, f.unit_number
                FROM society_memberships sm
                JOIN users u ON u.id = sm.user_id
                JOIN flat_members fm ON fm.membership_id = sm.id AND fm.society_id = sm.society_id
                JOIN flats f ON f.id = fm.flat_id AND f.society_id = sm.society_id
                WHERE sm.society_id = ? AND sm.status = 'pending'
                ORDER BY sm.created_at ASC
                """, societyId);
    }

    @Transactional
    public Map<String, Object> approveJoin(long actorId, long societyId, long membershipId, String requestId, String ip) {
        requireSocietyAdmin(actorId, societyId);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT sm.id, sm.user_id, sm.status, fm.flat_id
                FROM society_memberships sm JOIN flat_members fm ON fm.membership_id = sm.id AND fm.society_id = sm.society_id
                JOIN users u ON u.id = sm.user_id
                WHERE sm.id = ? AND sm.society_id = ? AND u.email_verified = TRUE AND u.account_status = 'active'
                FOR UPDATE
                """, membershipId, societyId);
        if (rows.isEmpty()) throw new AuthException(HttpStatus.NOT_FOUND, "REQUEST_NOT_FOUND", "Pending join request not found");
        Map<String, Object> row = rows.getFirst();
        if (!"pending".equals(row.get("status"))) throw new AuthException(HttpStatus.CONFLICT, "REQUEST_NOT_PENDING", "Join request is not pending");
        long memberUserId = ((Number) row.get("user_id")).longValue();
        long flatId = ((Number) row.get("flat_id")).longValue();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.update("""
                UPDATE society_memberships SET status = 'active', role = 'resident', approved_by = ?, approved_at = ?, updated_at = ?
                WHERE id = ? AND society_id = ? AND status = 'pending'
                """, actorId, now, now, membershipId, societyId);
        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, 'membership.join_approved', 'society_membership', ?, JSON_OBJECT('flat_id', ?), ?, ?)
                """, societyId, actorId, membershipId, flatId, requestId, ip);
        jdbc.update("""
                INSERT INTO notifications (society_id, user_id, channel, notification_type, title, body, reference_id, reference_type)
                VALUES (?, ?, 'in_app', 'membership.join_approved', 'Society membership approved',
                        'Your request to join the society has been approved.', ?, 'society_membership')
                """, societyId, memberUserId, membershipId);
        return Map.of("membership_id", membershipId, "society_id", societyId, "flat_id", flatId, "role", "resident", "status", "active");
    }

    @Transactional
    public Map<String, Object> assignTreasurer(long actorId, long societyId, long membershipId, String requestId, String ip) {
        requireSocietyAdmin(actorId, societyId);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT sm.id, sm.user_id, sm.role FROM society_memberships sm
                JOIN users u ON u.id = sm.user_id
                WHERE sm.id = ? AND sm.society_id = ? AND sm.status = 'active'
                  AND u.email_verified = TRUE AND u.account_status = 'active'
                FOR UPDATE
                """, membershipId, societyId);
        if (rows.isEmpty()) throw new AuthException(HttpStatus.NOT_FOUND, "MEMBERSHIP_NOT_FOUND", "Active membership not found");
        String currentRole = (String) rows.getFirst().get("role");
        if ("admin".equals(currentRole)) {
            throw new AuthException(HttpStatus.CONFLICT, "CANNOT_DEMOTE_ADMIN", "Cannot change an active admin to treasurer");
        }
        long memberUserId = ((Number) rows.getFirst().get("user_id")).longValue();
        jdbc.update("UPDATE society_memberships SET role = 'treasurer', updated_at = UTC_TIMESTAMP(6) WHERE id = ? AND society_id = ?",
                membershipId, societyId);
        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, 'membership.treasurer_assigned', 'society_membership', ?, JSON_OBJECT('role', 'treasurer'), ?, ?)
                """, societyId, actorId, membershipId, requestId, ip);
        jdbc.update("""
                INSERT INTO notifications (society_id, user_id, channel, notification_type, title, body, reference_id, reference_type)
                VALUES (?, ?, 'in_app', 'membership.treasurer_assigned', 'Treasurer role assigned',
                        'You have been assigned the treasurer role for your society.', ?, 'society_membership')
                """, societyId, memberUserId, membershipId);
        return Map.of("membership_id", membershipId, "society_id", societyId, "role", "treasurer", "status", "active");
    }

    public List<Map<String, Object>> listFlats(long societyId) {
        Integer societyCount = jdbc.queryForObject("SELECT COUNT(*) FROM societies WHERE id = ? AND active = TRUE", Integer.class, societyId);
        if (societyCount == null || societyCount == 0) throw new AuthException(HttpStatus.NOT_FOUND, "SOCIETY_NOT_FOUND", "Society not found");
        return jdbc.queryForList("""
                SELECT f.id, f.unit_number, f.floor_number, b.name AS building_name
                FROM flats f
                LEFT JOIN buildings b ON b.id = f.building_id AND b.society_id = f.society_id
                WHERE f.society_id = ? AND f.active = TRUE
                ORDER BY f.unit_number ASC
                """, societyId);
    }

    public List<Map<String, Object>> listMemberships(long actorId, long societyId, String statusFilter) {
        requireSocietyAdmin(actorId, societyId);
        String status = statusFilter == null ? "" : statusFilter.trim();
        return jdbc.queryForList("""
                SELECT sm.id AS membership_id, sm.user_id, u.full_name, u.email, sm.role, sm.status,
                       sm.approved_at, sm.created_at
                FROM society_memberships sm
                JOIN users u ON u.id = sm.user_id
                WHERE sm.society_id = ? AND (? = '' OR sm.status = ?)
                ORDER BY sm.created_at DESC
                """, societyId, status, status);
    }

    @Transactional
    public Map<String, Object> rejectJoin(long actorId, long societyId, long membershipId, String requestId, String ip) {
        requireSocietyAdmin(actorId, societyId);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, user_id FROM society_memberships
                WHERE id = ? AND society_id = ? AND status = 'pending' FOR UPDATE
                """, membershipId, societyId);
        if (rows.isEmpty()) throw new AuthException(HttpStatus.NOT_FOUND, "REQUEST_NOT_FOUND", "Pending join request not found");
        long memberUserId = ((Number) rows.getFirst().get("user_id")).longValue();
        jdbc.update("UPDATE society_memberships SET status = 'rejected', updated_at = UTC_TIMESTAMP(6) WHERE id = ?", membershipId);
        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, request_id, ip_address)
                VALUES (?, ?, 'membership.join_rejected', 'society_membership', ?, ?, ?)
                """, societyId, actorId, membershipId, requestId, ip);
        jdbc.update("""
                INSERT INTO notifications (society_id, user_id, channel, notification_type, title, body, reference_id, reference_type)
                VALUES (?, ?, 'in_app', 'membership.join_rejected', 'Society request not approved',
                        'Your request to join the society was not approved. Contact the society office for details.', ?, 'society_membership')
                """, societyId, memberUserId, membershipId);
        return Map.of("membership_id", membershipId, "society_id", societyId, "status", "rejected");
    }

    private void requireSocietyAdmin(long actorId, long societyId) {
        Integer adminCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM society_memberships sm
                JOIN users u ON u.id = sm.user_id
                WHERE sm.user_id = ? AND sm.society_id = ? AND sm.role = 'admin' AND sm.status = 'active'
                  AND u.account_status = 'active' AND u.email_verified = TRUE
                """, Integer.class, actorId, societyId);
        if (adminCount == null || adminCount == 0) throw new AuthException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Active society admin role required");
    }
}
