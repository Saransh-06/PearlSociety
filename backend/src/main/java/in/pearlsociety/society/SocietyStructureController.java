package in.pearlsociety.society;

import in.pearlsociety.common.ApiResponse;
import in.pearlsociety.society.SocietyStructureService.CreateBuildingRequest;
import in.pearlsociety.society.SocietyStructureService.CreateFlatRequest;
import in.pearlsociety.society.SocietyStructureService.UpdateFlatRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/societies/{societyId}")
public class SocietyStructureController {
    private final SocietyStructureService structureService;

    public SocietyStructureController(SocietyStructureService structureService) {
        this.structureService = structureService;
    }

    @GetMapping("/buildings")
    public ApiResponse<?> listBuildings(Authentication auth, @PathVariable long societyId, HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(structureService.listBuildings(actorId, societyId), request.getHeader("X-Request-Id"));
    }

    @PostMapping("/buildings")
    public ResponseEntity<ApiResponse<?>> createBuilding(Authentication auth, @PathVariable long societyId,
                                                         @Valid @RequestBody CreateBuildingRequest body, HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(structureService.createBuilding(actorId, societyId, body,
                        request.getHeader("X-Request-Id"), request.getRemoteAddr()), request.getHeader("X-Request-Id")));
    }

    @GetMapping("/flats")
    public ApiResponse<?> listFlats(Authentication auth, @PathVariable long societyId, HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(structureService.listFlats(actorId, societyId), request.getHeader("X-Request-Id"));
    }

    @PostMapping("/flats")
    public ResponseEntity<ApiResponse<?>> createFlat(Authentication auth, @PathVariable long societyId,
                                                     @Valid @RequestBody CreateFlatRequest body, HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(structureService.createFlat(actorId, societyId, body,
                        request.getHeader("X-Request-Id"), request.getRemoteAddr()), request.getHeader("X-Request-Id")));
    }

    @PatchMapping("/flats/{flatId}")
    public ApiResponse<?> updateFlat(Authentication auth, @PathVariable long societyId, @PathVariable long flatId,
                                     @Valid @RequestBody UpdateFlatRequest body, HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(structureService.updateFlat(actorId, societyId, flatId, body,
                request.getHeader("X-Request-Id"), request.getRemoteAddr()), request.getHeader("X-Request-Id"));
    }
}
