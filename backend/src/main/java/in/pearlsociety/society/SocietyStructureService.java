package in.pearlsociety.society;

import in.pearlsociety.auth.AuthException;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Types;
import java.util.List;
import java.util.Map;

@Service
public class SocietyStructureService {
    private final JdbcTemplate jdbc;

    public SocietyStructureService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record CreateBuildingRequest(@NotBlank @Size(max = 80) String name) {}

    public record CreateFlatRequest(
            Long building_id,
            @NotBlank @Size(max = 40) String unit_number,
            Short floor_number,
            @DecimalMin("0.00") BigDecimal area_sqft,
            @NotNull @DecimalMin("0.00") BigDecimal monthly_maintenance) {}

    public record UpdateFlatRequest(
            Long building_id,
            Short floor_number,
            @DecimalMin("0.00") BigDecimal area_sqft,
            @DecimalMin("0.00") BigDecimal monthly_maintenance,
            Boolean active) {}

    public List<Map<String, Object>> listBuildings(long actorId, long societyId) {
        requireSocietyAdmin(actorId, societyId);
        return jdbc.queryForList("""
                SELECT id, society_id, name, active, created_at
                FROM buildings
                WHERE society_id = ?
                ORDER BY name ASC
                """, societyId);
    }

    @Transactional
    public Map<String, Object> createBuilding(long actorId, long societyId, CreateBuildingRequest req,
                                              String requestId, String ip) {
        requireSocietyAdmin(actorId, societyId);
        String name = req.name().trim();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        try {
            jdbc.update(conn -> {
                PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO buildings (society_id, name, active) VALUES (?, ?, TRUE)
                        """, new String[]{"id"});
                ps.setLong(1, societyId);
                ps.setString(2, name);
                return ps;
            }, keyHolder);
        } catch (DuplicateKeyException e) {
            throw new AuthException(HttpStatus.CONFLICT, "BUILDING_EXISTS", "A building with this name already exists in the society");
        }
        long buildingId = keyHolder.getKey().longValue();
        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, 'building.created', 'building', ?, JSON_OBJECT('name', ?), ?, ?)
                """, societyId, actorId, buildingId, name, requestId, ip);
        return Map.of("id", buildingId, "society_id", societyId, "name", name, "active", true);
    }

    public List<Map<String, Object>> listFlats(long actorId, long societyId) {
        requireSocietyAdmin(actorId, societyId);
        return jdbc.queryForList("""
                SELECT f.id, f.society_id, f.building_id, b.name AS building_name,
                       f.unit_number, f.floor_number, f.area_sqft, f.monthly_maintenance, f.active, f.created_at
                FROM flats f
                LEFT JOIN buildings b ON b.id = f.building_id AND b.society_id = f.society_id
                WHERE f.society_id = ?
                ORDER BY f.unit_number ASC
                """, societyId);
    }

    @Transactional
    public Map<String, Object> createFlat(long actorId, long societyId, CreateFlatRequest req,
                                          String requestId, String ip) {
        requireSocietyAdmin(actorId, societyId);
        if (req.building_id() != null) {
            Integer bldgCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM buildings WHERE id = ? AND society_id = ?",
                    Integer.class, req.building_id(), societyId);
            if (bldgCount == null || bldgCount == 0) {
                throw new AuthException(HttpStatus.NOT_FOUND, "BUILDING_NOT_FOUND", "Building not found in this society");
            }
        }
        String unit = req.unit_number().trim();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        try {
            jdbc.update(conn -> {
                PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO flats (society_id, building_id, unit_number, floor_number, area_sqft, monthly_maintenance, active)
                        VALUES (?, ?, ?, ?, ?, ?, TRUE)
                        """, new String[]{"id"});
                ps.setLong(1, societyId);
                if (req.building_id() != null) ps.setLong(2, req.building_id());
                else ps.setNull(2, Types.BIGINT);
                ps.setString(3, unit);
                if (req.floor_number() != null) ps.setShort(4, req.floor_number());
                else ps.setNull(4, Types.SMALLINT);
                if (req.area_sqft() != null) ps.setBigDecimal(5, req.area_sqft());
                else ps.setNull(5, Types.DECIMAL);
                ps.setBigDecimal(6, req.monthly_maintenance());
                return ps;
            }, keyHolder);
        } catch (DuplicateKeyException e) {
            throw new AuthException(HttpStatus.CONFLICT, "FLAT_EXISTS", "A flat with this unit number already exists in the society");
        }
        long flatId = keyHolder.getKey().longValue();
        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, 'flat.created', 'flat', ?, JSON_OBJECT('unit_number', ?, 'monthly_maintenance', ?), ?, ?)
                """, societyId, actorId, flatId, unit, req.monthly_maintenance(), requestId, ip);
        return Map.of(
                "id", flatId,
                "society_id", societyId,
                "unit_number", unit,
                "monthly_maintenance", req.monthly_maintenance(),
                "active", true);
    }

    @Transactional
    public Map<String, Object> updateFlat(long actorId, long societyId, long flatId, UpdateFlatRequest req,
                                          String requestId, String ip) {
        requireSocietyAdmin(actorId, societyId);
        List<Map<String, Object>> existing = jdbc.queryForList("""
                SELECT id, building_id, floor_number, area_sqft, monthly_maintenance, active
                FROM flats WHERE id = ? AND society_id = ? FOR UPDATE
                """, flatId, societyId);
        if (existing.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "FLAT_NOT_FOUND", "Flat not found in this society");
        }
        if (req.building_id() != null) {
            Integer bldgCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM buildings WHERE id = ? AND society_id = ?",
                    Integer.class, req.building_id(), societyId);
            if (bldgCount == null || bldgCount == 0) {
                throw new AuthException(HttpStatus.NOT_FOUND, "BUILDING_NOT_FOUND", "Building not found in this society");
            }
        }
        Map<String, Object> current = existing.getFirst();
        Long buildingId = req.building_id() != null ? req.building_id()
                : (current.get("building_id") instanceof Number n ? n.longValue() : null);
        Short floor = req.floor_number() != null ? req.floor_number()
                : (current.get("floor_number") instanceof Number n ? n.shortValue() : null);
        BigDecimal area = req.area_sqft() != null ? req.area_sqft() : (BigDecimal) current.get("area_sqft");
        BigDecimal maintenance = req.monthly_maintenance() != null ? req.monthly_maintenance()
                : (BigDecimal) current.get("monthly_maintenance");
        boolean active = req.active() != null ? req.active() : Boolean.TRUE.equals(current.get("active"));

        jdbc.update("""
                UPDATE flats
                SET building_id = ?, floor_number = ?, area_sqft = ?, monthly_maintenance = ?, active = ?, updated_at = UTC_TIMESTAMP(6)
                WHERE id = ? AND society_id = ?
                """, buildingId, floor, area, maintenance, active, flatId, societyId);
        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, 'flat.updated', 'flat', ?, JSON_OBJECT('monthly_maintenance', ?, 'active', ?), ?, ?)
                """, societyId, actorId, flatId, maintenance, active, requestId, ip);
        return Map.of("id", flatId, "society_id", societyId, "monthly_maintenance", maintenance, "active", active);
    }

    private void requireSocietyAdmin(long actorId, long societyId) {
        Integer adminCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM society_memberships sm
                JOIN users u ON u.id = sm.user_id
                WHERE sm.user_id = ? AND sm.society_id = ? AND sm.role = 'admin' AND sm.status = 'active'
                  AND u.account_status = 'active' AND u.email_verified = TRUE
                """, Integer.class, actorId, societyId);
        if (adminCount == null || adminCount == 0) {
            throw new AuthException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Active society admin role required");
        }
    }
}
