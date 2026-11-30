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
        String mimeType = "pdf".equals(sourceType) ? "application/pdf" : "text/csv";
        storage.store(storageKey, bytes, mimeType);

        boolean importCommitted = false;
        try {
            // Parse outside any DB transaction so optional Gemini assistive PDF calls never hold DB locks.
            ParsedStatement parsed = parser.parse(bytes, sourceType);
            List<String> allWarnings = new ArrayList<>(parsed.warnings());
            String initialWarningsJson = objectMapper.writeValueAsString(allWarnings);

            record ImportPersistResult(long importId, int imported, int duplicates) {}

            ImportPersistResult persisted = inTransaction(() -> {
                KeyHolder keyHolder = new GeneratedKeyHolder();
                try {
                    jdbc.update(conn -> {
                        PreparedStatement ps = conn.prepareStatement("""
                                INSERT INTO bank_statement_imports
                                    (society_id, uploaded_by, source_type, parser_mode, original_filename, storage_key, content_hash,
                                     total_rows_parsed, parse_warnings, gemini_model, import_status)
                                VALUES (?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS JSON), ?, 'processing')
                                """, new String[]{"id"});
                        ps.setLong(1, societyId);
                        ps.setLong(2, actorId);
                        ps.setString(3, sourceType);
                        ps.setString(4, parsed.parserMode());
                        ps.setString(5, originalName);
                        ps.setString(6, storageKey);
                        ps.setString(7, contentHash);
                        ps.setInt(8, parsed.totalRowsParsed());
                        ps.setString(9, initialWarningsJson);
                        ps.setString(10, parsed.geminiModel());
                        return ps;
                    }, keyHolder);
                } catch (DuplicateKeyException dup) {
                    throw new AuthException(HttpStatus.CONFLICT, "DUPLICATE_IMPORT", "This bank statement file has already been imported");
                }
                long importId = keyHolder.getKey().longValue();

                if (parsed.unreadablePdf()) {
                    jdbc.update("""
                            UPDATE bank_statement_imports
                            SET transactions_imported = 0, duplicates_skipped = 0, rows_failed = ?, import_status = 'completed_with_warnings'
                            WHERE id = ? AND society_id = ?
                            """, parsed.rowsFailed(), importId, societyId);

                    jdbc.update("""
                            INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                            VALUES (?, ?, 'bank_statement.imported_with_warnings', 'bank_statement_import', ?,
                                    JSON_OBJECT('source_type', ?, 'unreadable_pdf', TRUE), ?, ?)
                            """, societyId, actorId, importId, sourceType, requestId, ip);
                    return new ImportPersistResult(importId, 0, 0);
                }

                int imported = 0;
                int duplicates = 0;
                for (ParsedBankRow row : parsed.rows()) {
                    Integer existsUtr = jdbc.queryForObject(
                            "SELECT COUNT(*) FROM bank_transactions WHERE society_id = ? AND normalized_utr = ?",
                            Integer.class, societyId, row.normalizedUtr());
                    if (existsUtr != null && existsUtr > 0) {
                        duplicates++;
                        continue;
                    }
                    try {
                        jdbc.update(conn -> {
                            PreparedStatement ps = conn.prepareStatement("""
                                    INSERT INTO bank_transactions
                                        (society_id, import_id, source_line_number, source_page_number, parse_source, gemini_model,
                                         extraction_confidence, normalized_utr, raw_utr, amount, transaction_date,
                                         payer_name, raw_narration, raw_row_text, is_consumed)
                                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, FALSE)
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
                            ps.setString(8, row.normalizedUtr());
                            ps.setString(9, row.rawUtr());
                            ps.setBigDecimal(10, row.amount());
                            ps.setDate(11, Date.valueOf(row.transactionDate()));
                            if (row.payerName() != null) ps.setString(12, row.payerName());
                            else ps.setNull(12, Types.VARCHAR);
                            if (row.rawNarration() != null) ps.setString(13, row.rawNarration());
                            else ps.setNull(13, Types.VARCHAR);
                            if (row.rawRowText() != null) ps.setString(14, row.rawRowText());
                            else ps.setNull(14, Types.VARCHAR);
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
                result.put("parser_mode", parsed.parserMode());
                result.put("gemini_model", parsed.geminiModel());
                result.put("original_filename", originalName);
                result.put("total_rows_parsed", 0);
                result.put("transactions_imported", 0);
                result.put("duplicates_skipped", 0);
                result.put("rows_failed", parsed.rowsFailed());
                result.put("newly_matched_submissions", 0);
                result.put("unreadable_pdf", true);
                result.put("manual_review_required", true);
                result.put("import_status", "completed_with_warnings");
                result.put("warnings", allWarnings);
                return result;
            }

            ReconciliationBatchResult batch = reconciliationService.reconcileSocietyAfterImport(societyId, persisted.importId());
            if (!batch.warnings().isEmpty()) {
                allWarnings.addAll(batch.warnings());
            }

            String importStatus = (parsed.rowsFailed() > 0 || !allWarnings.isEmpty())
                    ? "completed_with_warnings"
                    : "completed";
            String finalWarningsJson = objectMapper.writeValueAsString(allWarnings);
            inTransaction(() -> {
                jdbc.update("""
                        UPDATE bank_statement_imports
                        SET transactions_imported = ?, duplicates_skipped = ?, rows_failed = ?,
                            parse_warnings = CAST(? AS JSON), import_status = ?
                        WHERE id = ? AND society_id = ?
                        """, persisted.imported(), persisted.duplicates(), parsed.rowsFailed(),
                        finalWarningsJson, importStatus, persisted.importId(), societyId);

                jdbc.update("""
                        INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details, request_id, ip_address)
                        VALUES (?, ?, 'bank_statement.imported', 'bank_statement_import', ?,
                                JSON_OBJECT('source_type', ?, 'imported', ?, 'duplicates_skipped', ?, 'rows_failed', ?,
                                            'newly_matched_submissions', ?, 'ai_proposals', ?),
                                ?, ?)
                        """, societyId, actorId, persisted.importId(), sourceType, persisted.imported(),
                        persisted.duplicates(), parsed.rowsFailed(), batch.matchedCount(), batch.aiProposalsCount(), requestId, ip);
                return null;
            });

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("import_id", persisted.importId());
            result.put("source_type", sourceType);
            result.put("parser_mode", parsed.parserMode());
            result.put("gemini_model", parsed.geminiModel());
            result.put("original_filename", originalName);
            result.put("total_rows_parsed", parsed.totalRowsParsed());
            result.put("transactions_imported", persisted.imported());
            result.put("duplicates_skipped", persisted.duplicates());
            result.put("rows_failed", parsed.rowsFailed());
            result.put("newly_matched_submissions", batch.matchedCount());
            result.put("ai_proposals_count", batch.aiProposalsCount());
            result.put("ai_proposals_rejected_count", batch.aiProposalsRejectedCount());
            result.put("unreadable_pdf", false);
            result.put("manual_review_required", !allWarnings.isEmpty());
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
                SELECT id, society_id, uploaded_by, source_type, parser_mode, gemini_model, original_filename,
                       total_rows_parsed, transactions_imported, duplicates_skipped, rows_failed,
                       parse_warnings, import_status, created_at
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
        requireAdminOrTreasurer(actorId, societyId);
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, pageSize));
        int offset = (safePage - 1) * safeSize;
        String normalizedPrefix = UtrNormalizer.normalize(utrPrefix);
        String utr = normalizedPrefix == null ? "" : normalizedPrefix;

        List<Map<String, Object>> items = jdbc.queryForList("""
                SELECT id, society_id, import_id, source_line_number, source_page_number, parse_source,
                       gemini_model, extraction_confidence, normalized_utr, raw_utr, amount, transaction_date,
                       payer_name, raw_narration, raw_row_text, is_consumed, consumed_by_ledger_id, consumed_at, created_at
                FROM bank_transactions
                WHERE society_id = ?
                  AND (? IS NULL OR is_consumed = ?)
                  AND (? IS NULL OR import_id = ?)
                  AND (? = '' OR normalized_utr LIKE CONCAT(?, '%'))
                ORDER BY transaction_date DESC, id DESC
                LIMIT ? OFFSET ?
                """, societyId, isConsumed, isConsumed, importId, importId, utr, utr, safeSize, offset);

        Integer total = jdbc.queryForObject("""
                SELECT COUNT(*) FROM bank_transactions
                WHERE society_id = ?
                  AND (? IS NULL OR is_consumed = ?)
                  AND (? IS NULL OR import_id = ?)
                  AND (? = '' OR normalized_utr LIKE CONCAT(?, '%'))
                """, Integer.class, societyId, isConsumed, isConsumed, importId, importId, utr, utr);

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
