package in.pearlsociety.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.pearlsociety.ai.PaymentExtractor;
import in.pearlsociety.ai.PaymentExtractor.ExtractionOutcome;
import in.pearlsociety.ai.PaymentExtractor.ExtractionResult;
import in.pearlsociety.auth.AuthException;
import in.pearlsociety.payment.PaymentDtos.ApproveSubmissionRequest;
import in.pearlsociety.payment.PaymentDtos.RejectSubmissionRequest;
import in.pearlsociety.payment.ReconciliationService.EvaluationResult;
import in.pearlsociety.storage.FileSniffer;
import in.pearlsociety.storage.ProofStorage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Time;
import java.sql.Types;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class PaymentSubmissionService {

    private final JdbcTemplate jdbc;
    private final ProofStorage storage;
    private final PaymentExtractor extractor;
    private final ReconciliationService reconciliation;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate txTemplate;

    public PaymentSubmissionService(
            JdbcTemplate jdbc,
            ProofStorage storage,
            PaymentExtractor extractor,
            ReconciliationService reconciliation,
            ObjectMapper objectMapper) {
        this(jdbc, storage, extractor, reconciliation, objectMapper, null);
    }

    @Autowired
    public PaymentSubmissionService(
            JdbcTemplate jdbc,
            ProofStorage storage,
            PaymentExtractor extractor,
            ReconciliationService reconciliation,
            ObjectMapper objectMapper,
            PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.extractor = extractor;
        this.reconciliation = reconciliation;
        this.objectMapper = objectMapper;
        this.txTemplate = txManager != null ? new TransactionTemplate(txManager) : null;
    }

    public record ProofDownload(byte[] content, String mimeType, String filename) {}

    public record UploadOutcome(boolean created, Map<String, Object> body) {}

    public UploadOutcome uploadSubmission(
            long userId,
            long societyId,
            Long requestedFlatId,
            MultipartFile file,
            String hintText,
            String idempotencyKey,
            String requestId,
            String ip) {
        long membershipId = requireActiveMembership(userId, societyId);
        long flatId = resolveAuthorizedFlat(membershipId, societyId, requestedFlatId);

        String cleanIdemKey = (idempotencyKey != null && !idempotencyKey.isBlank())
                ? idempotencyKey.trim()
                : null;
        if (cleanIdemKey != null) {
            if (cleanIdemKey.length() > 100) {
                throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY", "Idempotency key exceeds 100 chars");
            }
            List<Map<String, Object>> existing = jdbc.queryForList("""
                    SELECT id, flat_id, status, extracted_amount, extracted_utr, extracted_normalized_utr,
                           extracted_date, review_notes, matched_bank_tx_id, created_at
                    FROM payment_submissions
                    WHERE society_id = ? AND user_id = ? AND idempotency_key = ? AND status <> 'failed'
                    LIMIT 1
                    """, societyId, userId, cleanIdemKey);
            if (!existing.isEmpty()) {
                return new UploadOutcome(false, existing.getFirst());
            }
        }

        if (file == null || file.isEmpty()) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "NO_FILE", "No payment proof file provided");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "UNREADABLE_FILE", "Could not read uploaded proof file");
        }

        String mimeType = FileSniffer.detectProofMimeType(bytes);
        String contentHash = FileSniffer.sha256Hex(bytes);

        Integer hashDup = jdbc.queryForObject("""
                SELECT COUNT(*) FROM payment_submissions
                WHERE society_id = ? AND proof_content_hash = ? AND status <> 'failed'
                """, Integer.class, societyId, contentHash);
        if (hashDup != null && hashDup > 0) {
            throw new AuthException(HttpStatus.CONFLICT, "DUPLICATE_IMAGE",
                    "This exact payment proof file has already been uploaded");
        }

        String ext = FileSniffer.extensionForMime(mimeType);
        String storageKey = "proofs/" + societyId + "/" + userId + "/" + UUID.randomUUID() + "." + ext;
        storage.store(storageKey, bytes, mimeType);

        long submissionId;
        try {
            submissionId = inTransaction(() -> {
                KeyHolder keyHolder = new GeneratedKeyHolder();
                jdbc.update(conn -> {
                    PreparedStatement ps = conn.prepareStatement("""
                            INSERT INTO payment_submissions
                                (society_id, flat_id, user_id, proof_storage_key, proof_content_hash,
                                 proof_mime_type, proof_size_bytes, status, idempotency_key)
                            VALUES (?, ?, ?, ?, ?, ?, ?, 'processing', ?)
                            """, new String[]{"id"});
                    ps.setLong(1, societyId);
                    ps.setLong(2, flatId);
                    ps.setLong(3, userId);
                    ps.setString(4, storageKey);
                    ps.setString(5, contentHash);
                    ps.setString(6, mimeType);
                    ps.setInt(7, bytes.length);
                    if (cleanIdemKey != null) ps.setString(8, cleanIdemKey);
                    else ps.setNull(8, Types.VARCHAR);
                    return ps;
                }, keyHolder);
                return keyHolder.getKey().longValue();
            });
        } catch (DuplicateKeyException dup) {
            storage.deleteQuietly(storageKey);
            throw new AuthException(HttpStatus.CONFLICT, "DUPLICATE_SUBMISSION", "Duplicate submission detected");
        } catch (RuntimeException ex) {
            storage.deleteQuietly(storageKey);
            throw ex;
        }

        // Run AI extraction outside any DB transaction so external HTTP latency never holds DB locks.
        ExtractionOutcome extraction = extractor.extract(bytes, mimeType, hintText);

        EvaluationResult eval;
        try {
            eval = inTransaction(() -> {
                persistExtraction(submissionId, societyId, extraction);

                EvaluationResult evaluation = reconciliation.evaluate(societyId, submissionId, extraction);
                jdbc.update("""
                        UPDATE payment_submissions
                        SET status = ?, review_notes = ?, matched_bank_tx_id = ?, updated_at = UTC_TIMESTAMP(6)
                        WHERE id = ? AND society_id = ?
                        """, evaluation.status(), evaluation.reason(), evaluation.matchedBankTxId(), submissionId, societyId);

                if ("matched".equals(evaluation.status()) && evaluation.matchedBankTxId() != null) {
                    reconciliation.recordValidatedMatchAndRequest(
                            societyId, submissionId, evaluation.matchedBankTxId(),
                            "deterministic", extractor.modelName(), null, evaluation.reason());
                }

                if ("matched".equals(evaluation.status()) || "pending_review".equals(evaluation.status())) {
                    String notifType = "matched".equals(evaluation.status()) ? "submission_matched" : "submission_needs_review";
                    String title = "matched".equals(evaluation.status())
                            ? "Payment matched — ready for decision"
                            : "Payment submission needs review";
                    jdbc.update("""
                            INSERT INTO notifications (society_id, user_id, channel, notification_type, title, body, reference_id, reference_type)
                            SELECT ?, sm.user_id, 'in_app', ?, ?, ?, ?, 'payment_submission'
                            FROM society_memberships sm
                            WHERE sm.society_id = ? AND sm.status = 'active' AND sm.role IN ('admin', 'treasurer')
                            """, societyId, notifType, title, evaluation.reason(), submissionId, societyId);
                }

                jdbc.update("""
                        INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                        VALUES (?, ?, 'payment_submission.created', 'payment_submission', ?,
                                JSON_OBJECT('flat_id', ?, 'status', ?, 'decision_case', ?), ?, ?)
                        """, societyId, userId, submissionId, flatId, evaluation.status(), evaluation.decisionCase(), requestId, ip);
                return evaluation;
            });
        } catch (RuntimeException ex) {
            try {
                inTransaction(() -> {
                    jdbc.update("""
                            UPDATE payment_submissions
                            SET status = 'failed', review_notes = 'Processing failed; please re-upload', updated_at = UTC_TIMESTAMP(6)
                            WHERE id = ? AND society_id = ? AND status = 'processing'
                            """, submissionId, societyId);
                    return null;
                });
            } catch (RuntimeException ignored) {}
            throw ex;
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("submission_id", submissionId);
        body.put("flat_id", flatId);
        body.put("status", eval.status());
        body.put("decision_case", eval.decisionCase());
        body.put("message", eval.reason());
        String aiStatus = !extractor.isConfigured()
                ? "not_configured"
                : (extraction.success() ? "succeeded" : "failed");
        body.put("gemini_model", extractor.modelName());
        body.put("ai_processing_status", aiStatus);
        if (!extraction.success() && extraction.failureReason() != null) {
            body.put("ai_error_message", extraction.failureReason());
        }
        if (extraction.success() && extraction.result() != null) {
            ExtractionResult extracted = extraction.result();
            Map<String, Object> extMap = new LinkedHashMap<>();
            extMap.put("amount", extracted.amount());
            extMap.put("utr", UtrNormalizer.normalize(extracted.utr()));
            extMap.put("transaction_date", extracted.transactionDate() != null ? extracted.transactionDate().toString() : null);
            extMap.put("transaction_time", extracted.transactionTime() != null ? extracted.transactionTime().toString() : null);
            extMap.put("recipient", extracted.recipient());
            extMap.put("payer_name", extracted.payerName());
            extMap.put("payment_app", extracted.paymentApp());
            extMap.put("displayed_status", extracted.displayedStatus());
            extMap.put("confidence", extracted.confidence());
            extMap.put("missing_fields", extracted.missingFields());
            body.put("extraction", extMap);
        }
        return new UploadOutcome(true, body);
    }

    private void persistExtraction(long submissionId, long societyId, ExtractionOutcome outcome) {
        String model = extractor.modelName();
        if (!extractor.isConfigured()) {
            jdbc.update("""
                    UPDATE payment_submissions
                    SET gemini_model = ?, ai_processing_status = 'not_configured',
                        ai_error_message = ?, updated_at = UTC_TIMESTAMP(6)
                    WHERE id = ? AND society_id = ?
                    """, model, outcome != null ? outcome.failureReason() : "AI extraction not configured", submissionId, societyId);
            return;
        }
        if (outcome == null || !outcome.success() || outcome.result() == null) {
            String err = outcome != null && outcome.failureReason() != null
                    ? outcome.failureReason() : "AI extraction failed";
            if (err.length() > 500) err = err.substring(0, 500);
            jdbc.update("""
                    UPDATE payment_submissions
                    SET gemini_model = ?, ai_processing_status = 'failed',
                        ai_error_message = ?, updated_at = UTC_TIMESTAMP(6)
                    WHERE id = ? AND society_id = ?
                    """, model, err, submissionId, societyId);
            return;
        }
        ExtractionResult ext = outcome.result();
        String normUtr = UtrNormalizer.normalize(ext.utr());
        String confJson = null;
        try {
            if (ext.confidence() != null) confJson = objectMapper.writeValueAsString(ext.confidence());
        } catch (Exception ignored) {}

        BigDecimal safeAmount = (ext.amount() != null && ext.amount().compareTo(BigDecimal.ZERO) > 0)
                ? ext.amount() : null;

        jdbc.update("""
                UPDATE payment_submissions
                SET extracted_amount = ?,
                    extracted_utr = ?,
                    extracted_normalized_utr = ?,
                    extracted_date = ?,
                    extracted_time = ?,
                    extracted_recipient = ?,
                    extracted_payer = ?,
                    extracted_displayed_status = ?,
                    extracted_payment_app = ?,
                    ai_confidence = CAST(? AS JSON),
                    ai_raw_response = NULL,
                    gemini_model = ?,
                    ai_processing_status = 'succeeded',
                    ai_error_message = NULL,
                    updated_at = UTC_TIMESTAMP(6)
                WHERE id = ? AND society_id = ?
                """,
                safeAmount,
                ext.utr(),
                normUtr,
                ext.transactionDate() != null ? Date.valueOf(ext.transactionDate()) : null,
                ext.transactionTime() != null ? Time.valueOf(ext.transactionTime()) : null,
                ext.recipient(),
                ext.payerName(),
                ext.displayedStatus(),
                ext.paymentApp(),
                confJson,
                model,
                submissionId,
                societyId);
    }

    public ProofDownload loadProofForAuthorizedUser(long userId, long societyId, long submissionId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, user_id, proof_storage_key, proof_mime_type
                FROM payment_submissions
                WHERE id = ? AND society_id = ?
                LIMIT 1
                """, submissionId, societyId);
        if (rows.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "SUBMISSION_NOT_FOUND", "Payment submission not found");
        }
        Map<String, Object> sub = rows.getFirst();
        long ownerId = ((Number) sub.get("user_id")).longValue();

        boolean isAdminOrTreasurer = hasAdminOrTreasurerRole(userId, societyId);
        boolean isOwnerActiveMember = (ownerId == userId) && hasActiveMembership(userId, societyId);
        if (!isAdminOrTreasurer && !isOwnerActiveMember) {
            throw new AuthException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Not authorized to access this payment proof");
        }

        String key = (String) sub.get("proof_storage_key");
        String mime = (String) sub.get("proof_mime_type");
        byte[] content = storage.load(key);
        return new ProofDownload(content, mime, "proof-" + submissionId + "." + FileSniffer.extensionForMime(mime));
    }

    /**
     * Atomic single-transaction approval: locks submission and bank transaction, verifies unconsumed state,
     * society scope, UTR, amount, and date policy, records decision and ledger entry, consumes bank row,
     * allocates oldest unpaid invoices first, records any overpayment as advance credit, and writes audit + notification.
     */
    @Transactional
    public Map<String, Object> approveSubmission(
            long actorId,
            long societyId,
            long submissionId,
            ApproveSubmissionRequest req,
            String requestId,
            String ip) {
        requireAdminOrTreasurer(actorId, societyId);

        List<Map<String, Object>> subRows = jdbc.queryForList("""
                SELECT id, flat_id, user_id, extracted_amount, extracted_normalized_utr, extracted_date,
                       status, matched_bank_tx_id
                FROM payment_submissions
                WHERE id = ? AND society_id = ?
                FOR UPDATE
                """, submissionId, societyId);
        if (subRows.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "SUBMISSION_NOT_FOUND", "Payment submission not found");
        }
        Map<String, Object> sub = subRows.getFirst();
        String currentStatus = (String) sub.get("status");

        if ("approved".equals(currentStatus)) {
            List<Map<String, Object>> existingLedger = jdbc.queryForList("""
                    SELECT id, amount_credited, normalized_utr, payment_date, verification_method, posted_at
                    FROM ledger_entries WHERE submission_id = ? AND society_id = ? LIMIT 1
                    """, submissionId, societyId);
            return Map.of(
                    "submission_id", submissionId,
                    "status", "approved",
                    "ledger_entry", existingLedger.isEmpty() ? Map.of() : existingLedger.getFirst());
        }

        if (!"matched".equals(currentStatus) && !"pending_review".equals(currentStatus)) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_TRANSITION",
                    "Cannot approve submission in status: " + currentStatus);
        }

        Long bankTxId = req != null && req.bank_transaction_id() != null
                ? req.bank_transaction_id()
                : (sub.get("matched_bank_tx_id") instanceof Number n ? n.longValue() : null);
        if (bankTxId == null) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "MISSING_BANK_TX",
                    "bank_transaction_id is required to approve a submission");
        }

        List<Map<String, Object>> bankRows = jdbc.queryForList("""
                SELECT id, normalized_utr, amount, transaction_date, is_consumed, is_confirmed
                FROM bank_transactions
                WHERE id = ? AND society_id = ?
                FOR UPDATE
                """, bankTxId, societyId);
        if (bankRows.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "BANK_TX_NOT_FOUND",
                    "Bank transaction not found in this society");
        }
        Map<String, Object> bankTx = bankRows.getFirst();
        if (Boolean.FALSE.equals(bankTx.get("is_confirmed"))) {
            throw new AuthException(HttpStatus.UNPROCESSABLE_ENTITY, "UNCONFIRMED_BANK_TX",
                    "Bank statement import must be reviewed and confirmed before approving against this transaction");
        }
        if (Boolean.TRUE.equals(bankTx.get("is_consumed"))) {
            throw new AuthException(HttpStatus.CONFLICT, "BANK_TX_CONSUMED",
                    "Bank transaction has already been consumed by another ledger entry");
        }

        String bankUtr = UtrNormalizer.normalize((String) bankTx.get("normalized_utr"));
        BigDecimal rawBankAmount = (BigDecimal) bankTx.get("amount");
        LocalDate bankDate = ReconciliationService.toLocalDate(bankTx.get("transaction_date"));
        if (bankUtr == null || rawBankAmount == null || rawBankAmount.compareTo(BigDecimal.ZERO) <= 0 || bankDate == null) {
            throw new AuthException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_BANK_TX",
                    "Bank transaction is missing a valid UTR, positive amount, or transaction date");
        }
        BigDecimal bankAmount = rawBankAmount.setScale(2, RoundingMode.HALF_UP);

        String rawVerifiedUtr = (req != null && req.verified_utr() != null && !req.verified_utr().isBlank())
                ? req.verified_utr().trim()
                : null;
        String subUtr = rawVerifiedUtr != null
                ? UtrNormalizer.normalize(rawVerifiedUtr)
                : UtrNormalizer.normalize((String) sub.get("extracted_normalized_utr"));
        if (subUtr != null && !subUtr.equals(bankUtr)) {
            throw new AuthException(HttpStatus.CONFLICT, "UTR_MISMATCH",
                    "Submission UTR " + subUtr + " does not match bank transaction UTR " + bankUtr);
        }

        BigDecimal subAmount = (req != null && req.verified_amount() != null)
                ? req.verified_amount()
                : (BigDecimal) sub.get("extracted_amount");
        if (subAmount != null && bankAmount.subtract(subAmount).abs().compareTo(ReconciliationService.AMOUNT_TOLERANCE) > 0) {
            throw new AuthException(HttpStatus.CONFLICT, "AMOUNT_MISMATCH",
                    "Submission amount " + subAmount + " does not match bank transaction amount " + bankAmount);
        }

        String notes = (req != null && req.notes() != null && !req.notes().isBlank()) ? req.notes().trim() : null;
        LocalDate subDate = (req != null && req.verified_date() != null)
                ? req.verified_date()
                : ReconciliationService.toLocalDate(sub.get("extracted_date"));
        if (subDate != null && bankDate != null
                && Math.abs(ChronoUnit.DAYS.between(subDate, bankDate)) > ReconciliationService.MAX_DATE_DIFF_DAYS
                && notes == null) {
            throw new AuthException(HttpStatus.UNPROCESSABLE_ENTITY, "DATE_DISCREPANCY",
                    "Date discrepancy exceeds 5 days; provide review notes to confirm manual override");
        }

        long flatId = ((Number) sub.get("flat_id")).longValue();
        long residentUserId = ((Number) sub.get("user_id")).longValue();
        String verificationMethod = "matched".equals(currentStatus)
                ? "matched_admin_approved"
                : "manual_bank_record_admin_approved";

        // 1. Insert immutable admin decision
        KeyHolder decisionKey = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO admin_decisions (society_id, submission_id, decided_by, decision, reason, linked_bank_transaction_id)
                    VALUES (?, ?, ?, 'approved', ?, ?)
                    """, new String[]{"id"});
            ps.setLong(1, societyId);
            ps.setLong(2, submissionId);
            ps.setLong(3, actorId);
            if (notes != null) ps.setString(4, notes);
            else ps.setNull(4, Types.VARCHAR);
            ps.setLong(5, bankTxId);
            return ps;
        }, decisionKey);
        long decisionId = decisionKey.getKey().longValue();

        // 2. Insert immutable ledger entry
        KeyHolder ledgerKey = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO ledger_entries
                        (society_id, flat_id, submission_id, bank_transaction_id, decision_id,
                         amount_credited, normalized_utr, payment_date, verification_method)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, new String[]{"id"});
            ps.setLong(1, societyId);
            ps.setLong(2, flatId);
            ps.setLong(3, submissionId);
            ps.setLong(4, bankTxId);
            ps.setLong(5, decisionId);
            ps.setBigDecimal(6, bankAmount);
            ps.setString(7, bankUtr);
            ps.setDate(8, Date.valueOf(bankDate));
            ps.setString(9, verificationMethod);
            return ps;
        }, ledgerKey);
        long ledgerEntryId = ledgerKey.getKey().longValue();

        // 3. Atomically mark bank transaction as consumed
        int consumed = jdbc.update("""
                UPDATE bank_transactions
                SET is_consumed = TRUE, consumed_by_ledger_id = ?, consumed_at = UTC_TIMESTAMP(6)
                WHERE id = ? AND society_id = ? AND is_consumed = FALSE
                """, ledgerEntryId, bankTxId, societyId);
        if (consumed == 0) {
            throw new AuthException(HttpStatus.CONFLICT, "BANK_TX_CONSUMED",
                    "Bank transaction was concurrently consumed by another approval");
        }

        // 4. Allocate oldest unpaid/partially_paid/overdue invoices first
        List<Map<String, Object>> openInvoices = jdbc.queryForList("""
                SELECT id, billing_period, total_amount, paid_amount, balance_amount, status
                FROM invoices
                WHERE society_id = ? AND flat_id = ? AND status IN ('unpaid', 'partially_paid', 'overdue')
                ORDER BY due_date ASC, id ASC
                FOR UPDATE
                """, societyId, flatId);

        BigDecimal remaining = bankAmount;
        List<Map<String, Object>> allocations = new ArrayList<>();
        for (Map<String, Object> inv : openInvoices) {
            if (remaining.compareTo(BigDecimal.ZERO) <= 0) break;
            long invId = ((Number) inv.get("id")).longValue();
            BigDecimal invBalance = ((BigDecimal) inv.get("balance_amount")).setScale(2, RoundingMode.HALF_UP);
            if (invBalance.compareTo(BigDecimal.ZERO) <= 0) continue;

            BigDecimal allocated = remaining.min(invBalance).setScale(2, RoundingMode.HALF_UP);
            BigDecimal newPaid = ((BigDecimal) inv.get("paid_amount")).setScale(2, RoundingMode.HALF_UP).add(allocated);
            BigDecimal newBalance = invBalance.subtract(allocated).setScale(2, RoundingMode.HALF_UP);
            String newStatus = newBalance.compareTo(BigDecimal.ZERO) == 0 ? "paid" : "partially_paid";

            jdbc.update("""
                    INSERT INTO payment_allocations (society_id, ledger_entry_id, invoice_id, amount_allocated)
                    VALUES (?, ?, ?, ?)
                    """, societyId, ledgerEntryId, invId, allocated);

            jdbc.update("""
                    UPDATE invoices
                    SET paid_amount = ?, balance_amount = ?, status = ?, updated_at = UTC_TIMESTAMP(6)
                    WHERE id = ? AND society_id = ?
                    """, newPaid, newBalance, newStatus, invId, societyId);

            allocations.add(Map.of(
                    "invoice_id", invId,
                    "billing_period", inv.get("billing_period"),
                    "amount_allocated", allocated,
                    "invoice_status", newStatus));
            remaining = remaining.subtract(allocated);
        }

        // 5. Record any overpayment as advance credit
        BigDecimal advanceCreditAmount = BigDecimal.ZERO.setScale(2);
        if (remaining.compareTo(BigDecimal.ZERO) > 0) {
            advanceCreditAmount = remaining;
            jdbc.update("""
                    INSERT INTO advance_credits (society_id, flat_id, ledger_entry_id, original_amount, remaining_amount)
                    VALUES (?, ?, ?, ?, ?)
                    """, societyId, flatId, ledgerEntryId, advanceCreditAmount, advanceCreditAmount);
        }

        // 6. Update submission status (persisting any admin-verified claim edits) and matching approval request
        jdbc.update("""
                UPDATE payment_submissions
                SET status = 'approved',
                    matched_bank_tx_id = ?,
                    review_notes = ?,
                    extracted_utr = COALESCE(?, extracted_utr),
                    extracted_normalized_utr = COALESCE(?, extracted_normalized_utr),
                    extracted_amount = COALESCE(?, extracted_amount),
                    extracted_date = COALESCE(?, extracted_date),
                    updated_at = UTC_TIMESTAMP(6)
                WHERE id = ? AND society_id = ?
                """,
                bankTxId,
                notes != null ? notes : "Approved against bank UTR " + bankUtr,
                rawVerifiedUtr,
                rawVerifiedUtr != null ? UtrNormalizer.normalize(rawVerifiedUtr) : null,
                req != null ? req.verified_amount() : null,
                (req != null && req.verified_date() != null) ? Date.valueOf(req.verified_date()) : null,
                submissionId,
                societyId);

        jdbc.update("""
                UPDATE admin_approval_requests
                SET status = 'approved', bank_transaction_id = ?, decided_by = ?, decided_at = UTC_TIMESTAMP(6),
                    decision_id = ?, updated_at = UTC_TIMESTAMP(6)
                WHERE submission_id = ? AND society_id = ? AND status = 'pending'
                """, bankTxId, actorId, decisionId, submissionId, societyId);

        // 7. Audit log + Resident notification
        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, 'payment_submission.approved', 'ledger_entry', ?,
                        JSON_OBJECT('submission_id', ?, 'bank_transaction_id', ?, 'amount', ?, 'advance_credit', ?), ?, ?)
                """, societyId, actorId, ledgerEntryId, submissionId, bankTxId, bankAmount, advanceCreditAmount, requestId, ip);

        jdbc.update("""
                INSERT INTO notifications (society_id, user_id, channel, notification_type, title, body, reference_id, reference_type)
                VALUES (?, ?, 'in_app', 'submission_approved', 'Payment approved and credited',
                        CONCAT('Your payment of ₹', ?, ' (UTR ', ?, ') has been verified and credited to your ledger.'), ?, 'ledger_entry')
                """, societyId, residentUserId, bankAmount, bankUtr, ledgerEntryId);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("submission_id", submissionId);
        response.put("status", "approved");
        response.put("decision_id", decisionId);
        response.put("ledger_entry", Map.of(
                "id", ledgerEntryId,
                "amount_credited", bankAmount,
                "utr", bankUtr,
                "payment_date", bankDate.toString(),
                "verification_method", verificationMethod));
        response.put("allocations", allocations);
        response.put("advance_credit", advanceCreditAmount);
        return response;
    }

    @Transactional
    public Map<String, Object> rejectSubmission(
            long actorId,
            long societyId,
            long submissionId,
            RejectSubmissionRequest req,
            String requestId,
            String ip) {
        requireAdminOrTreasurer(actorId, societyId);

        List<Map<String, Object>> subRows = jdbc.queryForList("""
                SELECT id, user_id, status
                FROM payment_submissions
                WHERE id = ? AND society_id = ?
                FOR UPDATE
                """, submissionId, societyId);
        if (subRows.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "SUBMISSION_NOT_FOUND", "Payment submission not found");
        }
        Map<String, Object> sub = subRows.getFirst();
        String currentStatus = (String) sub.get("status");
        if (!"matched".equals(currentStatus) && !"pending_review".equals(currentStatus)) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_TRANSITION",
                    "Cannot reject submission in status: " + currentStatus);
        }

        String reason = req.reason().trim();
        long residentUserId = ((Number) sub.get("user_id")).longValue();

        KeyHolder decisionKey = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO admin_decisions (society_id, submission_id, decided_by, decision, reason)
                    VALUES (?, ?, ?, 'rejected', ?)
                    """, new String[]{"id"});
            ps.setLong(1, societyId);
            ps.setLong(2, submissionId);
            ps.setLong(3, actorId);
            ps.setString(4, reason);
            return ps;
        }, decisionKey);
        long decisionId = decisionKey.getKey().longValue();

        jdbc.update("""
                UPDATE payment_submissions
                SET status = 'rejected', review_notes = ?, updated_at = UTC_TIMESTAMP(6)
                WHERE id = ? AND society_id = ?
                """, reason, submissionId, societyId);

        jdbc.update("""
                UPDATE admin_approval_requests
                SET status = 'rejected', decided_by = ?, decided_at = UTC_TIMESTAMP(6),
                    decision_id = ?, rejection_reason = ?, updated_at = UTC_TIMESTAMP(6)
                WHERE submission_id = ? AND society_id = ? AND status = 'pending'
                """, actorId, decisionId, reason, submissionId, societyId);

        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, 'payment_submission.rejected', 'payment_submission', ?,
                        JSON_OBJECT('decision_id', ?, 'reason', ?), ?, ?)
                """, societyId, actorId, submissionId, decisionId, reason, requestId, ip);

        jdbc.update("""
                INSERT INTO notifications (society_id, user_id, channel, notification_type, title, body, reference_id, reference_type)
                VALUES (?, ?, 'in_app', 'submission_rejected', 'Payment submission rejected',
                        CONCAT('Your payment submission was rejected: ', ?), ?, 'payment_submission')
                """, societyId, residentUserId, reason, submissionId);

        return Map.of(
                "submission_id", submissionId,
                "status", "rejected",
                "decision", Map.of("id", decisionId, "decision", "rejected", "reason", reason));
    }

    public Map<String, Object> listApprovalRequests(long actorId, long societyId, String statusFilter, int page, int pageSize) {
        requireAdminOrTreasurer(actorId, societyId);
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;
        String status = (statusFilter == null || statusFilter.isBlank()) ? "pending" : statusFilter.trim();

        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT ar.id AS request_id, ar.status AS request_status, ar.created_at AS request_created_at,
                       ar.decided_by, ar.decided_at, ar.rejection_reason,
                       ps.id AS submission_id, ps.flat_id, f.unit_number, ps.user_id AS resident_id,
                       u.full_name AS resident_name,
                       ps.extracted_amount AS claimed_amount, ps.extracted_utr AS claimed_utr,
                       ps.extracted_normalized_utr AS claimed_normalized_utr, ps.extracted_date AS claimed_date,
                       ps.ai_confidence, ps.gemini_model, ps.ai_processing_status, ps.status AS submission_status,
                       bt.id AS bank_transaction_id, bt.amount AS bank_amount, bt.raw_utr AS bank_utr,
                       bt.normalized_utr AS bank_normalized_utr, bt.transaction_date AS bank_transaction_date,
                       bt.payer_name AS bank_payer_name, bt.raw_narration AS bank_narration, bt.is_consumed AS bank_is_consumed,
                       bsi.id AS import_id, bsi.original_filename AS statement_filename,
                       bsi.source_type AS statement_source_type, bsi.parser_mode AS statement_parser_mode,
                       bt.source_line_number, bt.source_page_number, bt.parse_source, bt.raw_row_text,
                       amp.id AS ai_proposal_id, amp.proposal_source, amp.ai_confidence AS ai_proposal_confidence,
                       amp.ai_rationale AS ai_proposal_rationale, amp.validation_status, amp.validation_reason
                FROM admin_approval_requests ar
                JOIN payment_submissions ps ON ps.id = ar.submission_id AND ps.society_id = ar.society_id
                JOIN flats f ON f.id = ps.flat_id AND f.society_id = ps.society_id
                JOIN users u ON u.id = ps.user_id
                JOIN bank_transactions bt ON bt.id = ar.bank_transaction_id AND bt.society_id = ar.society_id
                JOIN bank_statement_imports bsi ON bsi.id = bt.import_id AND bsi.society_id = bt.society_id
                LEFT JOIN ai_match_proposals amp ON amp.id = ar.ai_proposal_id AND amp.society_id = ar.society_id
                WHERE ar.society_id = ?
                  AND (? = 'all' OR ar.status = ?)
                ORDER BY FIELD(ar.status, 'pending', 'approved', 'rejected', 'superseded'), ar.created_at DESC, ar.id DESC
                LIMIT ? OFFSET ?
                """, societyId, status, status, safeSize, offset);

        Integer total = jdbc.queryForObject("""
                SELECT COUNT(*) FROM admin_approval_requests ar
                WHERE ar.society_id = ? AND (? = 'all' OR ar.status = ?)
                """, Integer.class, societyId, status, status);
        return paginated(items, total, safePage, safeSize);
    }

    @Transactional
    public Map<String, Object> approveApprovalRequest(
            long actorId,
            long societyId,
            long requestId,
            ApproveSubmissionRequest req,
            String httpRequestId,
            String ip) {
        requireAdminOrTreasurer(actorId, societyId);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, submission_id, bank_transaction_id
                FROM admin_approval_requests
                WHERE id = ? AND society_id = ?
                FOR UPDATE
                """, requestId, societyId);
        if (rows.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "APPROVAL_REQUEST_NOT_FOUND", "Approval request not found");
        }
        Map<String, Object> ar = rows.getFirst();
        long submissionId = ((Number) ar.get("submission_id")).longValue();
        long bankTxId = ((Number) ar.get("bank_transaction_id")).longValue();
        ApproveSubmissionRequest effectiveReq = new ApproveSubmissionRequest(
                bankTxId,
                req != null ? req.notes() : null);
        return approveSubmission(actorId, societyId, submissionId, effectiveReq, httpRequestId, ip);
    }

    @Transactional
    public Map<String, Object> rejectApprovalRequest(
            long actorId,
            long societyId,
            long requestId,
            RejectSubmissionRequest req,
            String httpRequestId,
            String ip) {
        requireAdminOrTreasurer(actorId, societyId);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, submission_id
                FROM admin_approval_requests
                WHERE id = ? AND society_id = ?
                FOR UPDATE
                """, requestId, societyId);
        if (rows.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "APPROVAL_REQUEST_NOT_FOUND", "Approval request not found");
        }
        long submissionId = ((Number) rows.getFirst().get("submission_id")).longValue();
        return rejectSubmission(actorId, societyId, submissionId, req, httpRequestId, ip);
    }

    public Map<String, Object> listAiProposals(long actorId, long societyId, String validationStatusFilter, int page, int pageSize) {
        requireAdminOrTreasurer(actorId, societyId);
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;
        String filter = validationStatusFilter == null ? "" : validationStatusFilter.trim();

        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT amp.id, amp.submission_id, amp.bank_transaction_id, amp.proposal_source,
                       amp.gemini_model, amp.ai_confidence, amp.ai_rationale,
                       amp.validation_status, amp.validation_reason, amp.created_at,
                       ps.extracted_normalized_utr AS submission_utr, ps.extracted_amount AS submission_amount,
                       bt.normalized_utr AS bank_utr, bt.amount AS bank_amount
                FROM ai_match_proposals amp
                JOIN payment_submissions ps ON ps.id = amp.submission_id AND ps.society_id = amp.society_id
                JOIN bank_transactions bt ON bt.id = amp.bank_transaction_id AND bt.society_id = amp.society_id
                WHERE amp.society_id = ?
                  AND (? = '' OR amp.validation_status = ?)
                ORDER BY amp.created_at DESC, amp.id DESC
                LIMIT ? OFFSET ?
                """, societyId, filter, filter, safeSize, offset);

        Integer total = jdbc.queryForObject("""
                SELECT COUNT(*) FROM ai_match_proposals
                WHERE society_id = ? AND (? = '' OR validation_status = ?)
                """, Integer.class, societyId, filter, filter);
        return paginated(items, total, safePage, safeSize);
    }

    public Map<String, Object> listResidentSubmissions(long userId, long societyId, int page, int pageSize) {
        requireActiveMembership(userId, societyId);
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;

        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT ps.id, ps.flat_id, f.unit_number, ps.extracted_amount, ps.extracted_utr,
                       ps.extracted_normalized_utr, ps.extracted_date, ps.gemini_model,
                       ps.ai_processing_status, ps.ai_error_message, ps.status, ps.review_notes,
                       ps.created_at, ps.updated_at
                FROM payment_submissions ps
                JOIN flats f ON f.id = ps.flat_id AND f.society_id = ps.society_id
                WHERE ps.society_id = ? AND ps.user_id = ?
                ORDER BY ps.created_at DESC, ps.id DESC
                LIMIT ? OFFSET ?
                """, societyId, userId, safeSize, offset);
        Integer total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment_submissions WHERE society_id = ? AND user_id = ?",
                Integer.class, societyId, userId);
        return paginated(items, total, safePage, safeSize);
    }

    public Map<String, Object> getResidentSubmission(long userId, long societyId, long submissionId) {
        requireActiveMembership(userId, societyId);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT ps.id, ps.flat_id, f.unit_number, ps.proof_mime_type, ps.proof_size_bytes,
                       ps.extracted_amount, ps.extracted_utr, ps.extracted_normalized_utr, ps.extracted_date,
                       ps.extracted_recipient, ps.extracted_payer, ps.ai_confidence, ps.gemini_model,
                       ps.ai_processing_status, ps.ai_error_message, ps.status,
                       ps.review_notes, ps.created_at, ps.updated_at
                FROM payment_submissions ps
                JOIN flats f ON f.id = ps.flat_id AND f.society_id = ps.society_id
                WHERE ps.id = ? AND ps.society_id = ? AND ps.user_id = ?
                LIMIT 1
                """, submissionId, societyId, userId);
        if (rows.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "SUBMISSION_NOT_FOUND", "Payment submission not found");
        }
        return rows.getFirst();
    }

    public Map<String, Object> listResidentLedger(long userId, long societyId, int page, int pageSize) {
        long membershipId = requireActiveMembership(userId, societyId);
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;

        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT le.id, le.flat_id, f.unit_number, le.submission_id, le.amount_credited,
                       le.normalized_utr, le.payment_date, le.verification_method, le.posted_at
                FROM ledger_entries le
                JOIN flat_members fm ON fm.flat_id = le.flat_id AND fm.society_id = le.society_id
                JOIN flats f ON f.id = le.flat_id AND f.society_id = le.society_id
                WHERE fm.membership_id = ? AND le.society_id = ?
                ORDER BY le.posted_at DESC, le.id DESC
                LIMIT ? OFFSET ?
                """, membershipId, societyId, safeSize, offset);
        Integer total = jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_entries le
                JOIN flat_members fm ON fm.flat_id = le.flat_id AND fm.society_id = le.society_id
                WHERE fm.membership_id = ? AND le.society_id = ?
                """, Integer.class, membershipId, societyId);
        return paginated(items, total, safePage, safeSize);
    }

    /**
     * Limited, privacy-redacted society-wide ledger for active verified residents.
     * Enabled only when {@code societies.resident_society_ledger_enabled = TRUE}.
     * Never exposes proofs, names, emails, phones, UTRs, payer VPAs, AI outputs, or review notes.
     */
    public Map<String, Object> listResidentSocietyLedger(long userId, long societyId, int page, int pageSize) {
        requireActiveMembership(userId, societyId);
        Boolean enabled = jdbc.queryForObject(
                "SELECT resident_society_ledger_enabled FROM societies WHERE id = ? AND active = TRUE",
                Boolean.class, societyId);
        if (!Boolean.TRUE.equals(enabled)) {
            throw new AuthException(HttpStatus.FORBIDDEN, "SOCIETY_LEDGER_DISABLED",
                    "Society-wide ledger transparency view is not enabled for residents in this society");
        }

        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;

        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT f.unit_number AS flat_unit,
                       le.payment_date,
                       le.amount_credited,
                       'settled' AS status,
                       GROUP_CONCAT(DISTINCT i.billing_period ORDER BY i.billing_period SEPARATOR ', ') AS billing_periods
                FROM ledger_entries le
                JOIN flats f ON f.id = le.flat_id AND f.society_id = le.society_id
                LEFT JOIN payment_allocations pa ON pa.ledger_entry_id = le.id AND pa.society_id = le.society_id
                LEFT JOIN invoices i ON i.id = pa.invoice_id AND i.society_id = le.society_id
                WHERE le.society_id = ?
                GROUP BY le.id, f.unit_number, le.payment_date, le.amount_credited, le.posted_at
                ORDER BY le.posted_at DESC, le.id DESC
                LIMIT ? OFFSET ?
                """, societyId, safeSize, offset);
        Integer total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger_entries WHERE society_id = ?",
                Integer.class, societyId);
        return paginated(items, total, safePage, safeSize);
    }

    public Map<String, Object> listAdminSubmissions(long actorId, long societyId, String statusFilter, Long flatId, int page, int pageSize) {
        requireAdminOrTreasurer(actorId, societyId);
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;
        String status = statusFilter == null ? "" : statusFilter.trim();

        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT ps.id, ps.flat_id, f.unit_number, ps.user_id, u.full_name AS resident_name,
                       ps.extracted_amount, ps.extracted_utr, ps.extracted_normalized_utr, ps.extracted_date,
                       ps.extracted_time, ps.extracted_recipient, ps.extracted_payer, ps.extracted_displayed_status,
                       ps.extracted_payment_app, ps.ai_confidence, ps.gemini_model, ps.ai_processing_status,
                       ps.ai_error_message, ps.status, ps.review_notes, ps.matched_bank_tx_id, ps.created_at
                FROM payment_submissions ps
                JOIN flats f ON f.id = ps.flat_id AND f.society_id = ps.society_id
                JOIN users u ON u.id = ps.user_id
                WHERE ps.society_id = ?
                  AND (? = '' OR FIND_IN_SET(ps.status, ?) > 0)
                  AND (? IS NULL OR ps.flat_id = ?)
                ORDER BY FIELD(ps.status, 'matched', 'pending_review', 'processing', 'received', 'approved', 'rejected', 'duplicate', 'failed'),
                         ps.created_at DESC
                LIMIT ? OFFSET ?
                """, societyId, status, status, flatId, flatId, safeSize, offset);
        Integer total = jdbc.queryForObject("""
                SELECT COUNT(*) FROM payment_submissions ps
                WHERE ps.society_id = ?
                  AND (? = '' OR FIND_IN_SET(ps.status, ?) > 0)
                  AND (? IS NULL OR ps.flat_id = ?)
                """, Integer.class, societyId, status, status, flatId, flatId);
        return paginated(items, total, safePage, safeSize);
    }

    public Map<String, Object> getAdminSubmission(long actorId, long societyId, long submissionId) {
        requireAdminOrTreasurer(actorId, societyId);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT ps.*, f.unit_number, u.full_name AS resident_name, u.email AS resident_email
                FROM payment_submissions ps
                JOIN flats f ON f.id = ps.flat_id AND f.society_id = ps.society_id
                JOIN users u ON u.id = ps.user_id
                WHERE ps.id = ? AND ps.society_id = ?
                LIMIT 1
                """, submissionId, societyId);
        if (rows.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "SUBMISSION_NOT_FOUND", "Payment submission not found");
        }
        return rows.getFirst();
    }

    public Map<String, Object> listAdminLedger(long actorId, long societyId, Long flatId, int page, int pageSize) {
        requireAdminOrTreasurer(actorId, societyId);
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;

        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT le.id, le.flat_id, f.unit_number, le.submission_id, le.bank_transaction_id,
                       le.decision_id, le.amount_credited, le.normalized_utr, le.payment_date,
                       le.verification_method, le.posted_at
                FROM ledger_entries le
                JOIN flats f ON f.id = le.flat_id AND f.society_id = le.society_id
                WHERE le.society_id = ? AND (? IS NULL OR le.flat_id = ?)
                ORDER BY le.posted_at DESC, le.id DESC
                LIMIT ? OFFSET ?
                """, societyId, flatId, flatId, safeSize, offset);
        Integer total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger_entries WHERE society_id = ? AND (? IS NULL OR flat_id = ?)",
                Integer.class, societyId, flatId, flatId);
        return paginated(items, total, safePage, safeSize);
    }

    public Map<String, Object> listDecisions(long actorId, long societyId, String decisionFilter, int page, int pageSize) {
        requireAdminOrTreasurer(actorId, societyId);
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;
        String decision = decisionFilter == null ? "" : decisionFilter.trim();

        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT ad.id, ad.submission_id, ad.decided_by, u.full_name AS decided_by_name,
                       ad.decision, ad.reason, ad.linked_bank_transaction_id, ad.created_at
                FROM admin_decisions ad
                JOIN users u ON u.id = ad.decided_by
                WHERE ad.society_id = ? AND (? = '' OR ad.decision = ?)
                ORDER BY ad.created_at DESC, ad.id DESC
                LIMIT ? OFFSET ?
                """, societyId, decision, decision, safeSize, offset);
        Integer total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM admin_decisions WHERE society_id = ? AND (? = '' OR decision = ?)",
                Integer.class, societyId, decision, decision);
        return paginated(items, total, safePage, safeSize);
    }

    public Map<String, Object> listAuditLogs(long actorId, long societyId, int page, int pageSize) {
        requireAdminOrTreasurer(actorId, societyId);
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;

        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT al.id, al.actor_user_id, u.full_name AS actor_name, al.action,
                       al.entity_type, al.entity_id, al.details, al.request_id, al.created_at
                FROM audit_logs al
                LEFT JOIN users u ON u.id = al.actor_user_id
                WHERE al.society_id = ?
                ORDER BY al.created_at DESC, al.id DESC
                LIMIT ? OFFSET ?
                """, societyId, safeSize, offset);
        Integer total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE society_id = ?",
                Integer.class, societyId);
        return paginated(items, total, safePage, safeSize);
    }

    private long resolveAuthorizedFlat(long membershipId, long societyId, Long requestedFlatId) {
        List<Map<String, Object>> linkedFlats = jdbc.queryForList("""
                SELECT fm.flat_id, fm.is_primary
                FROM flat_members fm
                JOIN flats f ON f.id = fm.flat_id AND f.society_id = fm.society_id
                WHERE fm.membership_id = ? AND fm.society_id = ? AND f.active = TRUE
                ORDER BY fm.is_primary DESC, fm.flat_id ASC
                """, membershipId, societyId);
        if (linkedFlats.isEmpty()) {
            throw new AuthException(HttpStatus.FORBIDDEN, "NO_FLAT_ASSIGNED",
                    "No active flat linked to your society membership");
        }
        if (requestedFlatId == null) {
            return ((Number) linkedFlats.getFirst().get("flat_id")).longValue();
        }
        boolean owns = linkedFlats.stream()
                .anyMatch(f -> ((Number) f.get("flat_id")).longValue() == requestedFlatId);
        if (!owns) {
            throw new AuthException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "You are not authorized to submit payments for this flat");
        }
        return requestedFlatId;
    }

    private long requireActiveMembership(long userId, long societyId) {
        List<Long> rows = jdbc.query("""
                SELECT sm.id FROM society_memberships sm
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

    private boolean hasActiveMembership(long userId, long societyId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM society_memberships sm
                JOIN users u ON u.id = sm.user_id
                WHERE sm.user_id = ? AND sm.society_id = ? AND sm.status = 'active'
                  AND u.account_status = 'active' AND u.email_verified = TRUE
                """, Integer.class, userId, societyId);
        return count != null && count > 0;
    }

    private boolean hasAdminOrTreasurerRole(long userId, long societyId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM society_memberships sm
                JOIN users u ON u.id = sm.user_id
                WHERE sm.user_id = ? AND sm.society_id = ? AND sm.status = 'active'
                  AND sm.role IN ('admin', 'treasurer')
                  AND u.account_status = 'active' AND u.email_verified = TRUE
                """, Integer.class, userId, societyId);
        return count != null && count > 0;
    }

    private void requireAdminOrTreasurer(long actorId, long societyId) {
        if (!hasAdminOrTreasurerRole(actorId, societyId)) {
            throw new AuthException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "Active society admin or treasurer role required");
        }
    }

    private <T> T inTransaction(java.util.function.Supplier<T> action) {
        if (txTemplate == null) {
            return action.get();
        }
        return txTemplate.execute(status -> action.get());
    }

    private static Map<String, Object> paginated(List<Map<String, Object>> items, Integer total, int page, int size) {
        int totalItems = total == null ? 0 : total;
        int totalPages = totalItems == 0 ? 0 : (int) Math.ceil((double) totalItems / size);
        return Map.of("items", items, "pagination", Map.of(
                "page", page, "page_size", size, "total_items", totalItems, "total_pages", totalPages));
    }
}
