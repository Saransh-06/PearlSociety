package in.pearlsociety.payment;

import in.pearlsociety.ai.GeminiMatchProposer;
import in.pearlsociety.ai.GeminiMatchProposer.CandidateBankTx;
import in.pearlsociety.ai.GeminiMatchProposer.CandidateSubmission;
import in.pearlsociety.ai.GeminiMatchProposer.ProposalOutcome;
import in.pearlsociety.ai.GeminiMatchProposer.ProposedPair;
import in.pearlsociety.ai.PaymentExtractor.ExtractionOutcome;
import in.pearlsociety.ai.PaymentExtractor.ExtractionResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Types;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Evaluates extracted payment claims and AI match proposals against validation rules,
 * duplicate checks, and trusted unconsumed bank transactions.
 * <p>
 * Never credits the ledger; validated matches move to {@code matched} and create an
 * {@code admin_approval_requests} entry for mandatory individual admin/treasurer approval.
 */
@Service
public class ReconciliationService {

    public static final BigDecimal MAX_AUTO_MATCH_AMOUNT = new BigDecimal("500000.00");
    public static final BigDecimal AMOUNT_TOLERANCE = new BigDecimal("0.01");
    public static final double MIN_CONFIDENCE = 0.70;
    public static final long MAX_DATE_DIFF_DAYS = 5;

    private final JdbcTemplate jdbc;
    private final GeminiMatchProposer matchProposer;
    private final TransactionTemplate txTemplate;

    public ReconciliationService(JdbcTemplate jdbc) {
        this(jdbc, null, null);
    }

    public ReconciliationService(JdbcTemplate jdbc, GeminiMatchProposer matchProposer) {
        this(jdbc, matchProposer, null);
    }

    @Autowired
    public ReconciliationService(
            JdbcTemplate jdbc,
            GeminiMatchProposer matchProposer,
            PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.matchProposer = matchProposer;
        this.txTemplate = txManager != null ? new TransactionTemplate(txManager) : null;
    }

    public record EvaluationResult(
            String status,          // matched | pending_review | duplicate
            String decisionCase,
            String reason,
            Long matchedBankTxId) {}

    public record ReconciliationBatchResult(
            int matchedCount,
            int aiProposalsCount,
            int aiProposalsRejectedCount,
            List<String> warnings) {}

    public EvaluationResult evaluate(long societyId, long submissionId, ExtractionOutcome outcome) {
        if (outcome == null || !outcome.success() || outcome.result() == null) {
            String reason = outcome != null && outcome.failureReason() != null
                    ? outcome.failureReason()
                    : "AI extraction failed";
            return new EvaluationResult("pending_review", "EXTRACTION_FAILED", reason, null);
        }

        ExtractionResult ext = outcome.result();
        List<String> issues = new ArrayList<>();

        if (ext.amount() == null || ext.amount().compareTo(BigDecimal.ZERO) <= 0) {
            issues.add("Missing or non-positive amount");
        } else if (ext.amount().compareTo(MAX_AUTO_MATCH_AMOUNT) > 0) {
            issues.add("Amount exceeds automated threshold");
        }

        String normalizedUtr = UtrNormalizer.normalize(ext.utr());
        if (!UtrNormalizer.isValidLength(normalizedUtr)) {
            issues.add("Missing or invalid UTR length");
        }

        if (ext.transactionDate() == null) {
            issues.add("Missing transaction date");
        } else {
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            if (ext.transactionDate().isAfter(today.plusDays(1))) {
                issues.add("Transaction date is in the future");
            } else if (ext.transactionDate().isBefore(today.minusDays(90))) {
                issues.add("Transaction date is older than 90 days");
            }
        }

        if (hasLowConfidence(ext.confidence())) {
            issues.add("Low extraction confidence (< " + MIN_CONFIDENCE + ")");
        }

        if (!issues.isEmpty()) {
            return new EvaluationResult("pending_review", "VALIDATION_INCOMPLETE", String.join("; ", issues), null);
        }

        Integer ledgerDup = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger_entries WHERE society_id = ? AND normalized_utr = ?",
                Integer.class, societyId, normalizedUtr);
        if (ledgerDup != null && ledgerDup > 0) {
            return new EvaluationResult("duplicate", "UTR_ALREADY_CREDITED",
                    "UTR " + normalizedUtr + " has already been credited in the society ledger", null);
        }

