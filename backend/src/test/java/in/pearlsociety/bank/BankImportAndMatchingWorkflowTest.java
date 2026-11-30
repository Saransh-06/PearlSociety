package in.pearlsociety.bank;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.pearlsociety.auth.AuthException;
import in.pearlsociety.payment.ReconciliationService;
import in.pearlsociety.payment.ReconciliationService.ReconciliationBatchResult;
import in.pearlsociety.storage.ProofStorage;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BankImportAndMatchingWorkflowTest {

    @Mock
    private JdbcTemplate jdbc;
    @Mock
    private ProofStorage storage;
    @Mock
    private ReconciliationService reconciliationService;

    private BankImportService service;

    @BeforeEach
    void setUp() {
        service = new BankImportService(jdbc, storage, new BankStatementParser(), new ObjectMapper(), reconciliationService);
    }

    @Test
    void importStatement_duplicateFileHash_throwsConflictWithoutReimporting() {
        when(jdbc.queryForObject(contains("sm.role IN ('admin', 'treasurer')"), eq(Integer.class), eq(1L), eq(10L)))
                .thenReturn(1);
        when(jdbc.queryForObject(contains("FROM bank_statement_imports WHERE society_id = ? AND content_hash = ?"),
                eq(Integer.class), eq(10L), anyString()))
                .thenReturn(1);

        MockMultipartFile csv = new MockMultipartFile(
                "file", "stmt.csv", "text/csv", "Date,UTR,Credit\n2026-11-20,TXN12345678,3000.00\n".getBytes(StandardCharsets.UTF_8));

        AuthException ex = assertThrows(AuthException.class,
                () -> service.importStatement(1L, 10L, csv, "req-1", "127.0.0.1"));
        assertEquals(HttpStatus.CONFLICT, ex.status());
        assertEquals("DUPLICATE_IMPORT", ex.code());
        verifyNoInteractions(storage, reconciliationService);
    }

    @Test
    void importStatement_scannedUnreadablePdf_preservesImportRecordAndWarningsWithoutFabricatingTx() throws Exception {
        when(jdbc.queryForObject(contains("sm.role IN ('admin', 'treasurer')"), eq(Integer.class), eq(1L), eq(10L)))
                .thenReturn(1);
        when(jdbc.queryForObject(contains("FROM bank_statement_imports WHERE society_id = ? AND content_hash = ?"),
                eq(Integer.class), eq(10L), anyString()))
                .thenReturn(0);
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class)))
                .thenAnswer(inv -> {
                    GeneratedKeyHolder kh = inv.getArgument(1);
                    kh.getKeyList().add(Map.of("GENERATED_KEY", 77L));
                    return 1;
                });

        byte[] blankPdf;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(out);
            blankPdf = out.toByteArray();
        }
        MockMultipartFile pdf = new MockMultipartFile("file", "scanned.pdf", "application/pdf", blankPdf);

        Map<String, Object> result = service.importStatement(1L, 10L, pdf, "req-2", "127.0.0.1");

        assertEquals(77L, result.get("import_id"));
        assertEquals(0, result.get("transactions_imported"));
        assertEquals(true, result.get("unreadable_pdf"));
        assertEquals(true, result.get("manual_review_required"));
        assertEquals("completed_with_warnings", result.get("import_status"));
        assertFalse(((List<?>) result.get("warnings")).isEmpty());
        verify(storage).store(startsWith("bank-statements/10/"), any(), eq("application/pdf"));
        verify(storage, never()).deleteQuietly(anyString());
        verifyNoInteractions(reconciliationService);
    }

    @Test
    void importStatement_duplicateUtrInSociety_skipsDuplicateAndReconciles() {
        when(jdbc.queryForObject(contains("sm.role IN ('admin', 'treasurer')"), eq(Integer.class), eq(1L), eq(10L)))
                .thenReturn(1);
        when(jdbc.queryForObject(contains("FROM bank_statement_imports WHERE society_id = ? AND content_hash = ?"),
                eq(Integer.class), eq(10L), anyString()))
                .thenReturn(0);
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class)))
                .thenAnswer(inv -> {
                    GeneratedKeyHolder kh = inv.getArgument(1);
                    kh.getKeyList().add(Map.of("GENERATED_KEY", 88L));
                    return 1;
                });
        when(jdbc.queryForObject(contains("FROM bank_transactions WHERE society_id = ? AND normalized_utr = ?"),
                eq(Integer.class), eq(10L), eq("TXN12345678")))
                .thenReturn(1);
        when(reconciliationService.reconcileSocietyAfterImport(10L, 88L))
                .thenReturn(new ReconciliationBatchResult(0, 0, 0, List.of()));

        MockMultipartFile csv = new MockMultipartFile(
                "file", "stmt.csv", "text/csv", "Date,UTR,Credit\n2026-11-20,TXN12345678,3000.00\n".getBytes(StandardCharsets.UTF_8));

        Map<String, Object> result = service.importStatement(1L, 10L, csv, "req-3", "127.0.0.1");

        assertEquals(0, result.get("transactions_imported"));
        assertEquals(1, result.get("duplicates_skipped"));
        assertEquals("completed", result.get("import_status"));
    }

    @Test
    void importStatement_dbFailureBeforeCommit_rollsBackTxAndCleansUpStoredFile() {
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        TransactionStatus tx1 = new SimpleTransactionStatus();
        when(txManager.getTransaction(any())).thenReturn(tx1);
        BankImportService txService = new BankImportService(
                jdbc, storage, new BankStatementParser(), new ObjectMapper(), reconciliationService, txManager);

        when(jdbc.queryForObject(contains("sm.role IN ('admin', 'treasurer')"), eq(Integer.class), eq(1L), eq(10L)))
                .thenReturn(1);
        when(jdbc.queryForObject(contains("content_hash"), eq(Integer.class), eq(10L), anyString()))
                .thenReturn(0);
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class)))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("DB down"));

        MockMultipartFile csv = new MockMultipartFile(
                "file", "stmt.csv", "text/csv", "Date,UTR,Credit\n2026-11-20,TXN12345678,3000.00\n".getBytes(StandardCharsets.UTF_8));

        AuthException ex = assertThrows(AuthException.class,
                () -> txService.importStatement(1L, 10L, csv, "req-rb", "127.0.0.1"));
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, ex.status());
        assertEquals("IMPORT_FAILED", ex.code());
        verify(txManager).rollback(tx1);
        verify(storage).deleteQuietly(argThat(k -> k.startsWith("bank-statements/10/")));
    }
}
