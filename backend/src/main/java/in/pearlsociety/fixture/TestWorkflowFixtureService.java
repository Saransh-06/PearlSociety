package in.pearlsociety.fixture;

import in.pearlsociety.storage.FileSniffer;
import in.pearlsociety.storage.ProofStorage;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Types;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Repeatable, idempotent synthetic test fixture seeder for {@code local}, {@code test},
 * and {@code staging} profiles only. Never active in {@code cloud}/production.
 */
@Service
@Profile({"local", "test", "staging"})
public class TestWorkflowFixtureService {

    public static final String FIXTURE_SOCIETY_SLUG = "pearl-test-heights";
    public static final String FIXTURE_SOCIETY_NAME = "Pearl Test Heights CHS";
    public static final String FIXTURE_ADMIN_EMAIL = "fixture.admin@pearlsociety.test";
    public static final String FIXTURE_RESIDENT_EMAIL = "fixture.resident@pearlsociety.test";

    public static final String UTR_MATCHABLE = "TESTUTR406215735118";
    public static final String UTR_UNMATCHED = "TESTUNMATCHED990011";
    public static final String UTR_MISMATCH = "TESTMISMATCH880022";
    public static final String UTR_DUPLICATE_CONSUMED = "TESTDUP770033";
    public static final String UTR_CIRCULAR = "TESTCIRC660044";

