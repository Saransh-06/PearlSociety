package in.pearlsociety.society;

import in.pearlsociety.common.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class SocietyController {
    private final MembershipService membershipService;

    public SocietyController(MembershipService membershipService) {
        this.membershipService = membershipService;
    }

    @GetMapping("/societies")
    public ApiResponse<?> list(@RequestParam(required = false) String query, HttpServletRequest request) {
        return ApiResponse.ok(membershipService.listSocieties(query), request.getHeader("X-Request-Id"));
    }

    @GetMapping("/societies/{societyId}/flats")
    public ApiResponse<?> listFlats(@PathVariable long societyId, HttpServletRequest request) {
        return ApiResponse.ok(membershipService.listFlats(societyId), request.getHeader("X-Request-Id"));
    }

    @PostMapping("/societies/{societyId}/join-requests")
    public ResponseEntity<ApiResponse<?>> requestJoin(Authentication auth, @PathVariable long societyId,
                                                      @Valid @RequestBody JoinRequestDto body, HttpServletRequest request) {
        long userId = ((Number) auth.getPrincipal()).longValue();
        Map<String, Object> result = membershipService.requestJoin(userId, societyId, body,
                request.getHeader("X-Request-Id"), request.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(result, request.getHeader("X-Request-Id")));
    }

    @GetMapping("/admin/societies/{societyId}/memberships")
    public ApiResponse<?> listMemberships(Authentication auth, @PathVariable long societyId,
                                          @RequestParam(required = false) String status, HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(membershipService.listMemberships(actorId, societyId, status), request.getHeader("X-Request-Id"));
    }

    @PostMapping("/admin/societies/{societyId}/memberships/{membershipId}/approve")
    public ApiResponse<?> approveJoin(Authentication auth, @PathVariable long societyId,
                                      @PathVariable long membershipId, HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(membershipService.approveJoin(actorId, societyId, membershipId,
                request.getHeader("X-Request-Id"), request.getRemoteAddr()), request.getHeader("X-Request-Id"));
    }

    @GetMapping("/admin/societies/{societyId}/join-requests")
    public ApiResponse<?> pendingRequests(Authentication auth, @PathVariable long societyId, HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(membershipService.pendingRequests(actorId, societyId), request.getHeader("X-Request-Id"));
    }

    @PostMapping("/admin/societies/{societyId}/memberships/{membershipId}/reject")
    public ApiResponse<?> rejectJoin(Authentication auth, @PathVariable long societyId,
                                     @PathVariable long membershipId, HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(membershipService.rejectJoin(actorId, societyId, membershipId,
                request.getHeader("X-Request-Id"), request.getRemoteAddr()), request.getHeader("X-Request-Id"));
    }

    @PostMapping("/admin/societies/{societyId}/memberships/{membershipId}/treasurer")
    public ApiResponse<?> assignTreasurer(Authentication auth, @PathVariable long societyId,
                                          @PathVariable long membershipId, HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(membershipService.assignTreasurer(actorId, societyId, membershipId,
                request.getHeader("X-Request-Id"), request.getRemoteAddr()), request.getHeader("X-Request-Id"));
    }
}
