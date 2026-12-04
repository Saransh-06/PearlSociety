package in.pearlsociety.payment;

import in.pearlsociety.ai.GeminiMatchProposer;
import in.pearlsociety.ai.GeminiMatchProposer.CandidateBankTx;
import in.pearlsociety.ai.GeminiMatchProposer.CandidateSubmission;
import in.pearlsociety.ai.GeminiMatchProposer.ProposalOutcome;
import in.pearlsociety.ai.GeminiMatchProposer.ProposedPair;
import in.pearlsociety.ai.PaymentExtractor.ExtractionOutcome;
import in.pearlsociety.ai.PaymentExtractor.ExtractionResult;
import in.pearlsociety.payment.ReconciliationService.EvaluationResult;
import in.pearlsociety.payment.ReconciliationService.ReconciliationBatchResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ReconciliationServiceTest {

    @Mock
    private JdbcTemplate jdbc;

    private ReconciliationService reconciliation;

    @BeforeEach
    void setUp() {
        reconciliation = new ReconciliationService(jdbc);
    }

    @Test
    void utrNormalizer_stripsSpacesDashesUnderscoresAndUppercases() {
        assertEquals("TXN12345678", UtrNormalizer.normalize(" txn 123-456_78 "));
        assertNull(UtrNormalizer.normalize("   "));
    }

    @Test
    void evaluate_extractionFailure_routesToPendingReview() {
        EvaluationResult res = reconciliation.evaluate(1L, 10L, ExtractionOutcome.failure("Gemini offline"));
        assertEquals("pending_review", res.status());
        assertEquals("EXTRACTION_FAILED", res.decisionCase());
    }

    @Test
    void evaluate_alreadyInLedger_returnsDuplicate() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        ExtractionResult ext = new ExtractionResult(
                new BigDecimal("3000.00"), "txn-12345678", today, null,
                "Pearl Society", "Rahul", "SUCCESS", Map.of("amount", 0.99, "utr", 0.98), List.of(), "{}");
        when(jdbc.queryForObject(contains("FROM ledger_entries"), eq(Integer.class), eq(1L), eq("TXN12345678")))
                .thenReturn(1);

        EvaluationResult res = reconciliation.evaluate(1L, 10L, ExtractionOutcome.ok(ext));
        assertEquals("duplicate", res.status());
        assertEquals("UTR_ALREADY_CREDITED", res.decisionCase());
    }

    @Test
    void evaluate_amountMismatch_routesToPendingReview() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        ExtractionResult ext = new ExtractionResult(
                new BigDecimal("2000.00"), "TXN12345678", today, null,
                "Pearl Society", "Rahul", "SUCCESS", Map.of("amount", 0.99, "utr", 0.98), List.of(), "{}");
        when(jdbc.queryForObject(contains("FROM ledger_entries"), eq(Integer.class), eq(1L), eq("TXN12345678")))
                .thenReturn(0);
        when(jdbc.queryForObject(contains("FROM payment_submissions"), eq(Integer.class), eq(1L), eq("TXN12345678"), eq(10L)))
                .thenReturn(0);
        when(jdbc.queryForList(contains("FROM bank_transactions"), eq(1L), eq("TXN12345678")))
                .thenReturn(List.of(Map.of(
                        "id", 5L, "amount", new BigDecimal("3000.00"),
                        "transaction_date", Date.valueOf(today), "is_consumed", false)));

        EvaluationResult res = reconciliation.evaluate(1L, 10L, ExtractionOutcome.ok(ext));
        assertEquals("pending_review", res.status());
        assertEquals("AMOUNT_MISMATCH", res.decisionCase());
    }

    @Test
    void evaluate_exactMatch_returnsMatchedNeverApproved() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        ExtractionResult ext = new ExtractionResult(
                new BigDecimal("3000.00"), "TXN12345678", today, null,
                "Pearl Society", "Rahul", "SUCCESS", Map.of("amount", 0.99, "utr", 0.98), List.of(), "{}");
        when(jdbc.queryForObject(contains("FROM ledger_entries"), eq(Integer.class), eq(1L), eq("TXN12345678")))
                .thenReturn(0);
        when(jdbc.queryForObject(contains("FROM payment_submissions"), eq(Integer.class), eq(1L), eq("TXN12345678"), eq(10L)))
                .thenReturn(0);
        when(jdbc.queryForList(contains("FROM bank_transactions"), eq(1L), eq("TXN12345678")))
                .thenReturn(List.of(Map.of(
                        "id", 5L, "amount", new BigDecimal("3000.00"),
                        "transaction_date", Date.valueOf(today), "is_consumed", false)));

        EvaluationResult res = reconciliation.evaluate(1L, 10L, ExtractionOutcome.ok(ext));
        assertEquals("matched", res.status());
        assertEquals("EXACT_MATCH", res.decisionCase());
        assertEquals(5L, res.matchedBankTxId());
    }

    @Test
    void evaluate_dateDiscrepancyExceedsFiveDays_routesToPendingReview() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        ExtractionResult ext = new ExtractionResult(
                new BigDecimal("3000.00"), "TXN12345678", today.minusDays(8), null,
                "Pearl Society", "Rahul", "SUCCESS", Map.of("amount", 0.99, "utr", 0.98), List.of(), "{}");
        when(jdbc.queryForObject(contains("FROM ledger_entries"), eq(Integer.class), eq(1L), eq("TXN12345678")))
                .thenReturn(0);
        when(jdbc.queryForObject(contains("FROM payment_submissions"), eq(Integer.class), eq(1L), eq("TXN12345678"), eq(10L)))
                .thenReturn(0);
        when(jdbc.queryForList(contains("FROM bank_transactions"), eq(1L), eq("TXN12345678")))
                .thenReturn(List.of(Map.of(
                        "id", 5L, "amount", new BigDecimal("3000.00"),
                        "transaction_date", Date.valueOf(today), "is_consumed", false)));

        EvaluationResult res = reconciliation.evaluate(1L, 10L, ExtractionOutcome.ok(ext));
        assertEquals("pending_review", res.status());
        assertEquals("DATE_DISCREPANCY", res.decisionCase());
        assertNull(res.matchedBankTxId());
    }

    @Test
    void reconcileSocietyAfterImport_multipleUsers_matchesOnlyExactUtrAndAmountAndRejectsFalseAiProposal() {
        GeminiMatchProposer proposer = mock(GeminiMatchProposer.class);
        when(proposer.isConfigured()).thenReturn(true);
        ReconciliationService svc = new ReconciliationService(jdbc, proposer);

        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        when(jdbc.queryForList(contains("FROM payment_submissions ps"), eq(1L)))
                .thenReturn(List.of(
                        Map.of("id", 10L, "extracted_amount", new BigDecimal("3000.00"),
                                "extracted_normalized_utr", "TXN11112222", "extracted_date", Date.valueOf(today),
                                "extracted_payer", "Resident A", "ai_confidence", "{}"),
                        Map.of("id", 11L, "extracted_amount", new BigDecimal("3000.00"),
                                "extracted_normalized_utr", "TXN99990000", "extracted_date", Date.valueOf(today),
                                "extracted_payer", "Resident B", "ai_confidence", "{}")));

        when(jdbc.queryForList(contains("FROM bank_transactions bt"), eq(1L)))
                .thenReturn(List.of(
                        Map.of("id", 50L, "import_id", 7L, "normalized_utr", "TXN11112222",
                                "amount", new BigDecimal("3000.00"), "transaction_date", Date.valueOf(today),
                                "payer_name", "Resident A", "is_consumed", false)));

        when(proposer.proposeMatches(anyList(), anyList())).thenReturn(new ProposalOutcome(
                true, "gemini-1.5-flash",
                List.of(
                        new ProposedPair(10L, 50L, 0.96, "Exact UTR and amount"),
                        new ProposedPair(11L, 50L, 0.90, "False match with different UTR")),
                List.of()));

        when(jdbc.queryForObject(contains("FROM ledger_entries"), eq(Integer.class), eq(1L), eq("TXN11112222")))
                .thenReturn(0);
        when(jdbc.queryForObject(contains("FROM payment_submissions"), eq(Integer.class), eq(1L), eq("TXN11112222"), eq(10L)))
                .thenReturn(0);
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class)))
                .thenAnswer(inv -> {
                    GeneratedKeyHolder kh = inv.getArgument(1);
                    kh.getKeyList().add(Map.of("GENERATED_KEY", 301L));
                    return 1;
                });
        when(jdbc.update(contains("UPDATE payment_submissions"), eq(50L), eq("TXN11112222"), eq(10L), eq(1L)))
                .thenReturn(1);

        ReconciliationBatchResult result = svc.reconcileSocietyAfterImport(1L, 7L);

        assertEquals(1, result.matchedCount());
        assertEquals(2, result.aiProposalsCount());
        assertEquals(1, result.aiProposalsRejectedCount());

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<CandidateSubmission>> subCaptor = org.mockito.ArgumentCaptor.forClass(List.class);
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<CandidateBankTx>> bankCaptor = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(proposer).proposeMatches(subCaptor.capture(), bankCaptor.capture());
        assertTrue(subCaptor.getValue().stream().allMatch(s -> s.payerName() == null));
        assertTrue(bankCaptor.getValue().stream().allMatch(b -> b.payerName() == null));

        verify(jdbc, times(1)).update(contains("INSERT INTO admin_approval_requests"), eq(1L), eq(10L), eq(50L), any());
        verify(jdbc, never()).update(contains("INSERT INTO admin_approval_requests"), eq(1L), eq(11L), any(), any());
        verify(jdbc, never()).update(contains("INSERT INTO ledger_entries"), any(Object[].class));
    }

    @Test
    void evaluate_boundaryTolerances_onePaisaAndFiveDaysPassWhileBeyondFails() {
        ReconciliationService service = new ReconciliationService(jdbc);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        when(jdbc.queryForObject(contains("FROM ledger_entries"), eq(Integer.class), eq(1L), eq("TXN12345678")))
                .thenReturn(0);
        when(jdbc.queryForObject(contains("FROM payment_submissions"), eq(Integer.class), eq(1L), eq("TXN12345678"), anyLong()))
                .thenReturn(0);
        when(jdbc.queryForList(contains("FROM bank_transactions"), eq(1L), eq("TXN12345678")))
                .thenReturn(List.of(Map.of(
                        "id", 5L,
                        "amount", new BigDecimal("3000.00"),
                        "transaction_date", Date.valueOf(today.minusDays(5)),
                        "is_consumed", false)));
        when(jdbc.queryForObject(contains("FROM admin_approval_requests"), eq(Integer.class), eq(1L), eq(5L)))
                .thenReturn(0);

        // Exactly 0.01 amount diff and 5 days date diff -> matched
        ExtractionResult withinBoundary = new ExtractionResult(
                new BigDecimal("3000.01"), "txn-12345678", today, null,
                "pearlsociety@hdfcbank", "Rahul", "SUCCESS",
                Map.of("amount", 0.95, "utr", 0.95), List.of(), "{}");
        EvaluationResult passRes = service.evaluate(1L, 10L, ExtractionOutcome.ok(withinBoundary));
        assertEquals("matched", passRes.status());
        assertEquals(5L, passRes.matchedBankTxId());

        // 0.02 amount diff -> pending_review (AMOUNT_MISMATCH)
        ExtractionResult beyondAmt = new ExtractionResult(
                new BigDecimal("3000.02"), "TXN12345678", today, null,
                "pearlsociety@hdfcbank", "Rahul", "SUCCESS",
                Map.of("amount", 0.95, "utr", 0.95), List.of(), "{}");
        EvaluationResult failAmt = service.evaluate(1L, 11L, ExtractionOutcome.ok(beyondAmt));
        assertEquals("pending_review", failAmt.status());
        assertEquals("AMOUNT_MISMATCH", failAmt.decisionCase());

        // 6 days date diff -> pending_review (DATE_DISCREPANCY)
        ExtractionResult beyondDate = new ExtractionResult(
                new BigDecimal("3000.00"), "TXN12345678", today.plusDays(1), null,
                "pearlsociety@hdfcbank", "Rahul", "SUCCESS",
                Map.of("amount", 0.95, "utr", 0.95), List.of(), "{}");
        EvaluationResult failDate = service.evaluate(1L, 12L, ExtractionOutcome.ok(beyondDate));
        assertEquals("pending_review", failDate.status());
        assertEquals("DATE_DISCREPANCY", failDate.decisionCase());
    }

    @Test
    void evaluate_multipleMatchingBankTransactions_routesToPendingReviewWithoutLedgerCredit() {
        ReconciliationService service = new ReconciliationService(jdbc);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        when(jdbc.queryForObject(contains("FROM ledger_entries"), eq(Integer.class), eq(1L), eq("TXN12345678")))
                .thenReturn(0);
        when(jdbc.queryForObject(contains("FROM payment_submissions"), eq(Integer.class), eq(1L), eq("TXN12345678"), eq(20L)))
                .thenReturn(0);
        when(jdbc.queryForList(contains("FROM bank_transactions"), eq(1L), eq("TXN12345678")))
                .thenReturn(List.of(
                        Map.of("id", 5L, "amount", new BigDecimal("3000.00"), "transaction_date", Date.valueOf(today), "is_consumed", false),
                        Map.of("id", 6L, "amount", new BigDecimal("3000.00"), "transaction_date", Date.valueOf(today), "is_consumed", false)));

        ExtractionResult ext = new ExtractionResult(
                new BigDecimal("3000.00"), "TXN12345678", today, null,
                null, null, null, Map.of("overall", 0.95), List.of(), null);

        EvaluationResult res = service.evaluate(1L, 20L, ExtractionOutcome.ok(ext));

        assertEquals("pending_review", res.status());
        assertEquals("MULTIPLE_BANK_MATCHES", res.decisionCase());
        assertNull(res.matchedBankTxId());
        verify(jdbc, never()).update(contains("INSERT INTO ledger_entries"), any(Object[].class));
        verify(jdbc, never()).update(contains("UPDATE invoices"), any(Object[].class));
        verify(jdbc, never()).update(contains("INSERT INTO admin_decisions"), any(Object[].class));
    }

    @Test
    void evaluate_unconfirmedBankTransaction_routesToPendingReview() {
        ReconciliationService service = new ReconciliationService(jdbc);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        when(jdbc.queryForObject(contains("FROM ledger_entries"), eq(Integer.class), eq(1L), eq("TXN12345678")))
                .thenReturn(0);
        when(jdbc.queryForObject(contains("FROM payment_submissions"), eq(Integer.class), eq(1L), eq("TXN12345678"), eq(21L)))
                .thenReturn(0);
        when(jdbc.queryForList(contains("FROM bank_transactions"), eq(1L), eq("TXN12345678")))
                .thenReturn(List.of(Map.of(
                        "id", 5L, "amount", new BigDecimal("3000.00"),
                        "transaction_date", Date.valueOf(today), "is_consumed", false, "is_confirmed", false)));

        ExtractionResult ext = new ExtractionResult(
                new BigDecimal("3000.00"), "TXN12345678", today, null,
                null, null, null, Map.of("overall", 0.95), List.of(), null);

        EvaluationResult res = service.evaluate(1L, 21L, ExtractionOutcome.ok(ext));

        assertEquals("pending_review", res.status());
        assertEquals("STATEMENT_UNCONFIRMED", res.decisionCase());
        assertNull(res.matchedBankTxId());
    }
}
