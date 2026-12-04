package in.pearlsociety.society;

import in.pearlsociety.common.ApiResponse;
import in.pearlsociety.society.SocietyRegistrationDtos.SocietyRegisterRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/public/society-registration")
public class SocietyRegistrationController {

    private final SocietyRegistrationService registrationService;

    public SocietyRegistrationController(SocietyRegistrationService registrationService) {
        this.registrationService = registrationService;
    }

    @GetMapping("/validate")
    public ApiResponse<?> validate(
            @RequestParam(value = "token", required = false) String token,
            HttpServletRequest request) {
        return ApiResponse.ok(
                registrationService.validateInvitation(token, request.getRemoteAddr()),
                request.getHeader("X-Request-Id"));
    }

    @PostMapping("/register")
    public ResponseEntity<ApiResponse<?>> register(
            @Valid @RequestBody SocietyRegisterRequest body,
            HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(
                        registrationService.registerSociety(body, request.getHeader("X-Request-Id"), request.getRemoteAddr()),
                        request.getHeader("X-Request-Id")));
    }
}
