package in.pearlsociety.invoice;

import in.pearlsociety.auth.AuthException;
import in.pearlsociety.invoice.InvoiceDtos.CreateInvoiceRequest;
import in.pearlsociety.invoice.InvoiceDtos.GenerateInvoicesRequest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class InvoiceService {
    private final JdbcTemplate jdbc;

    public InvoiceService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Map<String, Object> createInvoice(long actorId, long societyId, CreateInvoiceRequest req,
                                             String requestId, String ip) {
        requireSocietyAdmin(actorId, societyId);
        List<Map<String, Object>> flats = jdbc.queryForList("""
                SELECT id, unit_number, monthly_maintenance, active
                FROM flats WHERE id = ? AND society_id = ?
                """, req.flat_id(), societyId);
        if (flats.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "FLAT_NOT_FOUND", "Flat not found in this society");
        }
        Map<String, Object> flat = flats.getFirst();
        if (!Boolean.TRUE.equals(flat.get("active"))) {
            throw new AuthException(HttpStatus.UNPROCESSABLE_ENTITY, "FLAT_INACTIVE", "Cannot bill an inactive flat");
        }
        BigDecimal total = (req.total_amount() != null
                ? req.total_amount()
                : (BigDecimal) flat.get("monthly_maintenance")).setScale(2, RoundingMode.HALF_UP);
        String description = req.description() != null && !req.description().isBlank()
                ? req.description().trim()
                : "Maintenance " + req.billing_period();

        KeyHolder keyHolder = new GeneratedKeyHolder();
        try {
            jdbc.update(conn -> {
                PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO invoices (society_id, flat_id, billing_period, description, due_date,
                                              total_amount, paid_amount, balance_amount, status)
                        VALUES (?, ?, ?, ?, ?, ?, 0.00, ?, 'unpaid')
                        """, new String[]{"id"});
                ps.setLong(1, societyId);
                ps.setLong(2, req.flat_id());
                ps.setString(3, req.billing_period());
                ps.setString(4, description);
                ps.setDate(5, Date.valueOf(req.due_date()));
                ps.setBigDecimal(6, total);
                ps.setBigDecimal(7, total);
                return ps;
            }, keyHolder);
        } catch (DuplicateKeyException e) {
            throw new AuthException(HttpStatus.CONFLICT, "DUPLICATE_BILLING_PERIOD",
                    "An invoice for this flat and billing period already exists");
        }
        long invoiceId = keyHolder.getKey().longValue();
        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, 'invoice.created', 'invoice', ?, JSON_OBJECT('flat_id', ?, 'billing_period', ?, 'total_amount', ?), ?, ?)
                """, societyId, actorId, invoiceId, req.flat_id(), req.billing_period(), total, requestId, ip);

        return Map.of(
                "id", invoiceId,
                "society_id", societyId,
                "flat_id", req.flat_id(),
                "billing_period", req.billing_period(),
                "description", description,
                "due_date", req.due_date().toString(),
                "total_amount", total,
                "paid_amount", BigDecimal.ZERO.setScale(2),
                "balance_amount", total,
                "status", "unpaid");
    }

    /**
     * Idempotent monthly invoice generation: locks active flats and existing period invoices
     * inside a single transaction so retries never create duplicate bills.
     */
    @Transactional
    public Map<String, Object> generateMonthlyInvoices(long actorId, long societyId, GenerateInvoicesRequest req,
                                                       String requestId, String ip) {
        requireSocietyAdmin(actorId, societyId);
        List<Map<String, Object>> activeFlats = jdbc.queryForList("""
                SELECT id, unit_number, monthly_maintenance
                FROM flats
                WHERE society_id = ? AND active = TRUE
                ORDER BY id ASC
                FOR UPDATE
                """, societyId);

        Set<Long> requestedFlatIds = req.flat_ids() != null && !req.flat_ids().isEmpty()
                ? new HashSet<>(req.flat_ids())
                : null;

        List<Long> existingFlatIds = jdbc.query("""
                SELECT flat_id FROM invoices
                WHERE society_id = ? AND billing_period = ?
                FOR UPDATE
                """, (rs, rowNum) -> rs.getLong(1), societyId, req.billing_period());
        Set<Long> alreadyBilled = new HashSet<>(existingFlatIds);

        String description = req.description() != null && !req.description().isBlank()
                ? req.description().trim()
                : "Maintenance " + req.billing_period();

        int createdCount = 0;
        int skippedCount = 0;
        for (Map<String, Object> flat : activeFlats) {
            long flatId = ((Number) flat.get("id")).longValue();
            if (requestedFlatIds != null && !requestedFlatIds.contains(flatId)) {
                continue;
            }
            if (alreadyBilled.contains(flatId)) {
                skippedCount++;
                continue;
            }
            BigDecimal amount = ((BigDecimal) flat.get("monthly_maintenance")).setScale(2, RoundingMode.HALF_UP);
            jdbc.update("""
                    INSERT INTO invoices (society_id, flat_id, billing_period, description, due_date,
                                          total_amount, paid_amount, balance_amount, status)
                    VALUES (?, ?, ?, ?, ?, ?, 0.00, ?, 'unpaid')
                    """, societyId, flatId, req.billing_period(), description, Date.valueOf(req.due_date()), amount, amount);
            createdCount++;
        }

        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, 'invoice.batch_generated', 'society', ?,
                        JSON_OBJECT('billing_period', ?, 'created_count', ?, 'skipped_existing_count', ?), ?, ?)
                """, societyId, actorId, societyId, req.billing_period(), createdCount, skippedCount, requestId, ip);

        return Map.of(
                "society_id", societyId,
                "billing_period", req.billing_period(),
                "created_count", createdCount,
                "skipped_existing_count", skippedCount);
    }

    public Map<String, Object> listAdminInvoices(long actorId, long societyId, String billingPeriod,
                                                 String status, Long flatId, int page, int pageSize) {
        requireSocietyAdmin(actorId, societyId);
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;

        String periodFilter = billingPeriod == null ? "" : billingPeriod.trim();
        String statusFilter = status == null ? "" : status.trim();

        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT i.id, i.society_id, i.flat_id, f.unit_number, i.billing_period, i.description,
                       i.due_date, i.total_amount, i.paid_amount, i.balance_amount, i.status, i.created_at
                FROM invoices i
                JOIN flats f ON f.id = i.flat_id AND f.society_id = i.society_id
                WHERE i.society_id = ?
                  AND (? = '' OR i.billing_period = ?)
                  AND (? = '' OR i.status = ?)
                  AND (? IS NULL OR i.flat_id = ?)
                ORDER BY i.due_date DESC, i.id DESC
                LIMIT ? OFFSET ?
                """, societyId, periodFilter, periodFilter, statusFilter, statusFilter, flatId, flatId, safeSize, offset);

        Integer total = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM invoices i
                WHERE i.society_id = ?
                  AND (? = '' OR i.billing_period = ?)
                  AND (? = '' OR i.status = ?)
                  AND (? IS NULL OR i.flat_id = ?)
                """, Integer.class, societyId, periodFilter, periodFilter, statusFilter, statusFilter, flatId, flatId);

        int totalItems = total == null ? 0 : total;
        int totalPages = totalItems == 0 ? 0 : (int) Math.ceil((double) totalItems / safeSize);

        return Map.of(
                "items", items,
                "pagination", Map.of(
                        "page", safePage,
                        "page_size", safeSize,
                        "total_items", totalItems,
                        "total_pages", totalPages));
    }

    public Map<String, Object> getAdminDashboard(long actorId, long societyId, String billingPeriod) {
        requireSocietyAdmin(actorId, societyId);
        Map<String, Object> society = findActiveSociety(societyId);
        Integer totalFlats = jdbc.queryForObject(
                "SELECT COUNT(*) FROM flats WHERE society_id = ? AND active = TRUE",
                Integer.class, societyId);
        String periodFilter = billingPeriod == null ? "" : billingPeriod.trim();
        Map<String, Object> totals = jdbc.queryForMap("""
                SELECT COALESCE(SUM(total_amount), 0.00) AS total_billed,
                       COALESCE(SUM(paid_amount), 0.00) AS total_collected,
                       COALESCE(SUM(balance_amount), 0.00) AS total_outstanding,
                       SUM(CASE WHEN status = 'unpaid' THEN 1 ELSE 0 END) AS unpaid_count,
                       SUM(CASE WHEN status = 'partially_paid' THEN 1 ELSE 0 END) AS partially_paid_count,
                       SUM(CASE WHEN status = 'paid' THEN 1 ELSE 0 END) AS paid_count,
                       SUM(CASE WHEN status = 'overdue' THEN 1 ELSE 0 END) AS overdue_count
                FROM invoices
                WHERE society_id = ? AND status <> 'cancelled'
                  AND (? = '' OR billing_period = ?)
                """, societyId, periodFilter, periodFilter);

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("total_flats", totalFlats == null ? 0 : totalFlats);
        metrics.put("total_billed", totals.get("total_billed"));
        metrics.put("total_collected", totals.get("total_collected"));
        metrics.put("total_outstanding", totals.get("total_outstanding"));
        metrics.put("unpaid_count", totals.get("unpaid_count") == null ? 0 : ((Number) totals.get("unpaid_count")).longValue());
        metrics.put("partially_paid_count", totals.get("partially_paid_count") == null ? 0 : ((Number) totals.get("partially_paid_count")).longValue());
        metrics.put("paid_count", totals.get("paid_count") == null ? 0 : ((Number) totals.get("paid_count")).longValue());
        metrics.put("overdue_count", totals.get("overdue_count") == null ? 0 : ((Number) totals.get("overdue_count")).longValue());

        return Map.of("society", society, "metrics", metrics);
    }

    public List<Map<String, Object>> getAdminFlatsSummary(long actorId, long societyId) {
        requireSocietyAdmin(actorId, societyId);
        return jdbc.queryForList("""
                SELECT f.id AS flat_id,
                       f.unit_number,
                       b.name AS building_name,
                       f.monthly_maintenance,
                       f.active,
                       COALESCE(SUM(CASE WHEN i.status <> 'cancelled' THEN i.total_amount ELSE 0 END), 0.00) AS total_billed,
                       COALESCE(SUM(CASE WHEN i.status <> 'cancelled' THEN i.paid_amount ELSE 0 END), 0.00) AS total_paid,
                       COALESCE(SUM(CASE WHEN i.status <> 'cancelled' THEN i.balance_amount ELSE 0 END), 0.00) AS outstanding
                FROM flats f
                LEFT JOIN buildings b ON b.id = f.building_id AND b.society_id = f.society_id
                LEFT JOIN invoices i ON i.flat_id = f.id AND i.society_id = f.society_id
                WHERE f.society_id = ?
                GROUP BY f.id, f.unit_number, b.name, f.monthly_maintenance, f.active
                ORDER BY f.unit_number ASC
                """, societyId);
    }

    public Map<String, Object> getResidentDashboard(long userId, long societyId) {
        long membershipId = requireActiveMembership(userId, societyId);
        Map<String, Object> society = findActiveSociety(societyId);
        List<Map<String, Object>> flats = jdbc.queryForList("""
                SELECT f.id AS flat_id,
                       f.unit_number,
                       b.name AS building_name,
                       f.monthly_maintenance,
                       fm.is_primary,
                       COALESCE(SUM(CASE WHEN i.status <> 'cancelled' THEN i.balance_amount ELSE 0 END), 0.00) AS outstanding_balance
                FROM flat_members fm
                JOIN flats f ON f.id = fm.flat_id AND f.society_id = fm.society_id
                LEFT JOIN buildings b ON b.id = f.building_id AND b.society_id = f.society_id
                LEFT JOIN invoices i ON i.flat_id = f.id AND i.society_id = f.society_id
                WHERE fm.membership_id = ? AND fm.society_id = ? AND f.active = TRUE
                GROUP BY f.id, f.unit_number, b.name, f.monthly_maintenance, fm.is_primary
                ORDER BY fm.is_primary DESC, f.unit_number ASC
                """, membershipId, societyId);

        List<Map<String, Object>> invoices = getResidentInvoices(userId, societyId, null);
        return Map.of(
                "society", society,
                "flats", flats,
                "invoices", invoices);
    }

    public List<Map<String, Object>> getResidentInvoices(long userId, long societyId, Long flatId) {
        long membershipId = requireActiveMembership(userId, societyId);
        List<Long> allowedFlatIds = jdbc.query("""
                SELECT fm.flat_id
                FROM flat_members fm
                JOIN flats f ON f.id = fm.flat_id AND f.society_id = fm.society_id
                WHERE fm.membership_id = ? AND fm.society_id = ? AND f.active = TRUE
                """, (rs, rowNum) -> rs.getLong(1), membershipId, societyId);

        if (flatId != null && !allowedFlatIds.contains(flatId)) {
            throw new AuthException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Access to this flat's invoices is not permitted");
        }
        if (allowedFlatIds.isEmpty()) {
            return List.of();
        }
        return jdbc.queryForList("""
                SELECT i.id, i.flat_id, f.unit_number, i.billing_period, i.description, i.due_date,
                       i.total_amount, i.paid_amount, i.balance_amount, i.status, i.created_at
                FROM invoices i
                JOIN flat_members fm ON fm.flat_id = i.flat_id AND fm.society_id = i.society_id
                JOIN flats f ON f.id = i.flat_id AND f.society_id = i.society_id
                WHERE fm.membership_id = ? AND i.society_id = ?
                  AND (? IS NULL OR i.flat_id = ?)
                ORDER BY i.due_date DESC, i.id DESC
                """, membershipId, societyId, flatId, flatId);
    }

    private Map<String, Object> findActiveSociety(long societyId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, name, slug, registration_number, upi_id, resident_society_ledger_enabled
                FROM societies WHERE id = ? AND active = TRUE LIMIT 1
                """, societyId);
        if (rows.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "SOCIETY_NOT_FOUND", "Society not found");
        }
        return new LinkedHashMap<>(rows.getFirst());
    }

    private long requireActiveMembership(long userId, long societyId) {
        List<Long> rows = jdbc.query("""
                SELECT sm.id
                FROM society_memberships sm
                JOIN users u ON u.id = sm.user_id
                WHERE sm.user_id = ? AND sm.society_id = ? AND sm.status = 'active'
                  AND u.account_status = 'active' AND u.email_verified = TRUE
                LIMIT 1
                """, (rs, rowNum) -> rs.getLong(1), userId, societyId);
        if (rows.isEmpty()) {
            throw new AuthException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Active society membership required");
        }
        return rows.getFirst();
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
}
