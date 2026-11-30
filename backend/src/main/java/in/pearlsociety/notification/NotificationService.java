package in.pearlsociety.notification;

import in.pearlsociety.auth.AuthException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
public class NotificationService {

    private final JdbcTemplate jdbc;

    public NotificationService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Object> listNotifications(long userId, Boolean isRead, int page, int pageSize) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;

        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT id, society_id, channel, notification_type, title, body,
                       reference_id, reference_type, is_read, read_at, created_at
                FROM notifications
                WHERE user_id = ? AND (? IS NULL OR is_read = ?)
                ORDER BY created_at DESC, id DESC
                LIMIT ? OFFSET ?
                """, userId, isRead, isRead, safeSize, offset);

        Integer total = jdbc.queryForObject("""
                SELECT COUNT(*) FROM notifications
                WHERE user_id = ? AND (? IS NULL OR is_read = ?)
                """, Integer.class, userId, isRead, isRead);

        int totalItems = total == null ? 0 : total;
        int totalPages = totalItems == 0 ? 0 : (int) Math.ceil((double) totalItems / safeSize);
        return Map.of("items", items, "pagination", Map.of(
                "page", safePage, "page_size", safeSize, "total_items", totalItems, "total_pages", totalPages));
    }

    @Transactional
    public Map<String, Object> markRead(long userId, long notificationId) {
        int updated = jdbc.update("""
                UPDATE notifications
                SET is_read = TRUE, read_at = COALESCE(read_at, UTC_TIMESTAMP(6))
                WHERE id = ? AND user_id = ?
                """, notificationId, userId);
        if (updated == 0) {
            throw new AuthException(HttpStatus.NOT_FOUND, "NOTIFICATION_NOT_FOUND", "Notification not found");
        }
        return Map.of("id", notificationId, "is_read", true);
    }

    @Transactional
    public Map<String, Object> markAllRead(long userId) {
        int updated = jdbc.update("""
                UPDATE notifications
                SET is_read = TRUE, read_at = UTC_TIMESTAMP(6)
                WHERE user_id = ? AND is_read = FALSE
                """, userId);
        return Map.of("marked_read_count", updated);
    }
}
