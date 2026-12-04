package in.pearlsociety.society;

import in.pearlsociety.auth.AuthException;
import in.pearlsociety.common.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * Publicly safe read-only directory for resident signup selection.
 * Exposes only non-sensitive society, building, and flat identifiers (never bank details, dues, or member info).
 */
@RestController
@RequestMapping("/api/v1/public/societies")
public class PublicDirectoryController {

    private final JdbcTemplate jdbc;

    public PublicDirectoryController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    public ApiResponse<?> listActiveSocieties(@RequestParam(required = false) String query, HttpServletRequest request) {
        String term = query == null ? "" : query.trim();
        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT id, name, slug
                FROM societies
                WHERE active = TRUE
                  AND (? = '' OR name LIKE CONCAT('%', ?, '%') OR slug LIKE CONCAT('%', ?, '%'))
                ORDER BY name ASC
                LIMIT 50
                """, term, term, term);
        return ApiResponse.ok(items, request.getHeader("X-Request-Id"));
    }

    @GetMapping("/{societyId}/buildings")
    public ApiResponse<?> listActiveBuildings(@PathVariable long societyId, HttpServletRequest request) {
        requireActiveSociety(societyId);
        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT id, name
                FROM buildings
                WHERE society_id = ? AND active = TRUE
                ORDER BY name ASC
                """, societyId);
        return ApiResponse.ok(items, request.getHeader("X-Request-Id"));
    }

    @GetMapping("/{societyId}/flats")
    public ApiResponse<?> listActiveFlats(
            @PathVariable long societyId,
            @RequestParam(required = false) Long building_id,
            HttpServletRequest request) {
        requireActiveSociety(societyId);
        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT f.id, f.building_id, b.name AS building_name, f.unit_number
                FROM flats f
                LEFT JOIN buildings b ON b.id = f.building_id AND b.society_id = f.society_id
                WHERE f.society_id = ? AND f.active = TRUE
                  AND (? IS NULL OR f.building_id = ?)
                ORDER BY f.unit_number ASC
                """, societyId, building_id, building_id);
        return ApiResponse.ok(items, request.getHeader("X-Request-Id"));
    }

    private void requireActiveSociety(long societyId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM societies WHERE id = ? AND active = TRUE",
                Integer.class, societyId);
        if (count == null || count == 0) {
            throw new AuthException(HttpStatus.NOT_FOUND, "SOCIETY_NOT_FOUND", "Society not found");
        }
    }
}
