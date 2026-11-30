package in.pearlsociety.notification;

import in.pearlsociety.common.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping
    public ApiResponse<?> list(
            Authentication auth,
            @RequestParam(required = false) Boolean is_read,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int page_size,
            HttpServletRequest request) {
        long userId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(notificationService.listNotifications(userId, is_read, page, page_size),
                request.getHeader("X-Request-Id"));
    }

    @PatchMapping("/{notificationId}/read")
    public ApiResponse<?> markRead(Authentication auth, @PathVariable long notificationId, HttpServletRequest request) {
        long userId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(notificationService.markRead(userId, notificationId),
                request.getHeader("X-Request-Id"));
    }

    @PostMapping("/read-all")
    public ApiResponse<?> markAllRead(Authentication auth, HttpServletRequest request) {
        long userId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(notificationService.markAllRead(userId),
                request.getHeader("X-Request-Id"));
    }
}
