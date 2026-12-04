package in.pearlsociety.invoice;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.pearlsociety.auth.AuthException;
import in.pearlsociety.auth.EmailSender;
import in.pearlsociety.auth.OtpDeliveryException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.PreparedStatement;
import java.sql.Types;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Admin-initiated payment reminder service using the configured {@link EmailSender}.
 * Enforces society scoping, 24h per-flat cooldown, hourly rate limits, and audit logging.
 * Email delivery failures never block invoice creation or payment workflows.
 */
@Service
public class ReminderService {

    public static final int COOLDOWN_HOURS = 24;
    public static final int MAX_ADMIN_REMINDERS_PER_HOUR = 20;

    private final JdbcTemplate jdbc;
    private final EmailSender emailSender;
    private final ObjectMapper objectMapper;

    @Autowired
    public ReminderService(
            JdbcTemplate jdbc,
            @Autowired(required = false) EmailSender emailSender,
            ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.emailSender = emailSender;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> previewReminder(
            long actorId,
            long societyId,
            long flatId,
            List<Long> invoiceIds,
            String customMessage) {
        requireSocietyAdmin(actorId, societyId);
        ReminderContext ctx = loadContext(societyId, flatId, invoiceIds, customMessage);
        boolean providerReady = emailSender != null && emailSender.isConfigured();

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("flat_id", flatId);
        res.put("unit_number", ctx.unitNumber());
        res.put("society_name", ctx.societyName());
        res.put("resident_name", ctx.residentName());
        res.put("resident_has_email", ctx.recipientEmail() != null);
        res.put("recipient_masked_email", maskEmail(ctx.recipientEmail()));
        res.put("invoices", ctx.invoices());
        res.put("total_balance", ctx.totalBalance());
        res.put("message_preview", ctx.messageBody());
        res.put("email_provider_configured", providerReady);
        return res;
    }

    public Map<String, Object> sendReminder(
            long actorId,
            long societyId,
            long flatId,
            List<Long> invoiceIds,
            String customMessage,
            String requestId,
            String ip) {
        requireSocietyAdmin(actorId, societyId);
        ReminderContext ctx = loadContext(societyId, flatId, invoiceIds, customMessage);

        if (ctx.recipientEmail() == null) {
            throw new AuthException(HttpStatus.UNPROCESSABLE_ENTITY, "NO_RESIDENT_EMAIL",
                    "No active verified resident email is linked to flat " + ctx.unitNumber());
        }

        Integer recentForFlat = jdbc.queryForObject("""
                SELECT COUNT(*) FROM payment_reminders
                WHERE society_id = ? AND flat_id = ? AND status = 'sent'
                  AND created_at >= DATE_SUB(UTC_TIMESTAMP(6), INTERVAL ? HOUR)
                """, Integer.class, societyId, flatId, COOLDOWN_HOURS);
        if (recentForFlat != null && recentForFlat > 0) {
            throw new AuthException(HttpStatus.TOO_MANY_REQUESTS, "REMINDER_COOLDOWN",
                    "A payment reminder was already sent to flat " + ctx.unitNumber()
                            + " within the last " + COOLDOWN_HOURS + " hours.");
        }

        Integer recentByAdmin = jdbc.queryForObject("""
                SELECT COUNT(*) FROM payment_reminders
                WHERE society_id = ? AND sent_by = ?
                  AND created_at >= DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 1 HOUR)
                """, Integer.class, societyId, actorId);
        if (recentByAdmin != null && recentByAdmin >= MAX_ADMIN_REMINDERS_PER_HOUR) {
            throw new AuthException(HttpStatus.TOO_MANY_REQUESTS, "REMINDER_RATE_LIMIT",
                    "Hourly reminder limit reached. Please wait before sending more reminders.");
        }

        String invoiceIdsJson = serializeIds(ctx.invoiceIds());

        if (emailSender == null || !emailSender.isConfigured()) {
            long failedId = recordAttempt(societyId, flatId, ctx.recipientUserId(), invoiceIdsJson,
                    ctx.messageBody(), "failed", "Email provider is not configured", actorId);
            auditReminder(societyId, actorId, failedId, flatId, "payment_reminder.failed",
                    "Email provider is not configured", requestId, ip);
            throw new AuthException(HttpStatus.SERVICE_UNAVAILABLE, "EMAIL_NOT_CONFIGURED",
                    "Email provider is not configured. Configure Brevo or SMTP in environment settings before sending reminders.");
        }

        String subject = ctx.societyName() + " — Payment Reminder for Flat " + ctx.unitNumber();
        try {
            emailSender.sendTransactionalEmail(ctx.recipientEmail(), subject, ctx.messageBody());
        } catch (OtpDeliveryException | IllegalStateException ex) {
            String errMsg = ex.getMessage() != null ? ex.getMessage() : "Email delivery failed";
            if (errMsg.length() > 500) errMsg = errMsg.substring(0, 500);
            long failedId = recordAttempt(societyId, flatId, ctx.recipientUserId(), invoiceIdsJson,
                    ctx.messageBody(), "failed", errMsg, actorId);
            auditReminder(societyId, actorId, failedId, flatId, "payment_reminder.failed", errMsg, requestId, ip);
            throw new AuthException(HttpStatus.SERVICE_UNAVAILABLE, "EMAIL_DELIVERY_FAILED",
                    "Unable to deliver reminder email. Verify mail provider settings and try again.");
        }

        long reminderId = recordAttempt(societyId, flatId, ctx.recipientUserId(), invoiceIdsJson,
                ctx.messageBody(), "sent", null, actorId);
        auditReminder(societyId, actorId, reminderId, flatId, "payment_reminder.sent",
                "Sent reminder for " + ctx.invoiceIds().size() + " invoice(s)", requestId, ip);

        return Map.of(
                "reminder_id", reminderId,
                "status", "sent",
                "flat_id", flatId,
                "unit_number", ctx.unitNumber(),
                "invoice_count", ctx.invoiceIds().size(),
                "total_balance", ctx.totalBalance());
    }

    private ReminderContext loadContext(long societyId, long flatId, List<Long> requestedInvoiceIds, String customMessage) {
        if (requestedInvoiceIds == null || requestedInvoiceIds.isEmpty()) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVOICES_REQUIRED", "Select at least one unpaid invoice");
        }

        List<Map<String, Object>> flatRows = jdbc.queryForList("""
                SELECT f.id, f.unit_number, s.name AS society_name
                FROM flats f
                JOIN societies s ON s.id = f.society_id
                WHERE f.id = ? AND f.society_id = ? AND f.active = TRUE
                LIMIT 1
                """, flatId, societyId);
        if (flatRows.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "FLAT_NOT_FOUND", "Active flat not found in this society");
        }
        String unitNumber = (String) flatRows.getFirst().get("unit_number");
        String societyName = (String) flatRows.getFirst().get("society_name");

