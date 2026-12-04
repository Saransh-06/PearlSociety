package in.pearlsociety.bank;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.pearlsociety.auth.AuthException;
import in.pearlsociety.bank.BankStatementParser.ParsedBankRow;
import in.pearlsociety.bank.BankStatementParser.ParsedStatement;
import in.pearlsociety.payment.ReconciliationService;
import in.pearlsociety.payment.ReconciliationService.ReconciliationBatchResult;
import in.pearlsociety.payment.UtrNormalizer;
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
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class BankImportService {

    private final JdbcTemplate jdbc;
    private final ProofStorage storage;
    private final BankStatementParser parser;
    private final ObjectMapper objectMapper;
    private final ReconciliationService reconciliationService;
    private final TransactionTemplate txTemplate;

    public BankImportService(JdbcTemplate jdbc, ProofStorage storage, BankStatementParser parser, ObjectMapper objectMapper) {
        this(jdbc, storage, parser, objectMapper, new ReconciliationService(jdbc), null);
    }

    public BankImportService(
            JdbcTemplate jdbc,
            ProofStorage storage,
            BankStatementParser parser,
            ObjectMapper objectMapper,
            ReconciliationService reconciliationService) {
        this(jdbc, storage, parser, objectMapper, reconciliationService, null);
    }

    @Autowired
    public BankImportService(
            JdbcTemplate jdbc,
            ProofStorage storage,
            BankStatementParser parser,
            ObjectMapper objectMapper,
            ReconciliationService reconciliationService,
            PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.parser = parser;
        this.objectMapper = objectMapper;
        this.reconciliationService = reconciliationService;
        this.txTemplate = txManager != null ? new TransactionTemplate(txManager) : null;
    }

    public Map<String, Object> importStatement(long actorId, long societyId, MultipartFile file,
                                               String requestId, String ip) {
        requireAdminOrTreasurer(actorId, societyId);
        if (file == null || file.isEmpty()) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "EMPTY_FILE", "Bank statement file is empty");
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "UNREADABLE_FILE", "Could not read uploaded file");
        }

        String sourceType = FileSniffer.detectBankStatementType(bytes);
        String contentHash = FileSniffer.sha256Hex(bytes);

        Integer existingHash = jdbc.queryForObject(
                "SELECT COUNT(*) FROM bank_statement_imports WHERE society_id = ? AND content_hash = ?",
                Integer.class, societyId, contentHash);
        if (existingHash != null && existingHash > 0) {
            throw new AuthException(HttpStatus.CONFLICT, "DUPLICATE_IMPORT", "This bank statement file has already been imported");
        }

        String rawName = file.getOriginalFilename() != null && !file.getOriginalFilename().isBlank()
                ? file.getOriginalFilename().trim()
                : "statement." + sourceType;
        String originalName = rawName.length() > 255 ? rawName.substring(0, 255) : rawName;

        String storageKey = "bank-statements/" + societyId + "/" + UUID.randomUUID() + "." + sourceType;
        String mimeType = FileSniffer.mimeTypeForStatementSource(sourceType);
        storage.store(storageKey, bytes, mimeType);

        boolean importCommitted = false;
        try {
            // Parse outside any DB transaction so optional Gemini assistive PDF calls never hold DB locks.
            ParsedStatement parsed = parser.parse(bytes, sourceType);
            List<String> allWarnings = new ArrayList<>(parsed.warnings());

            // Detect circular evidence: exact same file uploaded previously as resident payment proof in this society.
            List<Map<String, Object>> matchingProofs = jdbc.queryForList("""
                    SELECT id FROM payment_submissions
                    WHERE society_id = ? AND proof_content_hash = ? AND status <> 'failed'
                    LIMIT 1
                    """, societyId, contentHash);
            boolean circularProofWarning = !matchingProofs.isEmpty();
            if (circularProofWarning) {
                long proofId = ((Number) matchingProofs.getFirst().get("id")).longValue();
                allWarnings.add("Circular evidence warning: This exact file matches resident payment proof #" + proofId
                        + ". Independently verify against your bank account or statement before confirming.");
            }

            String initialWarningsJson = objectMapper.writeValueAsString(allWarnings);
            String documentType = parsed.documentType() != null ? parsed.documentType() : "bank_statement";

            record ImportPersistResult(long importId, int imported, int duplicates) {}

            ImportPersistResult persisted = inTransaction(() -> {
                KeyHolder keyHolder = new GeneratedKeyHolder();
                try {
                    jdbc.update(conn -> {
                        PreparedStatement ps = conn.prepareStatement("""
                                INSERT INTO bank_statement_imports
                                    (society_id, uploaded_by, source_type, document_type, circular_proof_warning,
                                     parser_mode, original_filename, storage_key, content_hash,
                                     total_rows_parsed, parse_warnings, gemini_model, import_status)
                                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS JSON), ?, 'processing')
                                """, new String[]{"id"});
                        ps.setLong(1, societyId);
                        ps.setLong(2, actorId);
                        ps.setString(3, sourceType);
                        ps.setString(4, documentType);
                        ps.setBoolean(5, circularProofWarning);
                        ps.setString(6, parsed.parserMode());
                        ps.setString(7, originalName);
                        ps.setString(8, storageKey);
                        ps.setString(9, contentHash);
                        ps.setInt(10, parsed.totalRowsParsed());
                        ps.setString(11, initialWarningsJson);
                        ps.setString(12, parsed.geminiModel());
                        return ps;
                    }, keyHolder);
                } catch (DuplicateKeyException dup) {
                    throw new AuthException(HttpStatus.CONFLICT, "DUPLICATE_IMPORT", "This bank statement file has already been imported");
                }
                long importId = keyHolder.getKey().longValue();

                if (parsed.unreadablePdf()) {
                    jdbc.update("""
                            UPDATE bank_statement_imports
                            SET transactions_imported = 0, duplicates_skipped = 0, rows_skipped = ?, rows_failed = ?, import_status = 'completed_with_warnings'
                            WHERE id = ? AND society_id = ?
                            """, parsed.rowsSkipped(), parsed.rowsFailed(), importId, societyId);

                    jdbc.update("""
                            INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                            VALUES (?, ?, 'bank_statement.imported_with_warnings', 'bank_statement_import', ?,
                                    JSON_OBJECT('source_type', ?, 'document_type', ?, 'unreadable_pdf', TRUE, 'ai_unavailable', ?), ?, ?)
                            """, societyId, actorId, importId, sourceType, documentType, parsed.aiUnavailable(), requestId, ip);
                    return new ImportPersistResult(importId, 0, 0);
                }

                int imported = 0;
                int duplicates = 0;
                for (ParsedBankRow row : parsed.rows()) {
                    if (row.normalizedUtr() != null) {
                        Integer existsUtr = jdbc.queryForObject(
                                "SELECT COUNT(*) FROM bank_transactions WHERE society_id = ? AND normalized_utr = ?",
                                Integer.class, societyId, row.normalizedUtr());
                        if (existsUtr != null && existsUtr > 0) {
                            duplicates++;
                            continue;
                        }
                    }
                    String missingJson;
                    try {
                        missingJson = objectMapper.writeValueAsString(row.missingFields() != null ? row.missingFields() : List.of());
                    } catch (Exception ex) {
                        missingJson = "[]";
                    }
                    final String finalMissingJson = missingJson;
                    try {
                        jdbc.update(conn -> {
                            PreparedStatement ps = conn.prepareStatement("""
                                    INSERT INTO bank_transactions
                                        (society_id, import_id, source_line_number, source_page_number, parse_source, gemini_model,
                                         extraction_confidence, normalized_utr, raw_utr, amount, currency, transaction_date,
                                         payer_name, raw_narration, raw_row_text, record_type, direction, payment_app,
                                         extraction_status, missing_fields_json, circular_proof_match, is_consumed, is_confirmed)
                                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS JSON), ?, FALSE, FALSE)
                                    """);
                            ps.setLong(1, societyId);
                            ps.setLong(2, importId);
                            ps.setInt(3, row.sourceLineNumber());
                            if (row.sourcePageNumber() != null) ps.setInt(4, row.sourcePageNumber());
                            else ps.setNull(4, Types.INTEGER);
                            ps.setString(5, row.parseSource());
                            if (row.geminiModel() != null) ps.setString(6, row.geminiModel());
                            else ps.setNull(6, Types.VARCHAR);
                            if (row.extractionConfidence() != null) ps.setBigDecimal(7, row.extractionConfidence());
                            else ps.setNull(7, Types.DECIMAL);
                            if (row.normalizedUtr() != null) ps.setString(8, row.normalizedUtr());
                            else ps.setNull(8, Types.VARCHAR);
                            if (row.rawUtr() != null) ps.setString(9, row.rawUtr());
                            else ps.setNull(9, Types.VARCHAR);
                            if (row.amount() != null) ps.setBigDecimal(10, row.amount());
                            else ps.setNull(10, Types.DECIMAL);
                            ps.setString(11, row.currency() != null ? row.currency() : "INR");
                            if (row.transactionDate() != null) ps.setDate(12, Date.valueOf(row.transactionDate()));
                            else ps.setNull(12, Types.DATE);
                            if (row.payerName() != null) ps.setString(13, row.payerName());
                            else ps.setNull(13, Types.VARCHAR);
                            if (row.rawNarration() != null) ps.setString(14, row.rawNarration());
                            else ps.setNull(14, Types.VARCHAR);
                            if (row.rawRowText() != null) ps.setString(15, row.rawRowText());
                            else ps.setNull(15, Types.VARCHAR);
                            ps.setString(16, row.recordType() != null ? row.recordType() : "statement_row");
                            ps.setString(17, row.direction() != null ? row.direction() : "credit");
                            if (row.paymentApp() != null) ps.setString(18, row.paymentApp());
                            else ps.setNull(18, Types.VARCHAR);
                            ps.setString(19, row.extractionStatus() != null ? row.extractionStatus() : "extracted");
                            ps.setString(20, finalMissingJson);
                            ps.setBoolean(21, circularProofWarning);
                            return ps;
                        });
                        imported++;
                    } catch (DuplicateKeyException dup) {
                        duplicates++;
                    }
                }
                return new ImportPersistResult(importId, imported, duplicates);
            });
            importCommitted = true;

            if (parsed.unreadablePdf()) {
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("import_id", persisted.importId());
                result.put("source_type", sourceType);
                result.put("document_type", documentType);
                result.put("circular_proof_warning", circularProofWarning);
                result.put("parser_mode", parsed.parserMode());
                result.put("gemini_model", parsed.geminiModel());
                result.put("original_filename", originalName);
                result.put("total_rows_parsed", 0);
                result.put("transactions_imported", 0);
                result.put("duplicates_skipped", 0);
                result.put("rows_skipped", parsed.rowsSkipped());
                result.put("rows_failed", parsed.rowsFailed());
                result.put("newly_matched_submissions", 0);
                result.put("awaiting_confirmation", false);
                result.put("unreadable_pdf", true);
                result.put("ai_unavailable", parsed.aiUnavailable());
                result.put("gemini_called", parsed.geminiCalled());
                result.put("gemini_status", parsed.geminiStatus());
                result.put("gemini_error_category", parsed.geminiErrorCategory());
                result.put("gemini_extracted_rows", parsed.geminiExtractedRows());
                result.put("manual_review_required", true);
                result.put("import_status", "completed_with_warnings");
                result.put("warnings", allWarnings);
                return result;
            }

            if (persisted.duplicates() > 0) {
                allWarnings.add("Skipped " + persisted.duplicates()
                        + " duplicate credit transaction(s) matching existing normalized UTR(s) in this society");
            }
            String importStatus = (parsed.rowsFailed() > 0 || !allWarnings.isEmpty() || persisted.imported() == 0)
                    ? "completed_with_warnings"
                    : "completed";
            String finalWarningsJson = objectMapper.writeValueAsString(allWarnings);
            inTransaction(() -> {
                jdbc.update("""
                        UPDATE bank_statement_imports
                        SET transactions_imported = ?, duplicates_skipped = ?, rows_skipped = ?, rows_failed = ?,
                            parse_warnings = CAST(? AS JSON), import_status = ?
                        WHERE id = ? AND society_id = ?
                        """, persisted.imported(), persisted.duplicates(), parsed.rowsSkipped(), parsed.rowsFailed(),
                        finalWarningsJson, importStatus, persisted.importId(), societyId);

                jdbc.update("""
                        INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                        VALUES (?, ?, 'bank_statement.imported', 'bank_statement_import', ?,
                                JSON_OBJECT('source_type', ?, 'document_type', ?, 'circular_proof_warning', ?, 'imported', ?, 'duplicates_skipped', ?, 'rows_skipped', ?, 'rows_failed', ?,
                                            'awaiting_confirmation', ?),
                                ?, ?)
                        """, societyId, actorId, persisted.importId(), sourceType, documentType, circularProofWarning,
                        persisted.imported(), persisted.duplicates(), parsed.rowsSkipped(), parsed.rowsFailed(),
                        persisted.imported() > 0, requestId, ip);
                return null;
            });

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("import_id", persisted.importId());
            result.put("source_type", sourceType);
            result.put("document_type", documentType);
            result.put("circular_proof_warning", circularProofWarning);
            result.put("parser_mode", parsed.parserMode());
            result.put("gemini_model", parsed.geminiModel());
            result.put("original_filename", originalName);
            result.put("total_rows_parsed", parsed.totalRowsParsed());
            result.put("transactions_imported", persisted.imported());
            result.put("duplicates_skipped", persisted.duplicates());
            result.put("rows_skipped", parsed.rowsSkipped());
            result.put("rows_failed", parsed.rowsFailed());
            result.put("newly_matched_submissions", 0);
            result.put("awaiting_confirmation", persisted.imported() > 0);
            result.put("unreadable_pdf", false);
            result.put("ai_unavailable", parsed.aiUnavailable());
            result.put("gemini_called", parsed.geminiCalled());
            result.put("gemini_status", parsed.geminiStatus());
            result.put("gemini_error_category", parsed.geminiErrorCategory());
            result.put("gemini_extracted_rows", parsed.geminiExtractedRows());
            result.put("manual_review_required", !allWarnings.isEmpty() || persisted.imported() == 0);
            result.put("import_status", importStatus);
            result.put("warnings", allWarnings);
            return result;
        } catch (AuthException ae) {
            if (!importCommitted) {
                storage.deleteQuietly(storageKey);
            }
            throw ae;
        } catch (Exception e) {
            if (!importCommitted) {
                storage.deleteQuietly(storageKey);
            }
            throw new AuthException(HttpStatus.INTERNAL_SERVER_ERROR, "IMPORT_FAILED", "Failed to process bank statement");
        }
    }

    private <T> T inTransaction(java.util.function.Supplier<T> action) {
        if (txTemplate == null) {
            return action.get();
        }
        return txTemplate.execute(status -> action.get());
    }

    public Map<String, Object> confirmImport(long actorId, long societyId, long importId,
                                             String requestId, String ip) {
        return confirmImport(actorId, societyId, importId, false, false, requestId, ip);
    }

    public Map<String, Object> confirmImport(long actorId, long societyId, long importId,
                                             boolean acknowledgeReceiptCredit,
                                             boolean acknowledgeCircularProof,
                                             String requestId, String ip) {
        requireAdminOrTreasurer(actorId, societyId);
        inTransaction(() -> {
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    SELECT id, import_status, confirmed_at, document_type, circular_proof_warning
                    FROM bank_statement_imports
                    WHERE id = ? AND society_id = ?
                    FOR UPDATE
                    """, importId, societyId);
            if (rows.isEmpty()) {
                throw new AuthException(HttpStatus.NOT_FOUND, "IMPORT_NOT_FOUND", "Bank statement import not found");
            }
            Map<String, Object> imp = rows.getFirst();
            String docType = String.valueOf(imp.getOrDefault("document_type", "bank_statement"));
            boolean isCircular = Boolean.TRUE.equals(imp.get("circular_proof_warning"));

            Integer incompleteCount = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM bank_transactions
                    WHERE society_id = ? AND import_id = ?
                      AND (normalized_utr IS NULL OR amount IS NULL OR amount <= 0 OR transaction_date IS NULL)
                    """, Integer.class, societyId, importId);
            if (incompleteCount != null && incompleteCount > 0) {
                throw new AuthException(HttpStatus.UNPROCESSABLE_ENTITY, "INCOMPLETE_ROWS",
                        "Complete or remove staged rows with missing UTR, amount, or transaction date before confirming");
            }

            Integer debitCount = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM bank_transactions
                    WHERE society_id = ? AND import_id = ? AND direction = 'debit'
                    """, Integer.class, societyId, importId);
            if (debitCount != null && debitCount > 0) {
                throw new AuthException(HttpStatus.UNPROCESSABLE_ENTITY, "DEBIT_ROW_PRESENT",
                        "Remove debit rows before confirming incoming credit transactions");
            }

            if ("transaction_receipt".equals(docType) && !acknowledgeReceiptCredit) {
                throw new AuthException(HttpStatus.UNPROCESSABLE_ENTITY, "RECEIPT_CONFIRMATION_REQUIRED",
                        "Explicitly confirm that this transaction receipt represents a credit received by the society");
            }
            if (isCircular && !acknowledgeCircularProof) {
                throw new AuthException(HttpStatus.UNPROCESSABLE_ENTITY, "CIRCULAR_EVIDENCE_CONFIRMATION_REQUIRED",
                        "This file matches a resident's uploaded proof. Independently verify against your bank account/statement before confirming");
            }

            jdbc.update("""
                    UPDATE bank_statement_imports
                    SET confirmed_at = COALESCE(confirmed_at, UTC_TIMESTAMP(6)),
                        confirmed_by = COALESCE(confirmed_by, ?)
                    WHERE id = ? AND society_id = ?
                    """, actorId, importId, societyId);
            jdbc.update("""
                    UPDATE bank_transactions
                    SET is_confirmed = TRUE,
                        direction = 'credit',
                        extraction_status = 'extracted',
                        missing_fields_json = CAST('[]' AS JSON)
                    WHERE society_id = ? AND import_id = ?
                    """, societyId, importId);
            return null;
        });

        ReconciliationBatchResult batch = reconciliationService.reconcileSocietyAfterImport(societyId, importId);
        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, 'bank_statement.confirmed', 'bank_statement_import', ?,
                        JSON_OBJECT('newly_matched_submissions', ?, 'ai_proposals', ?), ?, ?)
                """, societyId, actorId, importId, batch.matchedCount(), batch.aiProposalsCount(), requestId, ip);

        return Map.of(
                "import_id", importId,
                "confirmed", true,
                "newly_matched_submissions", batch.matchedCount(),
                "ai_proposals_count", batch.aiProposalsCount(),
                "ai_proposals_rejected_count", batch.aiProposalsRejectedCount(),
                "warnings", batch.warnings());
    }

    @Transactional
    public Map<String, Object> updateBankTransaction(
            long actorId,
            long societyId,
            long txId,
            String rawUtr,
            java.math.BigDecimal amount,
            java.time.LocalDate transactionDate,
            String payerName,
            String requestId,
            String ip) {
        requireAdminOrTreasurer(actorId, societyId);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, import_id, normalized_utr, raw_utr, amount, transaction_date, payer_name, is_consumed, is_confirmed
                FROM bank_transactions
                WHERE id = ? AND society_id = ?
                FOR UPDATE
                """, txId, societyId);
        if (rows.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "BANK_TX_NOT_FOUND", "Bank transaction not found");
        }
        Map<String, Object> existing = rows.getFirst();
        if (Boolean.TRUE.equals(existing.get("is_consumed"))) {
            throw new AuthException(HttpStatus.CONFLICT, "BANK_TX_CONSUMED", "Cannot edit a consumed bank transaction");
        }

        String nextRawUtr = (rawUtr != null && !rawUtr.isBlank()) ? rawUtr.trim() : (String) existing.get("raw_utr");
        String nextNormUtr = UtrNormalizer.normalize(nextRawUtr);
        if (!UtrNormalizer.isValidLength(nextNormUtr)) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_UTR", "UTR must be 6-40 alphanumeric characters");
        }
        java.math.BigDecimal nextAmt = amount != null ? amount : (java.math.BigDecimal) existing.get("amount");
        if (nextAmt == null || nextAmt.compareTo(java.math.BigDecimal.ZERO) <= 0) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_AMOUNT", "Amount must be positive");
        }
        java.time.LocalDate nextDate = transactionDate != null
                ? transactionDate
                : ReconciliationService.toLocalDate(existing.get("transaction_date"));
        if (nextDate == null) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_DATE", "Transaction date is required");
        }
        String nextPayer = payerName != null ? (payerName.isBlank() ? null : payerName.trim()) : (String) existing.get("payer_name");

        try {
            jdbc.update("""
                    UPDATE bank_transactions
                    SET raw_utr = ?, normalized_utr = ?, amount = ?, transaction_date = ?, payer_name = ?,
                        direction = 'credit', extraction_status = 'extracted', missing_fields_json = CAST('[]' AS JSON)
                    WHERE id = ? AND society_id = ?
                    """, nextRawUtr, nextNormUtr, nextAmt, Date.valueOf(nextDate), nextPayer, txId, societyId);
        } catch (DuplicateKeyException dup) {
            throw new AuthException(HttpStatus.CONFLICT, "DUPLICATE_UTR", "Another transaction in this society already uses this UTR");
        }

        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, 'bank_transaction.updated', 'bank_transaction', ?,
                        JSON_OBJECT('normalized_utr', ?, 'amount', ?), ?, ?)
                """, societyId, actorId, txId, nextNormUtr, nextAmt, requestId, ip);

        Map<String, Object> updated = new LinkedHashMap<>();
        updated.put("id", txId);
        updated.put("normalized_utr", nextNormUtr);
        updated.put("raw_utr", nextRawUtr);
        updated.put("amount", nextAmt);
        updated.put("transaction_date", nextDate.toString());
        updated.put("payer_name", nextPayer);

        if (Boolean.TRUE.equals(existing.get("is_confirmed"))) {
            Long importId = existing.get("import_id") instanceof Number n ? n.longValue() : null;
            ReconciliationBatchResult batch = reconciliationService.reconcileSocietyAfterImport(societyId, importId);
            updated.put("newly_matched_submissions", batch.matchedCount());
        }
        return updated;
    }

    @Transactional
    public Map<String, Object> deleteUnconfirmedBankTransaction(
            long actorId,
            long societyId,
            long txId,
            String requestId,
            String ip) {
        requireAdminOrTreasurer(actorId, societyId);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, import_id, normalized_utr, is_consumed, is_confirmed
                FROM bank_transactions
                WHERE id = ? AND society_id = ?
                FOR UPDATE
                """, txId, societyId);
        if (rows.isEmpty()) {
            throw new AuthException(HttpStatus.NOT_FOUND, "BANK_TX_NOT_FOUND", "Bank transaction not found");
        }
        Map<String, Object> existing = rows.getFirst();
        if (Boolean.TRUE.equals(existing.get("is_consumed"))) {
            throw new AuthException(HttpStatus.CONFLICT, "BANK_TX_CONSUMED", "Cannot remove a consumed bank transaction");
        }
        if (Boolean.TRUE.equals(existing.get("is_confirmed"))) {
            throw new AuthException(HttpStatus.CONFLICT, "BANK_TX_CONFIRMED", "Cannot remove an already confirmed bank transaction");
        }

        jdbc.update("DELETE FROM bank_transactions WHERE id = ? AND society_id = ?", txId, societyId);
        Long importId = existing.get("import_id") instanceof Number n ? n.longValue() : null;
        if (importId != null) {
            jdbc.update("""
                    UPDATE bank_statement_imports
                    SET transactions_imported = GREATEST(0, transactions_imported - 1)
                    WHERE id = ? AND society_id = ?
                    """, importId, societyId);
        }
        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, 'bank_transaction.removed', 'bank_transaction', ?,
                        JSON_OBJECT('normalized_utr', ?, 'import_id', ?), ?, ?)
                """, societyId, actorId, txId, existing.get("normalized_utr"), importId, requestId, ip);

        return Map.of("deleted", true, "id", txId, "import_id", importId);
    }

    public Map<String, Object> retryImportReconciliation(long actorId, long societyId, long importId,
                                                         String requestId, String ip) {
        requireAdminOrTreasurer(actorId, societyId);
        Integer exists = jdbc.queryForObject(
                "SELECT COUNT(*) FROM bank_statement_imports WHERE id = ? AND society_id = ?",
                Integer.class, importId, societyId);
        if (exists == null || exists == 0) {
            throw new AuthException(HttpStatus.NOT_FOUND, "IMPORT_NOT_FOUND", "Bank statement import not found");
        }

        ReconciliationBatchResult batch = reconciliationService.reconcileSocietyAfterImport(societyId, importId);
        jdbc.update("""
                INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                VALUES (?, ?, 'bank_statement.reconcile_retried', 'bank_statement_import', ?,
                        JSON_OBJECT('newly_matched_submissions', ?, 'ai_proposals', ?), ?, ?)
                """, societyId, actorId, importId, batch.matchedCount(), batch.aiProposalsCount(), requestId, ip);

        return Map.of(
                "import_id", importId,
                "newly_matched_submissions", batch.matchedCount(),
                "ai_proposals_count", batch.aiProposalsCount(),
                "ai_proposals_rejected_count", batch.aiProposalsRejectedCount(),
                "warnings", batch.warnings());
    }

    public Map<String, Object> listImports(long actorId, long societyId, int page, int pageSize) {
        requireAdminOrTreasurer(actorId, societyId);
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;

        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT id, society_id, uploaded_by, source_type, document_type, circular_proof_warning,
                       parser_mode, gemini_model, original_filename,
                       total_rows_parsed, transactions_imported, duplicates_skipped, rows_skipped, rows_failed,
                       parse_warnings, import_status, confirmed_at, confirmed_by, created_at
                FROM bank_statement_imports
                WHERE society_id = ?
                ORDER BY created_at DESC, id DESC
                LIMIT ? OFFSET ?
                """, societyId, safeSize, offset);

        Integer total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM bank_statement_imports WHERE society_id = ?",
                Integer.class, societyId);
        return paginated(items, total, safePage, safeSize);
    }

    public Map<String, Object> listBankTransactions(long actorId, long societyId, Boolean isConsumed,
                                                    Long importId, String utrPrefix, int page, int pageSize) {
        return listBankTransactions(actorId, societyId, isConsumed, null, importId, utrPrefix, page, pageSize);
    }

    public Map<String, Object> listBankTransactions(long actorId, long societyId, Boolean isConsumed,
                                                    Boolean isConfirmed, Long importId, String utrPrefix, int page, int pageSize) {
        requireAdminOrTreasurer(actorId, societyId);
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;
        String normalizedPrefix = UtrNormalizer.normalize(utrPrefix);
        String utr = normalizedPrefix == null ? "" : normalizedPrefix;

        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT bt.id, bt.society_id, bt.import_id, bsi.original_filename AS import_filename,
                       bt.source_line_number, bt.source_page_number, bt.parse_source,
                       bt.gemini_model, bt.extraction_confidence, bt.normalized_utr, bt.raw_utr,
                       bt.amount, bt.currency, bt.transaction_date, bt.payer_name, bt.raw_narration, bt.raw_row_text,
                       bt.record_type, bt.direction, bt.payment_app, bt.extraction_status, bt.missing_fields_json,
                       bt.circular_proof_match,
                       bt.is_consumed, bt.is_confirmed, bt.consumed_by_ledger_id, bt.consumed_at, bt.created_at
                FROM bank_transactions bt
                LEFT JOIN bank_statement_imports bsi ON bsi.id = bt.import_id AND bsi.society_id = bt.society_id
                WHERE bt.society_id = ?
                  AND (? IS NULL OR bt.is_consumed = ?)
                  AND (? IS NULL OR bt.is_confirmed = ?)
                  AND (? IS NULL OR bt.import_id = ?)
                  AND (? = '' OR bt.normalized_utr LIKE CONCAT(?, '%'))
                ORDER BY bt.transaction_date DESC, bt.id DESC
                LIMIT ? OFFSET ?
                """, societyId, isConsumed, isConsumed, isConfirmed, isConfirmed, importId, importId, utr, utr, safeSize, offset);

        Integer total = jdbc.queryForObject("""
                SELECT COUNT(*) FROM bank_transactions bt
                WHERE bt.society_id = ?
                  AND (? IS NULL OR bt.is_consumed = ?)
                  AND (? IS NULL OR bt.is_confirmed = ?)
                  AND (? IS NULL OR bt.import_id = ?)
                  AND (? = '' OR bt.normalized_utr LIKE CONCAT(?, '%'))
                """, Integer.class, societyId, isConsumed, isConsumed, isConfirmed, isConfirmed, importId, importId, utr, utr);

        return paginated(items, total, safePage, safeSize);
    }

    private void requireAdminOrTreasurer(long actorId, long societyId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM society_memberships sm
                JOIN users u ON u.id = sm.user_id
                WHERE sm.user_id = ? AND sm.society_id = ? AND sm.status = 'active'
                  AND sm.role IN ('admin', 'treasurer')
                  AND u.account_status = 'active' AND u.email_verified = TRUE
                """, Integer.class, actorId, societyId);
        if (count == null || count == 0) {
            throw new AuthException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Active society admin or treasurer role required");
        }
    }

    private static Map<String, Object> paginated(List<Map<String, Object>> items, Integer total, int page, int size) {
        int totalItems = total == null ? 0 : total;
        int totalPages = totalItems == 0 ? 0 : (int) Math.ceil((double) totalItems / size);
        return Map.of("items", items, "pagination", Map.of(
                "page", page, "page_size", size, "total_items", totalItems, "total_pages", totalPages));
    }
}