    private static final byte[] SYNTHETIC_PNG_1X1 = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
            0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, (byte) 0xC4, (byte) 0x89,
            0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41, 0x54,
            0x78, (byte) 0x9C, 0x63, 0x00, 0x01, 0x00, 0x00, 0x05, 0x00, 0x01,
            0x0D, 0x0A, 0x2D, (byte) 0xB4, 0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44,
            (byte) 0xAE, 0x42, 0x60, (byte) 0x82
    };

    private final JdbcTemplate jdbc;
    private final ProofStorage storage;
    private final Argon2PasswordEncoder passwordEncoder = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();

    public TestWorkflowFixtureService(JdbcTemplate jdbc, ProofStorage storage) {
        this.jdbc = jdbc;
        this.storage = storage;
    }

    public record FixtureSummary(
            long societyId,
            long adminUserId,
            long residentUserId,
            long flatId,
            long invoiceId,
            long stagedReceiptImportId,
            long circularImportId,
            long consumedReferenceImportId,
            long matchableSubmissionId,
            boolean alreadySeeded) {}

    @Transactional
    public FixtureSummary seedFixture(String adminPasswordRaw) {
        if (adminPasswordRaw == null || adminPasswordRaw.isBlank()) {
            throw new IllegalStateException(
                    "PEARL_FIXTURE_ADMIN_PASSWORD must be provided explicitly when seeding test fixtures");
        }

        List<Map<String, Object>> existingSoc = jdbc.queryForList(
                "SELECT id FROM societies WHERE slug = ? LIMIT 1", FIXTURE_SOCIETY_SLUG);
        if (!existingSoc.isEmpty()) {
            long societyId = ((Number) existingSoc.getFirst().get("id")).longValue();
            return loadExistingSummary(societyId);
        }

        long adminUserId = upsertUser(FIXTURE_ADMIN_EMAIL, "Fixture Admin");
        long residentUserId = upsertUser(FIXTURE_RESIDENT_EMAIL, "Fixture Resident");

        KeyHolder socKey = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO societies (name, slug, active)
                    VALUES (?, ?, TRUE)
                    """, new String[]{"id"});
            ps.setString(1, FIXTURE_SOCIETY_NAME);
            ps.setString(2, FIXTURE_SOCIETY_SLUG);
            return ps;
        }, socKey);
        long societyId = socKey.getKey().longValue();

        KeyHolder bldKey = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO buildings (society_id, name)
                    VALUES (?, 'Tower T')
                    """, new String[]{"id"});
            ps.setLong(1, societyId);
            return ps;
        }, bldKey);
        long buildingId = bldKey.getKey().longValue();

        KeyHolder flatKey = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO flats (society_id, building_id, unit_number, floor_number, monthly_maintenance)
                    VALUES (?, ?, 'T-101', 1, 2500.00)
                    """, new String[]{"id"});
            ps.setLong(1, societyId);
            ps.setLong(2, buildingId);
            return ps;
        }, flatKey);
        long flatId = flatKey.getKey().longValue();

        KeyHolder adminMemKey = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO society_memberships (society_id, user_id, role, status)
                    VALUES (?, ?, 'admin', 'active')
                    """, new String[]{"id"});
            ps.setLong(1, societyId);
            ps.setLong(2, adminUserId);
            return ps;
        }, adminMemKey);
        long adminMembershipId = adminMemKey.getKey().longValue();

        String adminHash = passwordEncoder.encode(adminPasswordRaw);
        jdbc.update("""
                INSERT INTO admin_credentials (society_id, membership_id, password_hash)
                VALUES (?, ?, ?)
                """, societyId, adminMembershipId, adminHash);

        KeyHolder resMemKey = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO society_memberships (society_id, user_id, role, status)
                    VALUES (?, ?, 'resident', 'active')
                    """, new String[]{"id"});
            ps.setLong(1, societyId);
            ps.setLong(2, residentUserId);
            return ps;
        }, resMemKey);
        long residentMembershipId = resMemKey.getKey().longValue();

        jdbc.update("""
                INSERT INTO flat_members (society_id, flat_id, membership_id, is_primary)
                VALUES (?, ?, ?, TRUE)
                """, societyId, flatId, residentMembershipId);

        KeyHolder invKey = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO invoices
                        (society_id, flat_id, billing_period, due_date, total_amount, paid_amount, balance_amount, status)
                    VALUES (?, ?, '2026-12', '2026-12-10', 2500.00, 0.00, 2500.00, 'unpaid')
                    """, new String[]{"id"});
            ps.setLong(1, societyId);
            ps.setLong(2, flatId);
            return ps;
        }, invKey);
        long invoiceId = invKey.getKey().longValue();

        // Store synthetic proofs/statements in configured local/test storage
        String matchableProofKey = "proofs/" + societyId + "/" + residentUserId + "/fixture-matchable.png";
        storage.store(matchableProofKey, SYNTHETIC_PNG_1X1, "image/png");
        String matchableHash = sha256Variant("fixture-matchable");

        String circularBytesText = "PhonePe Synthetic Circular Receipt\nUTR: " + UTR_CIRCULAR + "\nRs. 900\n2026-12-01\n";
        byte[] circularBytes = circularBytesText.getBytes(StandardCharsets.UTF_8);
        String circularHash = FileSniffer.sha256Hex(circularBytes);
        String circularProofKey = "proofs/" + societyId + "/" + residentUserId + "/fixture-circular.png";
        storage.store(circularProofKey, circularBytes, "image/png");

        // Resident submissions covering matchable, unmatched, mismatch, duplicate, and circular
        long matchableSubId = insertSubmission(societyId, flatId, residentUserId, matchableProofKey, matchableHash,
                new BigDecimal("2500.00"), UTR_MATCHABLE, LocalDate.of(2026, 12, 1),
                "pending_review", "Awaiting confirmed bank statement transaction");

        insertSubmission(societyId, flatId, residentUserId, matchableProofKey, sha256Variant("fixture-unmatched"),
                new BigDecimal("1500.00"), UTR_UNMATCHED, LocalDate.of(2026, 12, 1),
                "pending_review", "UTR " + UTR_UNMATCHED + " not found in confirmed bank transactions");

        insertSubmission(societyId, flatId, residentUserId, matchableProofKey, sha256Variant("fixture-mismatch"),
                new BigDecimal("1800.00"), UTR_MISMATCH, LocalDate.of(2026, 12, 1),
                "pending_review", "Amount mismatch: proof claims 1800.00 vs bank record 2000.00");

        insertSubmission(societyId, flatId, residentUserId, circularProofKey, circularHash,
                new BigDecimal("900.00"), UTR_CIRCULAR, LocalDate.of(2026, 12, 1),
                "pending_review", "Awaiting independent bank verification");

        // Import Batch 1: Staged Needs Admin Review (single-transaction receipt missing date + amount-mismatch row + incomplete row)
        long stagedImportId = insertImport(societyId, adminUserId, "pdf", "transaction_receipt", false,
                "deterministic_receipt_pdf", "fixture-phonepe-receipt.pdf",
                "bank-statements/" + societyId + "/fixture-phonepe-receipt.pdf",
                sha256Variant("fixture-import-1"), 3, 3, 0, 0, 0,
                "[\"Single-transaction receipt staged for admin review; complete missing date before confirming.\"]",
                "completed_with_warnings", null, null);

        insertBankTx(societyId, stagedImportId, 1, "deterministic_receipt", UTR_MATCHABLE,
                new BigDecimal("2500.00"), null, "Fixture Resident", "PhonePe Receipt Pearl Test Heights",
                "transaction_receipt", "unknown", "PhonePe", "needs_review", "[\"transaction_date\",\"direction\"]",
                false, false, false);

        insertBankTx(societyId, stagedImportId, 2, "deterministic", UTR_MISMATCH,
                new BigDecimal("2000.00"), LocalDate.of(2026, 12, 1), "Fixture Resident", "NEFT MISMATCH TEST",
                "statement_row", "credit", null, "extracted", "[]",
                false, false, false);

        insertBankTx(societyId, stagedImportId, 3, "deterministic", null,
                null, LocalDate.of(2026, 12, 1), "Unknown Payer", "Incomplete row missing UTR and amount",
                "statement_row", "unknown", null, "needs_review", "[\"utr\",\"amount\"]",
                false, false, false);

        // Import Batch 2: Circular Proof Warning Batch (exact same file hash as resident's circular proof)
        long circularImportId = insertImport(societyId, adminUserId, "png", "transaction_receipt", true,
                "gemini_vision_image", "fixture-circular-receipt.png",
                "bank-statements/" + societyId + "/fixture-circular-receipt.png",
                circularHash, 1, 1, 0, 0, 0,
                "[\"Circular evidence warning: This exact file matches resident payment proof. Independently verify against your bank account before confirming.\"]",
                "completed_with_warnings", null, null);

        insertBankTx(societyId, circularImportId, 1, "gemini_vision", UTR_CIRCULAR,
                new BigDecimal("900.00"), LocalDate.of(2026, 12, 1), "Fixture Resident", "Circular receipt test",
                "transaction_receipt", "unknown", "PhonePe", "needs_review", "[\"direction\"]",
                true, false, false);

        // Import Batch 3: Already Confirmed & Consumed Reference Batch (for duplicate UTR & consumed tx verification)
        long consumedImportId = insertImport(societyId, adminUserId, "csv", "bank_statement", false,
                "deterministic_csv", "fixture-prior-settled.csv",
                "bank-statements/" + societyId + "/fixture-prior-settled.csv",
                sha256Variant("fixture-import-3"), 1, 1, 0, 0, 0,
                "[]", "completed", LocalDate.of(2026, 11, 25), adminUserId);

        long consumedTxId = insertBankTx(societyId, consumedImportId, 1, "deterministic", UTR_DUPLICATE_CONSUMED,
                new BigDecimal("1200.00"), LocalDate.of(2026, 11, 25), "Fixture Resident", "Prior settled payment",
                "statement_row", "credit", null, "extracted", "[]",
                false, true, false);

        long priorSubId = insertSubmission(societyId, flatId, residentUserId, matchableProofKey, sha256Variant("fixture-prior-sub"),
                new BigDecimal("1200.00"), UTR_DUPLICATE_CONSUMED, LocalDate.of(2026, 11, 25),
                "approved", "Prior synthetic settled payment");

        KeyHolder decKey = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO admin_decisions (society_id, submission_id, decided_by, decision, reason, linked_bank_transaction_id)
                    VALUES (?, ?, ?, 'approved', 'Fixture reference settled payment', ?)
                    """, new String[]{"id"});
            ps.setLong(1, societyId);
            ps.setLong(2, priorSubId);
            ps.setLong(3, adminUserId);
            ps.setLong(4, consumedTxId);
            return ps;
        }, decKey);
        long decisionId = decKey.getKey().longValue();

        KeyHolder ledKey = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO ledger_entries
                        (society_id, flat_id, submission_id, bank_transaction_id, decision_id,
                         amount_credited, normalized_utr, payment_date, verification_method)
                    VALUES (?, ?, ?, ?, ?, 1200.00, ?, '2026-11-25', 'matched_admin_approved')
                    """, new String[]{"id"});
            ps.setLong(1, societyId);
            ps.setLong(2, flatId);
            ps.setLong(3, priorSubId);
            ps.setLong(4, consumedTxId);
            ps.setLong(5, decisionId);
            ps.setString(6, UTR_DUPLICATE_CONSUMED);
            return ps;
        }, ledKey);
        long ledgerId = ledKey.getKey().longValue();

        jdbc.update("UPDATE bank_transactions SET is_consumed = TRUE, consumed_by_ledger_id = ?, consumed_at = UTC_TIMESTAMP(6) WHERE id = ?",
                ledgerId, consumedTxId);

        // Duplicate submission referencing the already-consumed UTR
        insertSubmission(societyId, flatId, residentUserId, matchableProofKey, sha256Variant("fixture-dup-sub"),
                new BigDecimal("1200.00"), UTR_DUPLICATE_CONSUMED, LocalDate.of(2026, 11, 25),
                "duplicate", "UTR " + UTR_DUPLICATE_CONSUMED + " has already been credited in the society ledger");

        // Unread admin notification for UI notification popover verification
        jdbc.update("""
                INSERT INTO notifications (society_id, user_id, channel, notification_type, title, body, reference_id, reference_type)
                VALUES (?, ?, 'in_app', 'bank_import_staged', 'Bank import staged for review',
                        'Fixture receipt batch requires admin review and confirmation.', ?, 'bank_statement_import')
                """, societyId, adminUserId, stagedImportId);

        return new FixtureSummary(
                societyId, adminUserId, residentUserId, flatId, invoiceId,
                stagedImportId, circularImportId, consumedImportId, matchableSubId, false);
    }

    @Transactional
    public void cleanupFixture() {
        List<Map<String, Object>> soc = jdbc.queryForList(
                "SELECT id FROM societies WHERE slug = ? LIMIT 1", FIXTURE_SOCIETY_SLUG);
        if (soc.isEmpty()) {
            return;
        }
        long societyId = ((Number) soc.getFirst().get("id")).longValue();

        jdbc.update("DELETE FROM audit_logs WHERE society_id = ?", societyId);
        jdbc.update("DELETE FROM notifications WHERE society_id = ?", societyId);
        jdbc.update("DELETE FROM admin_approval_requests WHERE society_id = ?", societyId);
        jdbc.update("DELETE FROM ai_match_proposals WHERE society_id = ?", societyId);
        jdbc.update("DELETE FROM payment_allocations WHERE society_id = ?", societyId);
        jdbc.update("UPDATE bank_transactions SET is_consumed = FALSE, consumed_by_ledger_id = NULL, consumed_at = NULL WHERE society_id = ?", societyId);
        jdbc.update("DELETE FROM ledger_entries WHERE society_id = ?", societyId);
        jdbc.update("DELETE FROM admin_decisions WHERE society_id = ?", societyId);
        jdbc.update("UPDATE payment_submissions SET matched_bank_tx_id = NULL WHERE society_id = ?", societyId);
        jdbc.update("DELETE FROM payment_submissions WHERE society_id = ?", societyId);
        jdbc.update("DELETE FROM bank_transactions WHERE society_id = ?", societyId);
        jdbc.update("DELETE FROM bank_statement_imports WHERE society_id = ?", societyId);
        jdbc.update("DELETE FROM invoices WHERE society_id = ?", societyId);
        jdbc.update("DELETE FROM flat_members WHERE society_id = ?", societyId);
        jdbc.update("DELETE FROM admin_credentials WHERE society_id = ?", societyId);
        jdbc.update("DELETE FROM society_memberships WHERE society_id = ?", societyId);
        jdbc.update("DELETE FROM flats WHERE society_id = ?", societyId);
        jdbc.update("DELETE FROM buildings WHERE society_id = ?", societyId);
        jdbc.update("DELETE FROM societies WHERE id = ?", societyId);

        jdbc.update("""
                DELETE u FROM users u
                WHERE u.email IN (?, ?)
                  AND NOT EXISTS (SELECT 1 FROM society_memberships sm WHERE sm.user_id = u.id)
                """, FIXTURE_ADMIN_EMAIL, FIXTURE_RESIDENT_EMAIL);
    }

    private FixtureSummary loadExistingSummary(long societyId) {
        long adminId = queryId("SELECT user_id FROM society_memberships WHERE society_id = ? AND role = 'admin' LIMIT 1", societyId);
        long residentId = queryId("SELECT user_id FROM society_memberships WHERE society_id = ? AND role = 'resident' LIMIT 1", societyId);
        long flatId = queryId("SELECT id FROM flats WHERE society_id = ? LIMIT 1", societyId);
        long invoiceId = queryId("SELECT id FROM invoices WHERE society_id = ? LIMIT 1", societyId);
        long stagedImportId = queryId("SELECT id FROM bank_statement_imports WHERE society_id = ? AND original_filename = 'fixture-phonepe-receipt.pdf' LIMIT 1", societyId);
        long circularImportId = queryId("SELECT id FROM bank_statement_imports WHERE society_id = ? AND circular_proof_warning = TRUE LIMIT 1", societyId);
        long consumedImportId = queryId("SELECT id FROM bank_statement_imports WHERE society_id = ? AND original_filename = 'fixture-prior-settled.csv' LIMIT 1", societyId);
        long matchableSubId = queryId("SELECT id FROM payment_submissions WHERE society_id = ? AND extracted_normalized_utr = '" + UTR_MATCHABLE + "' LIMIT 1", societyId);
        return new FixtureSummary(societyId, adminId, residentId, flatId, invoiceId,
                stagedImportId, circularImportId, consumedImportId, matchableSubId, true);
    }

    private long queryId(String sql, long societyId) {
        List<Map<String, Object>> rows = jdbc.queryForList(sql, societyId);
        return rows.isEmpty() ? 0L : ((Number) rows.getFirst().entrySet().iterator().next().getValue()).longValue();
    }

    private long upsertUser(String email, String fullName) {
        String normalized = email.trim().toLowerCase();
        List<Map<String, Object>> existing = jdbc.queryForList("SELECT id FROM users WHERE normalized_email = ? LIMIT 1", normalized);
        if (!existing.isEmpty()) {
            return ((Number) existing.getFirst().get("id")).longValue();
        }
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO users (email, normalized_email, full_name, email_verified, account_status)
                    VALUES (?, ?, ?, TRUE, 'active')
                    """, new String[]{"id"});
            ps.setString(1, email);
            ps.setString(2, normalized);
            ps.setString(3, fullName);
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    private long insertSubmission(
            long societyId, long flatId, long userId, String proofKey, String proofHash,
            BigDecimal amount, String utr, LocalDate date, String status, String reviewNotes) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO payment_submissions
                        (society_id, flat_id, user_id, proof_storage_key, proof_content_hash,
                         proof_mime_type, proof_size_bytes, extracted_amount, extracted_utr,
                         extracted_normalized_utr, extracted_date, status, review_notes)
                    VALUES (?, ?, ?, ?, ?, 'image/png', ?, ?, ?, ?, ?, ?, ?)
                    """, new String[]{"id"});
            ps.setLong(1, societyId);
            ps.setLong(2, flatId);
            ps.setLong(3, userId);
            ps.setString(4, proofKey);
            ps.setString(5, proofHash);
            ps.setInt(6, SYNTHETIC_PNG_1X1.length);
            ps.setBigDecimal(7, amount);
            ps.setString(8, utr);
            ps.setString(9, utr);
            ps.setDate(10, Date.valueOf(date));
            ps.setString(11, status);
            ps.setString(12, reviewNotes);
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    private long insertImport(
            long societyId, long uploadedBy, String sourceType, String docType, boolean circularWarning,
            String parserMode, String filename, String storageKey, String contentHash,
            int totalParsed, int imported, int duplicates, int skipped, int failed,
            String warningsJson, String status, LocalDate confirmedDate, Long confirmedBy) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO bank_statement_imports
                        (society_id, uploaded_by, source_type, document_type, circular_proof_warning,
                         parser_mode, original_filename, storage_key, content_hash,
                         total_rows_parsed, transactions_imported, duplicates_skipped, rows_skipped, rows_failed,
                         parse_warnings, import_status, confirmed_at, confirmed_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS JSON), ?, ?, ?)
                    """, new String[]{"id"});
            ps.setLong(1, societyId);
            ps.setLong(2, uploadedBy);
            ps.setString(3, sourceType);
            ps.setString(4, docType);
            ps.setBoolean(5, circularWarning);
            ps.setString(6, parserMode);
            ps.setString(7, filename);
            ps.setString(8, storageKey);
            ps.setString(9, contentHash);
            ps.setInt(10, totalParsed);
            ps.setInt(11, imported);
            ps.setInt(12, duplicates);
            ps.setInt(13, skipped);
            ps.setInt(14, failed);
            ps.setString(15, warningsJson);
            ps.setString(16, status);
            if (confirmedDate != null) ps.setTimestamp(17, java.sql.Timestamp.valueOf(confirmedDate.atStartOfDay()));
            else ps.setNull(17, Types.TIMESTAMP);
            if (confirmedBy != null) ps.setLong(18, confirmedBy);
            else ps.setNull(18, Types.BIGINT);
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    private long insertBankTx(
            long societyId, long importId, int lineNum, String parseSource,
            String utr, BigDecimal amount, LocalDate date, String payerName, String narration,
            String recordType, String direction, String paymentApp, String extractionStatus,
            String missingJson, boolean circularMatch, boolean isConfirmed, boolean isConsumed) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO bank_transactions
                        (society_id, import_id, source_line_number, parse_source,
                         normalized_utr, raw_utr, amount, currency, transaction_date,
                         payer_name, raw_narration, record_type, direction, payment_app,
                         extraction_status, missing_fields_json, circular_proof_match,
                         is_confirmed, is_consumed)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'INR', ?, ?, ?, ?, ?, ?, ?, CAST(? AS JSON), ?, ?, ?)
                    """, new String[]{"id"});
            ps.setLong(1, societyId);
            ps.setLong(2, importId);
            ps.setInt(3, lineNum);
            ps.setString(4, parseSource);
            if (utr != null) {
                ps.setString(5, utr);
                ps.setString(6, utr);
            } else {
                ps.setNull(5, Types.VARCHAR);
                ps.setNull(6, Types.VARCHAR);
            }
            if (amount != null) ps.setBigDecimal(7, amount);
            else ps.setNull(7, Types.DECIMAL);
            if (date != null) ps.setDate(8, Date.valueOf(date));
            else ps.setNull(8, Types.DATE);
            ps.setString(9, payerName);
            ps.setString(10, narration);
            ps.setString(11, recordType);
            ps.setString(12, direction);
            if (paymentApp != null) ps.setString(13, paymentApp);
            else ps.setNull(13, Types.VARCHAR);
            ps.setString(14, extractionStatus);
            ps.setString(15, missingJson);
            ps.setBoolean(16, circularMatch);
            ps.setBoolean(17, isConfirmed);
            ps.setBoolean(18, isConsumed);
            return ps;
        }, key);
        return key.getKey().longValue();
    }

    private static String sha256Variant(String label) {
        return FileSniffer.sha256Hex(("pearl-fixture-" + label).getBytes(StandardCharsets.UTF_8));
    }
}