        List<Map<String, Object>> residentRows = jdbc.queryForList("""
                SELECT u.id AS user_id, u.full_name, u.email
                FROM flat_members fm
                JOIN society_memberships sm ON sm.id = fm.membership_id AND sm.society_id = fm.society_id
                JOIN users u ON u.id = sm.user_id
                WHERE fm.society_id = ? AND fm.flat_id = ?
                  AND sm.status = 'active' AND u.account_status = 'active' AND u.email_verified = TRUE
                ORDER BY fm.is_primary DESC, fm.id ASC
                LIMIT 1
                """, societyId, flatId);

        Long residentUserId = residentRows.isEmpty() ? null : ((Number) residentRows.getFirst().get("user_id")).longValue();
        String residentName = residentRows.isEmpty() ? "Resident" : (String) residentRows.getFirst().get("full_name");
        String recipientEmail = residentRows.isEmpty() ? null : (String) residentRows.getFirst().get("email");

        String placeholders = requestedInvoiceIds.stream().map(id -> "?").collect(Collectors.joining(","));
        Object[] params = new Object[2 + requestedInvoiceIds.size()];
        params[0] = societyId;
        params[1] = flatId;
        for (int i = 0; i < requestedInvoiceIds.size(); i++) {
            params[2 + i] = requestedInvoiceIds.get(i);
        }

        List<Map<String, Object>> invoices = jdbc.queryForList("""
                SELECT id, billing_period, category, title, description, due_date, balance_amount, status
                FROM invoices
                WHERE society_id = ? AND flat_id = ?
                  AND status IN ('unpaid', 'partially_paid', 'overdue')
                  AND balance_amount > 0.00
                  AND id IN (""" + placeholders + ") ORDER BY due_date ASC, id ASC", params);

