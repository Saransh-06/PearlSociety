package in.pearlsociety.society;

import in.pearlsociety.common.ApiResponse;
import in.pearlsociety.society.SocietyRegistrationDtos.CreateInvitationRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/operator/society-invitations")
public class OperatorInvitationController {

    private final SocietyRegistrationService registrationService;

    public OperatorInvitationController(SocietyRegistrationService registrationService) {
        this.registrationService = registrationService;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<?>> createInvitation(
            @RequestHeader(value = "X-Operator-Token", required = false) String operatorToken,
            @Valid @RequestBody(required = false) CreateInvitationRequest body,
            HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(
                        registrationService.createInvitation(operatorToken, body,
                                request.getHeader("X-Request-Id"), request.getRemoteAddr()),
                        request.getHeader("X-Request-Id")));
    }

    @GetMapping
    public ApiResponse<?> listInvitations(
            @RequestHeader(value = "X-Operator-Token", required = false) String operatorToken,
            HttpServletRequest request) {
        return ApiResponse.ok(registrationService.listInvitations(operatorToken), request.getHeader("X-Request-Id"));
    }

    @PostMapping("/{invitationId}/revoke")
    public ApiResponse<?> revokeInvitation(
            @RequestHeader(value = "X-Operator-Token", required = false) String operatorToken,
            @PathVariable long invitationId,
            HttpServletRequest request) {
        return ApiResponse.ok(
                registrationService.revokeInvitation(operatorToken, invitationId,
                        request.getHeader("X-Request-Id"), request.getRemoteAddr()),
                request.getHeader("X-Request-Id"));
    }
}
