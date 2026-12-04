package in.pearlsociety.auth;

import in.pearlsociety.common.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users")
public class UserController {
    private final AuthService authService;
    public UserController(AuthService authService) { this.authService = authService; }
    @GetMapping("/me")
    public ApiResponse<?> currentUser(Authentication authentication, HttpServletRequest request) {
        long userId = ((Number) authentication.getPrincipal()).longValue();
        return ApiResponse.ok(authService.getCurrentUser(userId), request.getHeader("X-Request-Id"));
    }
}