        if (invoices.isEmpty()) {
            throw new AuthException(HttpStatus.UNPROCESSABLE_ENTITY, "NO_UNPAID_INVOICES",
                    "No open unpaid invoices found for the selected flat and invoice IDs");
        }

        BigDecimal totalBalance = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        List<Long> validIds = new java.util.ArrayList<>(invoices.size());
        StringBuilder invoiceLines = new StringBuilder();
        for (Map<String, Object> inv : invoices) {
            long invId = ((Number) inv.get("id")).longValue();
            validIds.add(invId);
            BigDecimal bal = ((BigDecimal) inv.get("balance_amount")).setScale(2, RoundingMode.HALF_UP);
            totalBalance = totalBalance.add(bal);
            String label = inv.get("title") != null ? (String) inv.get("title") : (String) inv.get("billing_period");
            invoiceLines.append("- ").append(label)
                    .append(" (Due ").append(inv.get("due_date")).append("): Rs. ")
                    .append(bal.toPlainString()).append("\n");
        }

        String note = (customMessage != null && !customMessage.isBlank()) ? customMessage.trim() : "";
        String messageBody = "Dear " + residentName + ",\n\n"
                + "This is a payment reminder from " + societyName + " for Flat " + unitNumber + ".\n\n"
                + "Pending invoice(s):\n"
                + invoiceLines
                + "Total Balance Due: Rs. " + totalBalance.toPlainString() + "\n"
                + (note.isEmpty() ? "" : "\nMessage from Society Admin:\n" + note + "\n")
                + "\nPlease upload your payment proof in the Pearl Society portal after completing payment.\n";

        if (messageBody.length() > 980) {
            messageBody = messageBody.substring(0, 980);
        }

        return new ReminderContext(unitNumber, societyName, residentUserId, residentName, recipientEmail,
                invoices, validIds, totalBalance, messageBody);
    }

    private long recordAttempt(long societyId, long flatId, Long recipientUserId, String invoiceIdsJson,
                               String message, String status, String errorMessage, long sentBy) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO payment_reminders
                        (society_id, flat_id, recipient_user_id, invoice_ids_json, message, status, error_message, sent_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, new String[]{"id"});
            ps.setLong(1, societyId);
            ps.setLong(2, flatId);
            if (recipientUserId != null) ps.setLong(3, recipientUserId);
            else ps.setNull(3, Types.BIGINT);
            ps.setString(4, invoiceIdsJson);
            ps.setString(5, message);
            ps.setString(6, status);
            if (errorMessage != null) ps.setString(7, errorMessage);
            else ps.setNull(7, Types.VARCHAR);
            ps.setLong(8, sentBy);
            return ps;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    private void auditReminder(long societyId, long actorId, long reminderId, long flatId,
                               String action, String note, String requestId, String ip) {
        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, ?, 'payment_reminder', ?, JSON_OBJECT('flat_id', ?, 'note', ?), ?, ?)
                """, societyId, actorId, action, reminderId, flatId, note, requestId, ip);
    }

    private String serializeIds(List<Long> ids) {
        try {
            return objectMapper.writeValueAsString(ids);
        } catch (Exception e) {
            return ids.toString();
        }
    }

    private static String maskEmail(String email) {
        if (email == null || !email.contains("@")) return null;
        int at = email.indexOf('@');
        if (at <= 1) return "***" + email.substring(at);
        return email.charAt(0) + "***" + email.substring(at);
    }

    private void requireSocietyAdmin(long actorId, long societyId) {
        Integer adminCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM society_memberships sm
                JOIN users u ON u.id = sm.user_id
                WHERE sm.user_id = ? AND sm.society_id = ? AND sm.role = 'admin' AND sm.status = 'active'
                  AND u.account_status = 'active' AND u.email_verified = TRUE
                """, Integer.class, actorId, societyId);
        if (adminCount == null || adminCount == 0) {
            throw new AuthException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Active society admin role required");
        }
    }

    private record ReminderContext(
            String unitNumber,
            String societyName,
            Long recipientUserId,
            String residentName,
            String recipientEmail,
            List<Map<String, Object>> invoices,
            List<Long> invoiceIds,
            BigDecimal totalBalance,
            String messageBody) {}
}
