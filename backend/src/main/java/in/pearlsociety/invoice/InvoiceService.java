package in.pearlsociety.invoice;

import in.pearlsociety.auth.AuthException;
import in.pearlsociety.invoice.InvoiceDtos.CreateBillRequest;
import in.pearlsociety.invoice.InvoiceDtos.CreateInvoiceRequest;
import in.pearlsociety.invoice.InvoiceDtos.GenerateInvoicesRequest;
import in.pearlsociety.invoice.InvoiceDtos.ManualSettleInvoiceRequest;
import in.pearlsociety.invoice.InvoiceDtos.PreviewBillRequest;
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

        String initialStatus = total.compareTo(BigDecimal.ZERO) == 0 ? "paid" : "unpaid";

        KeyHolder keyHolder = new GeneratedKeyHolder();
        try {
            jdbc.update(conn -> {
                PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO invoices (society_id, flat_id, billing_period, description, due_date,
                                              total_amount, paid_amount, balance_amount, status)
                        VALUES (?, ?, ?, ?, ?, ?, 0.00, ?, ?)
                        """, new String[]{"id"});
                ps.setLong(1, societyId);
                ps.setLong(2, req.flat_id());
                ps.setString(3, req.billing_period());
                ps.setString(4, description);
                ps.setDate(5, Date.valueOf(req.due_date()));
                ps.setBigDecimal(6, total);
                ps.setBigDecimal(7, total);
                ps.setString(8, initialStatus);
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

        Map<String, Object> created = new LinkedHashMap<>();
        created.put("id", invoiceId);
        created.put("society_id", societyId);
        created.put("flat_id", req.flat_id());
        created.put("billing_period", req.billing_period());
        created.put("description", description);
        created.put("due_date", req.due_date().toString());
        created.put("total_amount", total);
        created.put("paid_amount", BigDecimal.ZERO.setScale(2));
        created.put("balance_amount", total);
        created.put("status", initialStatus);
        created.put("display_status", total.compareTo(BigDecimal.ZERO) == 0 ? "no_charge" : initialStatus);
        return created;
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
            String rowStatus = amount.compareTo(BigDecimal.ZERO) == 0 ? "paid" : "unpaid";
            jdbc.update("""
                    INSERT INTO invoices (society_id, flat_id, billing_period, description, due_date,
                                          total_amount, paid_amount, balance_amount, status)
                    VALUES (?, ?, ?, ?, ?, ?, 0.00, ?, ?)
                    """, societyId, flatId, req.billing_period(), description, Date.valueOf(req.due_date()), amount, amount, rowStatus);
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
                SELECT i.id, i.society_id, i.flat_id, f.unit_number, i.billing_period, i.category, i.title,
                       i.bill_batch_id, i.description, i.due_date, i.total_amount, i.paid_amount,
                       i.balance_amount, i.status, i.created_at,
                       CASE
                           WHEN i.total_amount = 0.00 AND i.balance_amount = 0.00 AND i.status <> 'cancelled' THEN 'no_charge'
                           ELSE i.status
                       END AS display_status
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
                       SUM(CASE WHEN status = 'unpaid' AND balance_amount > 0.00 THEN 1 ELSE 0 END) AS unpaid_count,
                       SUM(CASE WHEN status = 'partially_paid' AND balance_amount > 0.00 THEN 1 ELSE 0 END) AS partially_paid_count,
                       SUM(CASE WHEN status = 'paid' AND total_amount > 0.00 THEN 1 ELSE 0 END) AS paid_count,
                       SUM(CASE WHEN status = 'overdue' AND balance_amount > 0.00 THEN 1 ELSE 0 END) AS overdue_count,
                       SUM(CASE WHEN total_amount = 0.00 AND balance_amount = 0.00 THEN 1 ELSE 0 END) AS no_charge_count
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
        metrics.put("no_charge_count", totals.get("no_charge_count") == null ? 0 : ((Number) totals.get("no_charge_count")).longValue());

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
                SELECT i.id, i.flat_id, f.unit_number, i.billing_period, i.category, i.title,
                       i.bill_batch_id, i.description, i.due_date, i.total_amount, i.paid_amount,
                       i.balance_amount, i.status, i.created_at,
                       CASE
                           WHEN i.total_amount = 0.00 AND i.balance_amount = 0.00 AND i.status <> 'cancelled' THEN 'no_charge'
                           ELSE i.status
                       END AS display_status
                FROM invoices i
                JOIN flat_members fm ON fm.flat_id = i.flat_id AND fm.society_id = i.society_id
                JOIN flats f ON f.id = i.flat_id AND f.society_id = i.society_id
                WHERE fm.membership_id = ? AND i.society_id = ?
                  AND (? IS NULL OR i.flat_id = ?)
                ORDER BY i.due_date DESC, i.id DESC
                """, membershipId, societyId, flatId, flatId);
    }

    @Transactional
    public Map<String, Object> manualSettleInvoice(
            long actorId,
            long societyId,
            long invoiceId,
            ManualSettleInvoiceRequest req,
            String requestId,
            String ip) {
        requireSocietyAdmin(actorId, societyId);
        String cleanIdem = (req.idempotency_key() != null && !req.idempotency_key().isBlank())
                ? req.idempotency_key().trim()
                : null;
        if (cleanIdem != null) {
            List<Map<String, Object>> existing = jdbc.queryForList("""
                    SELECT id, invoice_id, flat_id, amount, payment_method, reference_number, reason, created_at
                    FROM manual_invoice_settlements
                    WHERE society_id = ? AND idempotency_key = ?
                    LIMIT 1
                    """, societyId, cleanIdem);
            if (!existing.isEmpty()) {
                Map<String, Object> res = new LinkedHashMap<>(existing.getFirst());
                res.put("duplicate", true);
                return res;
            }
        }

        List<Map<String, Object>> invRows = jdbc.queryForList("""
                SELECT id, flat_id, billing_period, total_amount, paid_amount, balance_amount, status
                FROM invoices
                WHERE id = ? AND society_id = ?
                FOR UPDATE
                """, invoiceId, societyId);
        if (invRows.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "INVOICE_NOT_FOUND", "Invoice not found in this society");
        }
        Map<String, Object> inv = invRows.getFirst();
        String currentStatus = (String) inv.get("status");
        if ("cancelled".equals(currentStatus)) {
            throw new AuthException(HttpStatus.UNPROCESSABLE_ENTITY, "INVOICE_CANCELLED", "Cannot settle a cancelled invoice");
        }

        BigDecimal balance = ((BigDecimal) inv.get("balance_amount")).setScale(2, RoundingMode.HALF_UP);
        if (balance.compareTo(BigDecimal.ZERO) <= 0) {
            throw new AuthException(HttpStatus.CONFLICT, "NO_AMOUNT_DUE", "No amount due on this invoice");
        }

        BigDecimal settleAmount = req.amount().setScale(2, RoundingMode.HALF_UP);
        if (settleAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_AMOUNT", "Settlement amount must be positive");
        }
        if (settleAmount.compareTo(balance) > 0) {
            throw new AuthException(HttpStatus.UNPROCESSABLE_ENTITY, "OVERPAYMENT_NOT_ALLOWED",
                    "Settlement amount exceeds remaining invoice balance of " + balance);
        }

        long flatId = ((Number) inv.get("flat_id")).longValue();
        BigDecimal paid = ((BigDecimal) inv.get("paid_amount")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal newPaid = paid.add(settleAmount).setScale(2, RoundingMode.HALF_UP);
        BigDecimal newBalance = balance.subtract(settleAmount).setScale(2, RoundingMode.HALF_UP);
        String newStatus = newBalance.compareTo(BigDecimal.ZERO) == 0 ? "paid" : "partially_paid";

        jdbc.update("""
                UPDATE invoices
                SET paid_amount = ?, balance_amount = ?, status = ?, updated_at = UTC_TIMESTAMP(6)
                WHERE id = ? AND society_id = ?
                """, newPaid, newBalance, newStatus, invoiceId, societyId);

        String method = req.payment_method().trim();
        String ref = req.reference_number().trim();
        String reason = req.reason().trim();

        KeyHolder keyHolder = new GeneratedKeyHolder();
        try {
            jdbc.update(conn -> {
                PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO manual_invoice_settlements
                            (society_id, invoice_id, flat_id, settled_by, amount, payment_method, reference_number, reason, idempotency_key)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, new String[]{"id"});
                ps.setLong(1, societyId);
                ps.setLong(2, invoiceId);
                ps.setLong(3, flatId);
                ps.setLong(4, actorId);
                ps.setBigDecimal(5, settleAmount);
                ps.setString(6, method);
                ps.setString(7, ref);
                ps.setString(8, reason);
                if (cleanIdem != null) ps.setString(9, cleanIdem);
                else ps.setNull(9, java.sql.Types.VARCHAR);
                return ps;
            }, keyHolder);
        } catch (DuplicateKeyException e) {
            throw new AuthException(HttpStatus.CONFLICT, "DUPLICATE_SETTLEMENT", "This settlement request has already been recorded");
        }
        long settlementId = keyHolder.getKey().longValue();

        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, 'invoice.manually_settled', 'invoice', ?,
                        JSON_OBJECT('settlement_id', ?, 'flat_id', ?, 'amount', ?, 'payment_method', ?, 'reference_number', ?, 'reason', ?, 'new_status', ?),
                        ?, ?)
                """, societyId, actorId, invoiceId, settlementId, flatId, settleAmount, method, ref, reason, newStatus, requestId, ip);

        return Map.of(
                "settlement_id", settlementId,
                "invoice_id", invoiceId,
                "flat_id", flatId,
                "amount", settleAmount,
                "payment_method", method,
                "reference_number", ref,
                "reason", reason,
                "paid_amount", newPaid,
                "balance_amount", newBalance,
                "status", newStatus);
    }

    public Map<String, Object> previewBill(long actorId, long societyId, PreviewBillRequest req) {
        requireSocietyAdmin(actorId, societyId);
        List<Map<String, Object>> targets = resolveBillTargetFlats(societyId, req.applicability(), req.flat_id(), false);
        BigDecimal amount = req.amount().setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalAmount = amount.multiply(BigDecimal.valueOf(targets.size())).setScale(2, RoundingMode.HALF_UP);
        return Map.of(
                "title", req.title().trim(),
                "category", req.category().trim().toLowerCase(),
                "amount_per_flat", amount,
                "due_date", req.due_date().toString(),
                "applicability", req.applicability(),
                "affected_flats_count", targets.size(),
                "total_amount", totalAmount,
                "flats", targets);
    }

    @Transactional
    public Map<String, Object> createBill(long actorId, long societyId, CreateBillRequest req,
                                          String requestId, String ip) {
        requireSocietyAdmin(actorId, societyId);
        String idemKey = (req.idempotency_key() != null && !req.idempotency_key().isBlank())
                ? req.idempotency_key().trim()
                : java.util.UUID.randomUUID().toString();

        List<Map<String, Object>> existing = jdbc.queryForList("""
                SELECT id, title, category, amount, due_date, applicability, target_flat_id, flats_billed_count, created_at
                FROM bill_batches
                WHERE society_id = ? AND idempotency_key = ?
                LIMIT 1
                """, societyId, idemKey);
        if (!existing.isEmpty()) {
            Map<String, Object> res = new LinkedHashMap<>(existing.getFirst());
            res.put("duplicate", true);
            return res;
        }

        List<Map<String, Object>> targets = resolveBillTargetFlats(societyId, req.applicability(), req.flat_id(), true);
        if (targets.isEmpty()) {
            throw new AuthException(HttpStatus.UNPROCESSABLE_ENTITY, "NO_ACTIVE_FLATS", "No active flats found to bill");
        }

        BigDecimal amount = req.amount().setScale(2, RoundingMode.HALF_UP);
        String title = req.title().trim();
        String category = req.category().trim().toLowerCase();
        String description = (req.description() != null && !req.description().isBlank())
                ? req.description().trim()
                : title;

        KeyHolder batchKey = new GeneratedKeyHolder();
        try {
            jdbc.update(conn -> {
                PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO bill_batches
                            (society_id, title, category, description, amount, due_date, applicability,
                             target_flat_id, idempotency_key, flats_billed_count, created_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, new String[]{"id"});
                ps.setLong(1, societyId);
                ps.setString(2, title);
                ps.setString(3, category);
                ps.setString(4, description);
                ps.setBigDecimal(5, amount);
                ps.setDate(6, Date.valueOf(req.due_date()));
                ps.setString(7, req.applicability());
                if ("single_flat".equals(req.applicability()) && req.flat_id() != null) {
                    ps.setLong(8, req.flat_id());
                } else {
                    ps.setNull(8, java.sql.Types.BIGINT);
                }
                ps.setString(9, idemKey);
                ps.setInt(10, targets.size());
                ps.setLong(11, actorId);
                return ps;
            }, batchKey);
        } catch (DuplicateKeyException dup) {
            throw new AuthException(HttpStatus.CONFLICT, "DUPLICATE_BILL", "This bill creation request was already processed");
        }
        long batchId = batchKey.getKey().longValue();
        String billingPeriodCode = "BILL-" + batchId;

        for (Map<String, Object> flat : targets) {
            long flatId = ((Number) flat.get("flat_id")).longValue();
            jdbc.update("""
                    INSERT INTO invoices
                        (society_id, flat_id, billing_period, category, title, bill_batch_id,
                         description, due_date, total_amount, paid_amount, balance_amount, status)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0.00, ?, 'unpaid')
                    """, societyId, flatId, billingPeriodCode, category, title, batchId,
                    description, Date.valueOf(req.due_date()), amount, amount);
        }

        BigDecimal totalAmount = amount.multiply(BigDecimal.valueOf(targets.size())).setScale(2, RoundingMode.HALF_UP);
        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, 'bill.created', 'bill_batch', ?,
                        JSON_OBJECT('title', ?, 'category', ?, 'applicability', ?, 'flats_billed', ?, 'total_amount', ?),
                        ?, ?)
                """, societyId, actorId, batchId, title, category, req.applicability(), targets.size(), totalAmount, requestId, ip);

        return Map.of(
                "bill_batch_id", batchId,
                "society_id", societyId,
                "billing_period", billingPeriodCode,
                "title", title,
                "category", category,
                "amount_per_flat", amount,
                "total_amount", totalAmount,
                "due_date", req.due_date().toString(),
                "applicability", req.applicability(),
                "flats_billed_count", targets.size());
    }

    private List<Map<String, Object>> resolveBillTargetFlats(long societyId, String applicability, Long flatId, boolean lock) {
        String lockClause = lock ? " FOR UPDATE" : "";
        if ("single_flat".equals(applicability)) {
            if (flatId == null) {
                throw new AuthException(HttpStatus.BAD_REQUEST, "FLAT_REQUIRED", "flat_id is required when applicability is single_flat");
            }
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    SELECT f.id AS flat_id, f.unit_number, b.name AS building_name
                    FROM flats f
                    LEFT JOIN buildings b ON b.id = f.building_id AND b.society_id = f.society_id
                    WHERE f.id = ? AND f.society_id = ? AND f.active = TRUE
                    """ + lockClause, flatId, societyId);
            if (rows.isEmpty()) {
                throw new AuthException(HttpStatus.NOT_FOUND, "FLAT_NOT_FOUND", "Active flat not found in this society");
            }
            return rows;
        }
        return jdbc.queryForList("""
                SELECT f.id AS flat_id, f.unit_number, b.name AS building_name
                FROM flats f
                LEFT JOIN buildings b ON b.id = f.building_id AND b.society_id = f.society_id
                WHERE f.society_id = ? AND f.active = TRUE
                ORDER BY f.unit_number ASC
                """ + lockClause, societyId);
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
