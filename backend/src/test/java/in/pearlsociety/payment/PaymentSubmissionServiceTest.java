package in.pearlsociety.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.pearlsociety.ai.PaymentExtractor;
import in.pearlsociety.ai.PaymentExtractor.ExtractionOutcome;
import in.pearlsociety.auth.AuthException;
import in.pearlsociety.payment.PaymentDtos.ApproveSubmissionRequest;
import in.pearlsociety.payment.PaymentDtos.RejectSubmissionRequest;
import in.pearlsociety.payment.PaymentSubmissionService.UploadOutcome;
import in.pearlsociety.payment.ReconciliationService.EvaluationResult;
import in.pearlsociety.storage.ProofStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentSubmissionServiceTest {

    @Mock
    private JdbcTemplate jdbc;
    @Mock
    private ProofStorage storage;
    @Mock
    private PaymentExtractor extractor;
    @Mock
    private ReconciliationService reconciliation;

    private PaymentSubmissionService service;

    @BeforeEach
    void setUp() {
        service = new PaymentSubmissionService(jdbc, storage, extractor, reconciliation, new ObjectMapper());
    }

    @Test
    void uploadSubmission_idempotentRetry_returnsExistingWithoutStoring() {
        when(jdbc.query(contains("FROM society_memberships sm"), any(RowMapper.class), eq(42L), eq(1L)))
                .thenReturn(List.of(10L));
        when(jdbc.queryForList(contains("FROM flat_members fm"), eq(10L), eq(1L)))
                .thenReturn(List.of(Map.of("flat_id", 4L, "is_primary", true)));
        when(jdbc.queryForList(contains("idempotency_key = ?"), eq(1L), eq(42L), eq("idem-1")))
                .thenReturn(List.of(Map.of("id", 77L, "status", "matched")));

        MockMultipartFile file = new MockMultipartFile("file", "p.png", "image/png", new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        UploadOutcome outcome = service.uploadSubmission(42L, 1L, null, file, null, "idem-1", "req-1", "127.0.0.1");

        assertFalse(outcome.created());
        assertEquals(77L, outcome.body().get("id"));
        verifyNoInteractions(storage, extractor);
    }

    @Test
    void uploadSubmission_dbFailure_cleansUpStoredObject() {
        when(jdbc.query(contains("FROM society_memberships sm"), any(RowMapper.class), eq(42L), eq(1L)))
                .thenReturn(List.of(10L));
        when(jdbc.queryForList(contains("FROM flat_members fm"), eq(10L), eq(1L)))
                .thenReturn(List.of(Map.of("flat_id", 4L, "is_primary", true)));
        when(jdbc.queryForObject(contains("proof_content_hash = ?"), eq(Integer.class), eq(1L), anyString()))
                .thenReturn(0);
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class)))
                .thenThrow(new RuntimeException("DB error"));

        MockMultipartFile file = new MockMultipartFile("file", "p.png", "image/png", new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});

        assertThrows(RuntimeException.class,
                () -> service.uploadSubmission(42L, 1L, null, file, null, null, "req-2", "127.0.0.1"));
        verify(storage).store(startsWith("proofs/1/42/"), any(), eq("image/png"));
        verify(storage).deleteQuietly(startsWith("proofs/1/42/"));
    }

    @Test
    void loadProof_crossSocietyOrUnauthorized_throwsForbidden() {
        when(jdbc.queryForList(contains("FROM payment_submissions"), eq(99L), eq(1L)))
                .thenReturn(List.of(Map.of("id", 99L, "user_id", 42L, "proof_storage_key", "proofs/1/42/x.png", "proof_mime_type", "image/png")));
        when(jdbc.queryForObject(contains("sm.role IN ('admin', 'treasurer')"), eq(Integer.class), eq(88L), eq(1L)))
                .thenReturn(0);

        AuthException ex = assertThrows(AuthException.class,
                () -> service.loadProofForAuthorizedUser(88L, 1L, 99L));
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
    }

    @Test
    void approveSubmission_consumedBankTx_throwsConflictWithoutLedgerInsert() {
        when(jdbc.queryForObject(contains("sm.role IN ('admin', 'treasurer')"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM payment_submissions"), eq(15L), eq(1L)))
                .thenReturn(List.of(Map.of(
                        "id", 15L, "flat_id", 4L, "user_id", 42L,
                        "extracted_amount", new BigDecimal("3000.00"),
                        "extracted_normalized_utr", "TXN12345678",
                        "extracted_date", Date.valueOf("2026-11-18"),
                        "status", "matched", "matched_bank_tx_id", 5L)));
        when(jdbc.queryForList(contains("FROM bank_transactions"), eq(5L), eq(1L)))
                .thenReturn(List.of(Map.of(
                        "id", 5L, "normalized_utr", "TXN12345678",
                        "amount", new BigDecimal("3000.00"),
                        "transaction_date", Date.valueOf("2026-11-18"),
                        "is_consumed", true)));

        AuthException ex = assertThrows(AuthException.class,
                () -> service.approveSubmission(1L, 1L, 15L, new ApproveSubmissionRequest(5L, null), "req-3", "127.0.0.1"));
        assertEquals(HttpStatus.CONFLICT, ex.status());
        assertEquals("BANK_TX_CONSUMED", ex.code());
        verify(jdbc, never()).update(contains("INSERT INTO ledger_entries"), any(), any());
    }

    @Test
    void approveSubmission_partialAndOverpayment_allocatesOldestFirstAndRecordsAdvance() {
        when(jdbc.queryForObject(contains("sm.role IN ('admin', 'treasurer')"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM payment_submissions"), eq(15L), eq(1L)))
                .thenReturn(List.of(Map.of(
                        "id", 15L, "flat_id", 4L, "user_id", 42L,
                        "extracted_amount", new BigDecimal("5000.00"),
                        "extracted_normalized_utr", "TXN12345678",
                        "extracted_date", Date.valueOf("2026-11-18"),
                        "status", "matched", "matched_bank_tx_id", 5L)));
        when(jdbc.queryForList(contains("FROM bank_transactions"), eq(5L), eq(1L)))
                .thenReturn(List.of(Map.of(
                        "id", 5L, "normalized_utr", "TXN12345678",
                        "amount", new BigDecimal("5000.00"),
                        "transaction_date", Date.valueOf("2026-11-18"),
                        "is_consumed", false)));

        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class)))
                .thenAnswer(inv -> {
                    GeneratedKeyHolder kh = inv.getArgument(1);
                    kh.getKeyList().add(Map.of("GENERATED_KEY", 101L));
                    return 1;
                });

        when(jdbc.queryForList(contains("FROM invoices"), eq(1L), eq(4L)))
                .thenReturn(List.of(
                        Map.of("id", 10L, "billing_period", "2026-10", "total_amount", new BigDecimal("3000.00"),
                                "paid_amount", new BigDecimal("0.00"), "balance_amount", new BigDecimal("3000.00"), "status", "unpaid"),
                        Map.of("id", 11L, "billing_period", "2026-11", "total_amount", new BigDecimal("1500.00"),
                                "paid_amount", new BigDecimal("0.00"), "balance_amount", new BigDecimal("1500.00"), "status", "unpaid")));

        when(jdbc.update(contains("UPDATE bank_transactions"), eq(101L), eq(5L), eq(1L)))
                .thenReturn(1);

        Map<String, Object> res = service.approveSubmission(1L, 1L, 15L, new ApproveSubmissionRequest(5L, "Verified"), "req-4", "127.0.0.1");

        assertEquals("approved", res.get("status"));
        assertEquals(new BigDecimal("500.00"), res.get("advance_credit"));
        verify(jdbc).update(contains("INSERT INTO payment_allocations"), eq(1L), eq(101L), eq(10L), eq(new BigDecimal("3000.00")));
        verify(jdbc).update(contains("INSERT INTO payment_allocations"), eq(1L), eq(101L), eq(11L), eq(new BigDecimal("1500.00")));
        verify(jdbc).update(contains("INSERT INTO advance_credits"), eq(1L), eq(4L), eq(101L), eq(new BigDecimal("500.00")), eq(new BigDecimal("500.00")));
    }

    @Test
    void rejectSubmission_doesNotModifyLedgerOrInvoices() {
        when(jdbc.queryForObject(contains("sm.role IN ('admin', 'treasurer')"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM payment_submissions"), eq(15L), eq(1L)))
                .thenReturn(List.of(Map.of("id", 15L, "user_id", 42L, "status", "pending_review")));
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class)))
                .thenAnswer(inv -> {
                    GeneratedKeyHolder kh = inv.getArgument(1);
                    kh.getKeyList().add(Map.of("GENERATED_KEY", 201L));
                    return 1;
                });

        Map<String, Object> res = service.rejectSubmission(1L, 1L, 15L, new RejectSubmissionRequest("Wrong society receipt"), "req-5", "127.0.0.1");

        assertEquals("rejected", res.get("status"));
        verify(jdbc, never()).update(contains("UPDATE invoices"), any(), any(), any(), any(), any());
        verify(jdbc, never()).update(contains("UPDATE bank_transactions"), any(), any(), any());
    }

    @Test
    void approveSubmission_alreadyApproved_returnsIdempotentWithoutDoubleCredit() {
        when(jdbc.queryForObject(contains("sm.role IN ('admin', 'treasurer')"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM payment_submissions"), eq(15L), eq(1L)))
                .thenReturn(List.of(Map.of("id", 15L, "status", "approved")));
        when(jdbc.queryForList(contains("FROM ledger_entries WHERE submission_id"), eq(15L), eq(1L)))
                .thenReturn(List.of(Map.of("id", 101L, "amount_credited", new BigDecimal("3000.00"))));

        Map<String, Object> res = service.approveSubmission(1L, 1L, 15L, new ApproveSubmissionRequest(5L, null), "req-6", "127.0.0.1");

        assertEquals("approved", res.get("status"));
        verify(jdbc, never()).update(contains("UPDATE bank_transactions"), any(), any(), any());
        verify(jdbc, never()).update(contains("INSERT INTO payment_allocations"), any(), any(), any(), any());
    }

    @Test
    void listResidentSocietyLedger_whenDisabled_throwsForbidden() {
        when(jdbc.query(contains("FROM society_memberships sm"), any(RowMapper.class), eq(42L), eq(1L)))
                .thenReturn(List.of(10L));
        when(jdbc.queryForObject(contains("resident_society_ledger_enabled"), eq(Boolean.class), eq(1L)))
                .thenReturn(false);

        AuthException ex = assertThrows(AuthException.class,
                () -> service.listResidentSocietyLedger(42L, 1L, 1, 20));
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
        assertEquals("SOCIETY_LEDGER_DISABLED", ex.code());
    }

    @Test
    void listResidentSocietyLedger_whenEnabled_redactsPersonalAndAuditFields() {
        when(jdbc.query(contains("FROM society_memberships sm"), any(RowMapper.class), eq(42L), eq(1L)))
                .thenReturn(List.of(10L));
        when(jdbc.queryForObject(contains("resident_society_ledger_enabled"), eq(Boolean.class), eq(1L)))
                .thenReturn(true);
        when(jdbc.queryForList(contains("'settled' AS status"), eq(1L), eq(20), eq(0)))
                .thenReturn(List.of(Map.of(
                        "flat_unit", "A-402",
                        "payment_date", Date.valueOf("2026-11-18"),
                        "amount_credited", new BigDecimal("3000.00"),
                        "status", "settled",
                        "billing_periods", "2026-11")));
        when(jdbc.queryForObject(contains("SELECT COUNT(*) FROM ledger_entries WHERE society_id = ?"), eq(Integer.class), eq(1L)))
                .thenReturn(1);

        Map<String, Object> res = service.listResidentSocietyLedger(42L, 1L, 1, 20);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) res.get("items");
        assertEquals(1, items.size());
        Map<String, Object> row = items.getFirst();
        assertFalse(row.containsKey("normalized_utr"));
        assertFalse(row.containsKey("email"));
        assertFalse(row.containsKey("full_name"));
        assertFalse(row.containsKey("proof_storage_key"));
    }

    @Test
    void approveSubmission_concurrentBankTxConsumed_throwsConflictAndRollsBack() {
        when(jdbc.queryForObject(contains("sm.role IN ('admin', 'treasurer')"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM payment_submissions"), eq(15L), eq(1L)))
                .thenReturn(List.of(Map.of(
                        "id", 15L, "flat_id", 4L, "user_id", 42L,
                        "extracted_amount", new BigDecimal("3000.00"),
                        "extracted_normalized_utr", "TXN12345678",
                        "extracted_date", Date.valueOf("2026-11-18"),
                        "status", "matched", "matched_bank_tx_id", 5L)));
        when(jdbc.queryForList(contains("FROM bank_transactions"), eq(5L), eq(1L)))
                .thenReturn(List.of(Map.of(
                        "id", 5L, "normalized_utr", "TXN12345678",
                        "amount", new BigDecimal("3000.00"),
                        "transaction_date", Date.valueOf("2026-11-18"),
                        "is_consumed", false)));
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class)))
                .thenAnswer(inv -> {
                    GeneratedKeyHolder kh = inv.getArgument(1);
                    kh.getKeyList().add(Map.of("GENERATED_KEY", 101L));
                    return 1;
                });
        when(jdbc.update(contains("UPDATE bank_transactions"), eq(101L), eq(5L), eq(1L)))
                .thenReturn(0);

        AuthException ex = assertThrows(AuthException.class,
                () -> service.approveSubmission(1L, 1L, 15L, new ApproveSubmissionRequest(5L, "Verified"), "req-c", "127.0.0.1"));
        assertEquals(HttpStatus.CONFLICT, ex.status());
        assertEquals("BANK_TX_CONSUMED", ex.code());
    }

    @Test
    void approveApprovalRequest_otherSociety_throwsNotFound() {
        when(jdbc.queryForObject(contains("sm.role IN ('admin', 'treasurer')"), eq(Integer.class), eq(1L), eq(2L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM admin_approval_requests"), eq(99L), eq(2L)))
                .thenReturn(List.of());

        AuthException ex = assertThrows(AuthException.class,
                () -> service.approveApprovalRequest(1L, 2L, 99L, null, "req-x", "127.0.0.1"));
        assertEquals(HttpStatus.NOT_FOUND, ex.status());
        assertEquals("APPROVAL_REQUEST_NOT_FOUND", ex.code());
    }

    @Test
    void approveSubmission_crossSocietyBankTransaction_throwsNotFoundWithoutLedgerWrite() {
        when(jdbc.queryForObject(contains("sm.role IN ('admin', 'treasurer')"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM payment_submissions"), eq(15L), eq(1L)))
                .thenReturn(List.of(Map.of(
                        "id", 15L, "flat_id", 4L, "user_id", 42L,
                        "extracted_amount", new BigDecimal("3000.00"),
                        "extracted_normalized_utr", "TXN12345678",
                        "extracted_date", Date.valueOf("2026-11-18"),
                        "status", "pending_review")));
        // Bank transaction 999 belongs to society 2, so society 1 query returns empty
        when(jdbc.queryForList(contains("FROM bank_transactions"), eq(999L), eq(1L)))
                .thenReturn(List.of());

        AuthException ex = assertThrows(AuthException.class,
                () -> service.approveSubmission(1L, 1L, 15L, new ApproveSubmissionRequest(999L, "Cross society"), "req-iso", "127.0.0.1"));
        assertEquals(HttpStatus.NOT_FOUND, ex.status());
        assertEquals("BANK_TX_NOT_FOUND", ex.code());
        verify(jdbc, never()).update(any(PreparedStatementCreator.class), any(KeyHolder.class));
        verify(jdbc, never()).update(contains("UPDATE invoices"), any(Object[].class));
    }

    @Test
    void uploadSubmission_postExtractionDbFailure_rollsBackAndMarksFailed() {
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        TransactionStatus tx1 = new SimpleTransactionStatus();
        TransactionStatus tx2 = new SimpleTransactionStatus();
        TransactionStatus tx3 = new SimpleTransactionStatus();
        when(txManager.getTransaction(any())).thenReturn(tx1, tx2, tx3);

        PaymentSubmissionService txService = new PaymentSubmissionService(
                jdbc, storage, extractor, reconciliation, new ObjectMapper(), txManager);

        when(jdbc.query(contains("SELECT sm.id FROM society_memberships"), any(org.springframework.jdbc.core.RowMapper.class), eq(42L), eq(1L)))
                .thenReturn(List.of(10L));
        when(jdbc.queryForList(contains("FROM flat_members fm"), eq(10L), eq(1L)))
                .thenReturn(List.of(Map.of("flat_id", 4L, "is_primary", true)));
        when(jdbc.queryForObject(contains("proof_content_hash"), eq(Integer.class), eq(1L), anyString()))
                .thenReturn(0);
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class)))
                .thenAnswer(inv -> {
                    GeneratedKeyHolder kh = inv.getArgument(1);
                    kh.getKeyList().add(Map.of("GENERATED_KEY", 55L));
                    return 1;
                });
        when(extractor.extract(any(), eq("image/png"), isNull()))
                .thenReturn(PaymentExtractor.ExtractionOutcome.failure("Timeout"));
        when(reconciliation.evaluate(eq(1L), eq(55L), any()))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("Simulated DB failure mid-tx"));

        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2};
        MockMultipartFile file = new MockMultipartFile("file", "proof.png", "image/png", png);

        assertThrows(org.springframework.dao.DataAccessResourceFailureException.class,
                () -> txService.uploadSubmission(42L, 1L, null, file, null, null, "req-rb", "127.0.0.1"));

        verify(txManager).commit(tx1);
        verify(txManager).rollback(tx2);
        verify(txManager).commit(tx3);
        verify(jdbc).update(contains("SET status = 'failed'"), eq(55L), eq(1L));
    }

    @Test
    void approveSubmission_concurrentThreadsSameBankTx_onlyOneSucceeds() throws Exception {
        when(jdbc.queryForObject(contains("sm.role IN ('admin', 'treasurer')"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM payment_submissions"), anyLong(), eq(1L)))
                .thenAnswer(inv -> List.of(Map.of(
                        "id", inv.getArgument(1), "flat_id", 4L, "user_id", 42L,
                        "extracted_amount", new BigDecimal("3000.00"),
                        "extracted_normalized_utr", "TXN12345678",
                        "extracted_date", Date.valueOf("2026-11-18"),
                        "status", "matched", "matched_bank_tx_id", 5L)));
        when(jdbc.queryForList(contains("FROM bank_transactions"), eq(5L), eq(1L)))
                .thenReturn(List.of(Map.of(
                        "id", 5L, "normalized_utr", "TXN12345678",
                        "amount", new BigDecimal("3000.00"),
                        "transaction_date", Date.valueOf("2026-11-18"),
                        "is_consumed", false)));
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class)))
                .thenAnswer(inv -> {
                    GeneratedKeyHolder kh = inv.getArgument(1);
                    kh.getKeyList().add(Map.of("GENERATED_KEY", 200L));
                    return 1;
                });

        AtomicBoolean consumed = new AtomicBoolean(false);
        when(jdbc.update(contains("UPDATE bank_transactions"), eq(200L), eq(5L), eq(1L)))
                .thenAnswer(inv -> consumed.compareAndSet(false, true) ? 1 : 0);
        when(jdbc.queryForList(contains("FROM invoices"), eq(1L), eq(4L)))
                .thenReturn(List.of());

        CountDownLatch startGate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> f1 = pool.submit(() -> {
                startGate.await(5, TimeUnit.SECONDS);
                try {
                    service.approveSubmission(1L, 1L, 15L, new ApproveSubmissionRequest(5L, "OK"), "r1", "127.0.0.1");
                    return "OK";
                } catch (AuthException e) {
                    return e.code();
                }
            });
            Future<String> f2 = pool.submit(() -> {
                startGate.await(5, TimeUnit.SECONDS);
                try {
                    service.approveSubmission(1L, 1L, 16L, new ApproveSubmissionRequest(5L, "OK"), "r2", "127.0.0.1");
                    return "OK";
                } catch (AuthException e) {
                    return e.code();
                }
            });

            startGate.countDown();
            List<String> outcomes = List.of(f1.get(5, TimeUnit.SECONDS), f2.get(5, TimeUnit.SECONDS));
            assertTrue(outcomes.contains("OK"));
            assertTrue(outcomes.contains("BANK_TX_CONSUMED"));
        } finally {
            pool.shutdownNow();
        }
    }
}