        Integer activeSubDup = jdbc.queryForObject("""
                SELECT COUNT(*) FROM payment_submissions
                WHERE society_id = ? AND extracted_normalized_utr = ? AND id <> ?
                  AND status IN ('matched', 'approved', 'processing')
                """, Integer.class, societyId, normalizedUtr, submissionId);
        if (activeSubDup != null && activeSubDup > 0) {
            return new EvaluationResult("duplicate", "UTR_ALREADY_ACTIVE",
                    "Another submission with UTR " + normalizedUtr + " is already matched or approved", null);
        }

        List<Map<String, Object>> bankRows = jdbc.queryForList("""
                SELECT id, amount, transaction_date, is_consumed, is_confirmed
                FROM bank_transactions
                WHERE society_id = ? AND normalized_utr = ?
                LIMIT 2
                """, societyId, normalizedUtr);

        if (bankRows.isEmpty()) {
            return new EvaluationResult("pending_review", "UTR_NOT_FOUND",
                    "UTR " + normalizedUtr + " not found in confirmed bank transactions", null);
        }
        if (bankRows.size() > 1) {
            return new EvaluationResult("pending_review", "MULTIPLE_BANK_MATCHES",
                    "Multiple bank transactions match UTR " + normalizedUtr + "; manual review required", null);
        }

        Map<String, Object> bankTx = bankRows.getFirst();
        if (Boolean.FALSE.equals(bankTx.get("is_confirmed"))) {
            return new EvaluationResult("pending_review", "STATEMENT_UNCONFIRMED",
                    "Matching bank row exists in an unconfirmed statement import; confirm the statement import first", null);
        }
        if (Boolean.TRUE.equals(bankTx.get("is_consumed"))) {
            return new EvaluationResult("duplicate", "BANK_TX_ALREADY_CONSUMED",
                    "Bank transaction for UTR " + normalizedUtr + " is already consumed", null);
        }

        long bankTxId = ((Number) bankTx.get("id")).longValue();
        Integer existingReq = jdbc.queryForObject("""
                SELECT COUNT(*) FROM admin_approval_requests
                WHERE society_id = ? AND bank_transaction_id = ? AND status IN ('pending', 'approved')
                """, Integer.class, societyId, bankTxId);
        if (existingReq != null && existingReq > 0) {
            return new EvaluationResult("duplicate", "BANK_TX_ALREADY_MATCHED",
                    "Bank transaction for UTR " + normalizedUtr + " already has an active or approved request", null);
        }

        BigDecimal bankAmt = (BigDecimal) bankTx.get("amount");
        if (bankAmt.subtract(ext.amount()).abs().compareTo(AMOUNT_TOLERANCE) > 0) {
            return new EvaluationResult("pending_review", "AMOUNT_MISMATCH",
                    "Amount mismatch: proof claims " + ext.amount() + " vs bank record " + bankAmt, null);
        }

        LocalDate bankDate = toLocalDate(bankTx.get("transaction_date"));
        if (ext.transactionDate() != null && bankDate != null) {
            long days = Math.abs(ChronoUnit.DAYS.between(ext.transactionDate(), bankDate));
            if (days > MAX_DATE_DIFF_DAYS) {
                return new EvaluationResult("pending_review", "DATE_DISCREPANCY",
                        "Date discrepancy of " + days + " days between proof and bank record", null);
            }
        }

