package in.pearlsociety.health;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import in.pearlsociety.common.ApiResponse;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.sql.Connection;
import java.time.Instant;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/health")
@Tag(name = "Health", description = "Service health and readiness checks")
public class HealthController {

    private final DataSource dataSource;

    public HealthController(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @GetMapping
    @Operation(summary = "Liveness check", description = "Returns 200 if the service is running. No authentication required.")
    public ResponseEntity<ApiResponse<Map<String, Object>>> health() {
        String requestId = MDC.get("requestId");
        Map<String, Object> data = Map.of(
                "status", "UP",
                "service", "pearl-society-api",
                "timestamp", Instant.now().toString()
        );
        return ResponseEntity.ok(ApiResponse.ok(data, requestId));
    }

    @GetMapping("/ready")
    @Operation(summary = "Readiness check", description = "Returns 200 if the service can connect to the database. No authentication required.")
    public ResponseEntity<ApiResponse<Map<String, Object>>> readiness() {
        String requestId = MDC.get("requestId");
        String dbStatus;
        try (Connection conn = dataSource.getConnection()) {
            dbStatus = conn.isValid(3) ? "UP" : "DOWN";
        } catch (Exception e) {
            dbStatus = "DOWN";
        }

        Map<String, Object> data = Map.of(
                "status", "UP".equals(dbStatus) ? "UP" : "DEGRADED",
                "database", dbStatus,
                "timestamp", Instant.now().toString()
        );

        if ("DOWN".equals(dbStatus)) {
            return ResponseEntity.status(503).body(ApiResponse.ok(data, requestId));
        }
        return ResponseEntity.ok(ApiResponse.ok(data, requestId));
    }
}
