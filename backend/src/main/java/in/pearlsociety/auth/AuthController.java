package in.pearlsociety.auth;

import in.pearlsociety.auth.AuthDtos.AdminChangePasswordRequest;
import in.pearlsociety.auth.AuthDtos.AdminForgotPasswordRequest;
import in.pearlsociety.auth.AuthDtos.AdminLoginRequest;
import in.pearlsociety.auth.AuthDtos.AdminResetPasswordRequest;
import in.pearlsociety.auth.AuthDtos.OtpRequest;
import in.pearlsociety.auth.AuthDtos.ResidentForgotPasswordRequest;
import in.pearlsociety.auth.AuthDtos.ResidentLoginRequest;
import in.pearlsociety.auth.AuthDtos.ResidentResetPasswordRequest;
import in.pearlsociety.auth.AuthDtos.ResidentSetPasswordRequest;
import in.pearlsociety.auth.AuthDtos.ResidentSignupRequest;
import in.pearlsociety.auth.AuthDtos.SignupRequest;
import in.pearlsociety.auth.AuthDtos.VerifyOtpRequest;
import in.pearlsociety.common.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private static final String REFRESH_COOKIE = "ps_refresh";
    private final AuthService authService;
    private final boolean secureCookie;
    private final String sameSite;
    private final long refreshDays;

    public AuthController(AuthService authService,
                          @Value("${pearl.auth.refresh-cookie-secure:false}") boolean secureCookie,
                          @Value("${pearl.auth.refresh-cookie-same-site:Lax}") String sameSite,
                          @Value("${pearl.auth.refresh-token-days:7}") long refreshDays) {
        this.authService = authService;
        this.secureCookie = secureCookie;
        this.sameSite = sameSite;
        this.refreshDays = refreshDays;
    }

    @PostMapping("/signup")
    public ResponseEntity<ApiResponse<?>> signup(@Valid @RequestBody SignupRequest body, HttpServletRequest request) {
        authService.signup(body, request.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(Map.of(
                "message", "If this address can be registered, a verification code has been sent.",
                "requires_email_verification", true, "expires_in_seconds", 300,
                "resend_cooldown_seconds", 60), requestId(request)));
    }

    @PostMapping("/resident/signup")
    public ResponseEntity<ApiResponse<?>> residentSignup(@Valid @RequestBody ResidentSignupRequest body, HttpServletRequest request) {
        authService.residentSignup(body, request.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(Map.of(
                "message", "If this address can be registered, a verification code has been sent.",
                "requires_email_verification", true, "expires_in_seconds", 300,
                "resend_cooldown_seconds", 60), requestId(request)));
    }

    @PostMapping("/admin/login")
    public ResponseEntity<ApiResponse<?>> adminLogin(@Valid @RequestBody AdminLoginRequest body, HttpServletRequest request) {
        Map<String, Object> result = authService.adminLogin(body, request.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(result, requestId(request)));
    }

    @PostMapping("/admin/change-password")
    public ApiResponse<?> changeAdminPassword(Authentication auth,
                                              @Valid @RequestBody AdminChangePasswordRequest body,
                                              HttpServletRequest request) {
        long userId = ((Number) auth.getPrincipal()).longValue();
        authService.changeAdminPassword(userId, body, requestId(request), request.getRemoteAddr());
        return ApiResponse.ok(Map.of("message", "Password updated successfully"), requestId(request));
    }

    @PostMapping("/admin/forgot-password")
    public ResponseEntity<ApiResponse<?>> adminForgotPassword(@Valid @RequestBody AdminForgotPasswordRequest body,
                                                              HttpServletRequest request) {
        authService.requestAdminPasswordReset(body, request.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(Map.of(
                "message", "If an eligible admin account exists for this society, a password reset code has been sent.",
                "expires_in_seconds", 300,
                "resend_cooldown_seconds", 60), requestId(request)));
    }

    @PostMapping("/admin/reset-password")
    public ApiResponse<?> adminResetPassword(@Valid @RequestBody AdminResetPasswordRequest body,
                                             HttpServletRequest request) {
        authService.resetAdminPassword(body, requestId(request), request.getRemoteAddr());
        return ApiResponse.ok(Map.of(
                "message", "Password has been reset. Please sign in with your new password."), requestId(request));
    }

    @PostMapping("/resident/login")
    public ResponseEntity<ApiResponse<?>> residentLogin(@Valid @RequestBody ResidentLoginRequest body,
                                                        HttpServletRequest request) {
        AuthService.SessionResult session = authService.residentLogin(body, request.getRemoteAddr());
        ResponseCookie cookie = refreshCookie(session.refreshCookie());
        Map<String, Object> profile = authService.getCurrentUser(session.userId());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("access_token", session.accessToken());
        payload.put("token_type", "Bearer");
        payload.put("expires_in", 900);
        payload.put("portal", session.portal());
        payload.put("must_change_password", session.mustChangePassword());
        payload.put("user", profile);
        return ResponseEntity.ok().header("Set-Cookie", cookie.toString())
                .body(ApiResponse.ok(payload, requestId(request)));
    }

    @PostMapping("/resident/password")
    public ApiResponse<?> setOrChangeResidentPassword(Authentication auth,
                                                      @Valid @RequestBody ResidentSetPasswordRequest body,
                                                      HttpServletRequest request) {
        long userId = ((Number) auth.getPrincipal()).longValue();
        authService.setOrChangeResidentPassword(userId, body, requestId(request), request.getRemoteAddr());
        return ApiResponse.ok(Map.of("message", "Resident password saved successfully"), requestId(request));
    }

    @PostMapping("/resident/forgot-password")
    public ResponseEntity<ApiResponse<?>> residentForgotPassword(@Valid @RequestBody ResidentForgotPasswordRequest body,
                                                                 HttpServletRequest request) {
        authService.requestResidentPasswordReset(body, request.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(Map.of(
                "message", "If an eligible account exists, a password reset code has been sent.",
                "expires_in_seconds", 300,
                "resend_cooldown_seconds", 60), requestId(request)));
    }

    @PostMapping("/resident/reset-password")
    public ApiResponse<?> residentResetPassword(@Valid @RequestBody ResidentResetPasswordRequest body,
                                                HttpServletRequest request) {
        authService.resetResidentPassword(body, requestId(request), request.getRemoteAddr());
        return ApiResponse.ok(Map.of(
                "message", "Password has been reset. Please sign in with your new password."), requestId(request));
    }

    @PostMapping("/otp/request")
    public ApiResponse<?> requestOtp(@Valid @RequestBody OtpRequest body, HttpServletRequest request) {
        authService.requestOtp(body.email(), body.purpose(), request.getRemoteAddr());
        return ApiResponse.ok(Map.of("message", "If this email is eligible, a verification code has been sent.",
                "expires_in_seconds", 300, "resend_cooldown_seconds", 60), requestId(request));
    }

    @PostMapping("/otp/verify")
    public ResponseEntity<ApiResponse<?>> verifyOtp(@Valid @RequestBody VerifyOtpRequest body, HttpServletRequest request) {
        AuthService.VerifyResult result = authService.verifyOtp(body);
        if (!result.success()) {
            HttpStatus status = switch (result.errorCode()) {
                case "RATE_LIMITED" -> HttpStatus.TOO_MANY_REQUESTS;
                case "ACCOUNT_LOCKED" -> HttpStatus.LOCKED;
                default -> HttpStatus.BAD_REQUEST;
            };
            return ResponseEntity.status(status).body(ApiResponse.error(result.errorCode(), result.errorMessage(), requestId(request)));
        }
        AuthService.SessionResult session = result.session();
        ResponseCookie cookie = refreshCookie(session.refreshCookie());
        Map<String, Object> profile = authService.getCurrentUser(session.userId());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("access_token", session.accessToken());
        payload.put("token_type", "Bearer");
        payload.put("expires_in", 900);
        payload.put("portal", session.portal());
        payload.put("must_change_password", session.mustChangePassword());
        payload.put("user", profile);
        return ResponseEntity.ok().header("Set-Cookie", cookie.toString())
                .body(ApiResponse.ok(payload, requestId(request)));
    }

    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<?>> refresh(@CookieValue(name = REFRESH_COOKIE, required = false) String cookie,
                                                  HttpServletRequest request) {
        AuthService.SessionResult result;
        try { result = authService.refresh(cookie); } catch (AuthException e) { result = null; }
        if (result == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .header("Set-Cookie", clearRefreshCookie().toString())
                .body(ApiResponse.error("INVALID_SESSION", "Refresh session is invalid or expired", requestId(request)));
        return ResponseEntity.ok().header("Set-Cookie", refreshCookie(result.refreshCookie()).toString())
                .body(ApiResponse.ok(Map.of("access_token", result.accessToken(), "token_type", "Bearer", "expires_in", 900), requestId(request)));
    }

    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<?>> logout(@CookieValue(name = REFRESH_COOKIE, required = false) String cookie,
                                                 HttpServletRequest request) {
        authService.logout(cookie);
        return ResponseEntity.ok().header("Set-Cookie", clearRefreshCookie().toString())
                .body(ApiResponse.ok(Map.of("message", "Signed out"), requestId(request)));
    }

    private ResponseCookie refreshCookie(String value) {
        return ResponseCookie.from(REFRESH_COOKIE, value).httpOnly(true).secure(secureCookie)
                .sameSite(sameSite).path("/api/v1/auth").maxAge(Duration.ofDays(refreshDays)).build();
    }

    private ResponseCookie clearRefreshCookie() {
        return ResponseCookie.from(REFRESH_COOKIE, "").httpOnly(true).secure(secureCookie)
                .sameSite(sameSite).path("/api/v1/auth").maxAge(Duration.ZERO).build();
    }

    private static String requestId(HttpServletRequest request) { return request.getHeader("X-Request-Id"); }
}