        return new EvaluationResult("matched", "EXACT_MATCH",
                "Matched bank transaction UTR " + normalizedUtr + " for " + bankAmt + "; awaiting admin approval",
                bankTxId);
    }

    /**
     * Records a validated match proposal and creates a single pending {@code admin_approval_requests}
     * row for individual admin review. Safe against duplicate calls.
     */
    public void recordValidatedMatchAndRequest(
            long societyId,
            long submissionId,
            long bankTxId,
            String proposalSource,
            String geminiModel,
            Double aiConfidence,
            String rationale) {
        Long proposalId = insertProposal(
                societyId, submissionId, bankTxId,
                proposalSource, geminiModel, aiConfidence, rationale,
                "valid_match", "Passed UTR, amount, date, society, and unconsumed-transaction validation");
        createApprovalRequestIfAbsent(societyId, submissionId, bankTxId, proposalId);
    }

    /**
     * Reconciles eligible {@code pending_review} submissions in {@code societyId} against unconsumed
     * {@code bank_transactions} in {@code societyId}. Uses {@link GeminiMatchProposer} when configured
     * (outside any database transaction or row lock), then locks and validates every proposal strictly
     * in a short database transaction so valid matches are never missed and invalid/conflicting/low-confidence
     * proposals never create approval requests.
     */
    public ReconciliationBatchResult reconcileSocietyAfterImport(long societyId, Long importId) {
        ProposalOutcome aiOutcome = null;
        List<String> warnings = new ArrayList<>();

        if (matchProposer != null && matchProposer.isConfigured()) {
            List<Map<String, Object>> snapshotSubs = fetchPendingSubmissions(societyId, false);
            List<Map<String, Object>> snapshotBank = fetchUnconsumedBankTransactions(societyId, false);
            if (snapshotSubs.isEmpty() || snapshotBank.isEmpty()) {
                return new ReconciliationBatchResult(0, 0, 0, List.of());
            }

            List<CandidateSubmission> aiSubs = new ArrayList<>(snapshotSubs.size());
            for (Map<String, Object> s : snapshotSubs) {
                aiSubs.add(new CandidateSubmission(
                        ((Number) s.get("id")).longValue(),
                        (String) s.get("extracted_normalized_utr"),
                        (BigDecimal) s.get("extracted_amount"),
                        toLocalDate(s.get("extracted_date")),
                        // Omit payer name from outbound Gemini payload to minimize PII exposure
                        null));
            }
            List<CandidateBankTx> aiBanks = new ArrayList<>(snapshotBank.size());
            for (Map<String, Object> b : snapshotBank) {
                aiBanks.add(new CandidateBankTx(
                        ((Number) b.get("id")).longValue(),
                        (String) b.get("normalized_utr"),
                        (BigDecimal) b.get("amount"),
                        toLocalDate(b.get("transaction_date")),
                        // Omit payer name from outbound Gemini payload to minimize PII exposure
                        null));
            }

            aiOutcome = matchProposer.proposeMatches(aiSubs, aiBanks);
            warnings.addAll(aiOutcome.warnings());
        }

        final ProposalOutcome finalAiOutcome = aiOutcome;
        return inTransaction(() -> {
            List<Map<String, Object>> pendingSubs = fetchPendingSubmissions(societyId, true);
            List<Map<String, Object>> unconsumedBank = fetchUnconsumedBankTransactions(societyId, true);
            if (pendingSubs.isEmpty() || unconsumedBank.isEmpty()) {
                return new ReconciliationBatchResult(0, 0, 0, warnings);
            }

            Map<Long, Map<String, Object>> subById = new HashMap<>();
            for (Map<String, Object> s : pendingSubs) {
                subById.put(((Number) s.get("id")).longValue(), s);
            }

            Map<Long, Map<String, Object>> bankById = new HashMap<>();
            Map<String, Map<String, Object>> bankByUtr = new HashMap<>();
            for (Map<String, Object> b : unconsumedBank) {
                long id = ((Number) b.get("id")).longValue();
                String utr = (String) b.get("normalized_utr");
                bankById.put(id, b);
                bankByUtr.putIfAbsent(utr, b);
            }

            Set<Long> matchedSubIds = new HashSet<>();
            Set<Long> matchedBankIds = new HashSet<>();
            int matchedCount = 0;
            int aiProposalsCount = 0;
            int aiProposalsRejectedCount = 0;

            if (finalAiOutcome != null) {
                for (ProposedPair pair : finalAiOutcome.proposals()) {
                    aiProposalsCount++;
                    Map<String, Object> sub = subById.get(pair.submissionId());
                    Map<String, Object> bank = bankById.get(pair.bankTransactionId());
                    if (sub == null || bank == null) {
                        aiProposalsRejectedCount++;
                        continue;
                    }
                    ValidationDecision decision = validatePair(
                            societyId, sub, bank, pair.confidence(),
                            matchedSubIds.contains(pair.submissionId()),
                            matchedBankIds.contains(pair.bankTransactionId()));

                    Long proposalId = insertProposal(
                            societyId, pair.submissionId(), pair.bankTransactionId(),
                            "gemini", finalAiOutcome.modelUsed(), pair.confidence(), pair.rationale(),
                            decision.validationStatus(), decision.reason());

                    if (decision.valid()) {
                        promoteToMatchedAndNotify(
                                societyId, pair.submissionId(), pair.bankTransactionId(),
                                (String) bank.get("normalized_utr"), proposalId);
                        matchedSubIds.add(pair.submissionId());
                        matchedBankIds.add(pair.bankTransactionId());
                        matchedCount++;
                    } else {
                        aiProposalsRejectedCount++;
                    }
                }
            }

            // Deterministic validation pass for remaining pending_review submissions
            for (Map<String, Object> sub : pendingSubs) {
                long subId = ((Number) sub.get("id")).longValue();
                if (matchedSubIds.contains(subId)) {
                    continue;
                }
                String subUtr = (String) sub.get("extracted_normalized_utr");
                Map<String, Object> bank = bankByUtr.get(subUtr);
                if (bank == null) {
                    continue;
                }
                long bankTxId = ((Number) bank.get("id")).longValue();
                ValidationDecision decision = validatePair(
                        societyId, sub, bank, 1.0,
                        matchedSubIds.contains(subId),
                        matchedBankIds.contains(bankTxId));

                if (decision.valid()) {
                    Long proposalId = insertProposal(
                            societyId, subId, bankTxId,
                            "deterministic", null, null, "Exact normalized UTR, amount, and date match",
                            "valid_match", decision.reason());
                    promoteToMatchedAndNotify(societyId, subId, bankTxId, subUtr, proposalId);
                    matchedSubIds.add(subId);
                    matchedBankIds.add(bankTxId);
                    matchedCount++;
                } else if ("rejected_amount_mismatch".equals(decision.validationStatus())
                        || "rejected_date_discrepancy".equals(decision.validationStatus())) {
                    jdbc.update("""
                            UPDATE payment_submissions
                            SET review_notes = ?, updated_at = UTC_TIMESTAMP(6)
                            WHERE id = ? AND society_id = ? AND status = 'pending_review'
                            """, decision.reason(), subId, societyId);
                }
            }

            return new ReconciliationBatchResult(matchedCount, aiProposalsCount, aiProposalsRejectedCount, warnings);
        });
    }

    private List<Map<String, Object>> fetchPendingSubmissions(long societyId, boolean forUpdate) {
        String lockClause = forUpdate ? "\n                FOR UPDATE" : "";
        return jdbc.queryForList("""
                SELECT ps.id, ps.extracted_amount, ps.extracted_normalized_utr, ps.extracted_date,
                       ps.extracted_payer, ps.ai_confidence
                FROM payment_submissions ps
                WHERE ps.society_id = ?
                  AND ps.status = 'pending_review'
                  AND ps.extracted_amount IS NOT NULL
                  AND ps.extracted_normalized_utr IS NOT NULL
                  AND NOT EXISTS (
                      SELECT 1 FROM admin_approval_requests ar
                      WHERE ar.submission_id = ps.id
                  )
                """ + lockClause, societyId);
    }

    private List<Map<String, Object>> fetchUnconsumedBankTransactions(long societyId, boolean forUpdate) {
        String lockClause = forUpdate ? "\n                FOR UPDATE" : "";
        return jdbc.queryForList("""
                SELECT bt.id, bt.import_id, bt.normalized_utr, bt.amount, bt.transaction_date,
                       bt.payer_name, bt.is_consumed
                FROM bank_transactions bt
                WHERE bt.society_id = ?
                  AND bt.is_confirmed = TRUE
                  AND bt.is_consumed = FALSE
                  AND bt.normalized_utr IS NOT NULL
                  AND bt.amount IS NOT NULL
                  AND bt.transaction_date IS NOT NULL
                  AND NOT EXISTS (
                      SELECT 1 FROM admin_approval_requests ar
                      WHERE ar.society_id = bt.society_id
                        AND ar.bank_transaction_id = bt.id
                        AND ar.status IN ('pending', 'approved')
                  )
                """ + lockClause, societyId);
    }

    private <T> T inTransaction(java.util.function.Supplier<T> action) {
        if (txTemplate == null) {
            return action.get();
        }
        return txTemplate.execute(status -> action.get());
    }

    private record ValidationDecision(boolean valid, String validationStatus, String reason) {}

    private ValidationDecision validatePair(
            long societyId,
            Map<String, Object> sub,
            Map<String, Object> bank,
            double proposalConfidence,
            boolean subAlreadyMatchedInBatch,
            boolean bankAlreadyMatchedInBatch) {
        long subId = ((Number) sub.get("id")).longValue();
        if (subAlreadyMatchedInBatch || bankAlreadyMatchedInBatch) {
            return new ValidationDecision(false, "rejected_duplicate", "Submission or bank transaction already matched");
        }
        if (Boolean.TRUE.equals(bank.get("is_consumed"))) {
            return new ValidationDecision(false, "rejected_bank_tx_consumed", "Bank transaction is already consumed");
        }
        if (proposalConfidence < MIN_CONFIDENCE) {
            return new ValidationDecision(false, "rejected_low_confidence",
                    "AI proposal confidence " + proposalConfidence + " is below threshold " + MIN_CONFIDENCE);
        }

        String subUtr = UtrNormalizer.normalize((String) sub.get("extracted_normalized_utr"));
        String bankUtr = UtrNormalizer.normalize((String) bank.get("normalized_utr"));
        if (subUtr == null || !subUtr.equals(bankUtr)) {
            return new ValidationDecision(false, "rejected_utr_mismatch",
                    "Normalized UTR mismatch: " + subUtr + " vs " + bankUtr);
        }

        BigDecimal subAmt = (BigDecimal) sub.get("extracted_amount");
        BigDecimal bankAmt = (BigDecimal) bank.get("amount");
        if (subAmt == null || bankAmt == null || bankAmt.subtract(subAmt).abs().compareTo(AMOUNT_TOLERANCE) > 0) {
            return new ValidationDecision(false, "rejected_amount_mismatch",
                    "Amount mismatch: proof claims " + subAmt + " vs bank record " + bankAmt);
        }

        LocalDate subDate = toLocalDate(sub.get("extracted_date"));
        LocalDate bankDate = toLocalDate(bank.get("transaction_date"));
        if (subDate == null || bankDate == null) {
            return new ValidationDecision(false, "rejected_date_discrepancy",
                    "Missing transaction date on submission or bank record; requires manual review");
        }
        long days = Math.abs(ChronoUnit.DAYS.between(subDate, bankDate));
        if (days > MAX_DATE_DIFF_DAYS) {
            return new ValidationDecision(false, "rejected_date_discrepancy",
                    "Date discrepancy of " + days + " days exceeds " + MAX_DATE_DIFF_DAYS + "-day tolerance");
        }

        Integer ledgerDup = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger_entries WHERE society_id = ? AND normalized_utr = ?",
                Integer.class, societyId, subUtr);
        if (ledgerDup != null && ledgerDup > 0) {
            return new ValidationDecision(false, "rejected_duplicate",
                    "UTR " + subUtr + " has already been credited in the society ledger");
        }

        Integer activeSubDup = jdbc.queryForObject("""
                SELECT COUNT(*) FROM payment_submissions
                WHERE society_id = ? AND extracted_normalized_utr = ? AND id <> ?
                  AND status IN ('matched', 'approved', 'processing')
                """, Integer.class, societyId, subUtr, subId);
        if (activeSubDup != null && activeSubDup > 0) {
            return new ValidationDecision(false, "rejected_duplicate",
                    "Another submission with UTR " + subUtr + " is already matched or approved");
        }

        return new ValidationDecision(true, "valid_match",
                "Validated UTR " + bankUtr + ", amount " + bankAmt + ", and date within tolerance");
    }

    private Long insertProposal(
            long societyId,
            long submissionId,
            long bankTxId,
            String source,
            String geminiModel,
            Double aiConfidence,
            String rationale,
            String validationStatus,
            String validationReason) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO ai_match_proposals
                        (society_id, submission_id, bank_transaction_id, proposal_source, gemini_model,
                         ai_confidence, ai_rationale, validation_status, validation_reason)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, new String[]{"id"});
            ps.setLong(1, societyId);
            ps.setLong(2, submissionId);
            ps.setLong(3, bankTxId);
            ps.setString(4, source);
            if (geminiModel != null) ps.setString(5, geminiModel);
            else ps.setNull(5, Types.VARCHAR);
            if (aiConfidence != null) ps.setBigDecimal(6, BigDecimal.valueOf(aiConfidence));
            else ps.setNull(6, Types.DECIMAL);
            if (rationale != null) ps.setString(7, truncate(rationale, 500));
            else ps.setNull(7, Types.VARCHAR);
            ps.setString(8, validationStatus);
            ps.setString(9, truncate(validationReason, 500));
            return ps;
        }, keyHolder);
        return keyHolder.getKey() != null ? keyHolder.getKey().longValue() : null;
    }

    private void createApprovalRequestIfAbsent(long societyId, long submissionId, long bankTxId, Long proposalId) {
        try {
            jdbc.update("""
                    INSERT INTO admin_approval_requests
                        (society_id, submission_id, bank_transaction_id, ai_proposal_id, status)
                    VALUES (?, ?, ?, ?, 'pending')
                    """, societyId, submissionId, bankTxId, proposalId);
        } catch (DuplicateKeyException ignored) {
            // Idempotent: at most one approval request per submission/pair
        }
    }

    private void promoteToMatchedAndNotify(
            long societyId,
            long submissionId,
            long bankTxId,
            String utr,
            Long proposalId) {
        int updated = jdbc.update("""
                UPDATE payment_submissions
                SET status = 'matched', matched_bank_tx_id = ?,
                    review_notes = CONCAT('Matched against imported bank transaction UTR ', ?),
                    updated_at = UTC_TIMESTAMP(6)
                WHERE id = ? AND society_id = ? AND status = 'pending_review'
                """, bankTxId, utr, submissionId, societyId);

        if (updated > 0) {
            createApprovalRequestIfAbsent(societyId, submissionId, bankTxId, proposalId);
            jdbc.update("""
                    INSERT INTO notifications (society_id, user_id, channel, notification_type, title, body, reference_id, reference_type)
                    SELECT ?, sm.user_id, 'in_app', 'submission_matched', 'Payment matched — ready for decision',
                           CONCAT('Submission #', ?, ' matched bank UTR ', ?, ' and is ready for approval.'), ?, 'payment_submission'
                    FROM society_memberships sm
                    WHERE sm.society_id = ? AND sm.status = 'active' AND sm.role IN ('admin', 'treasurer')
                    """, societyId, submissionId, utr, submissionId, societyId);
        }
    }

    private static boolean hasLowConfidence(Map<String, Double> confidence) {
        if (confidence == null) return false;
        Double amtConf = confidence.get("amount");
        Double utrConf = confidence.get("utr");
        return (amtConf != null && amtConf < MIN_CONFIDENCE)
                || (utrConf != null && utrConf < MIN_CONFIDENCE);
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    public static LocalDate toLocalDate(Object val) {
        return switch (val) {
            case null -> null;
            case LocalDate ld -> ld;
            case java.sql.Date sd -> sd.toLocalDate();
            default -> LocalDate.parse(val.toString());
        };
    }
}
