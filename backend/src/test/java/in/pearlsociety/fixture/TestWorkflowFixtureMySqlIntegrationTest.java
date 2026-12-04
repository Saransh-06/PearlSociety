package in.pearlsociety.fixture;

import in.pearlsociety.auth.AuthException;
import in.pearlsociety.bank.BankImportService;
import in.pearlsociety.fixture.TestWorkflowFixtureService.FixtureSummary;
import in.pearlsociety.payment.PaymentDtos.ApproveSubmissionRequest;
import in.pearlsociety.payment.PaymentSubmissionService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * End-to-end verification of {@link TestWorkflowFixtureService} and the full bank-import,
 * candidate-completion, circular-proof gating, UTR matching, and atomic settlement workflow
 * against a disposable MySQL database with Flyway migrations V000-V014.
 */
@SpringBootTest
@ActiveProfiles("test")
class TestWorkflowFixtureMySqlIntegrationTest {

    private static final String DISPOSABLE_DB = "pearl_fixture_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    private static String localAdminUrl;
    private static String localUser;
    private static String localPass;
    private static boolean dbReady = false;
    private static Path tempProofDir;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) throws Exception {
        tempProofDir = Files.createTempDirectory("pearl-fixture-proofs-");
        String jwtSecret = Base64.getEncoder().encodeToString("pearl-fixture-test-jwt-secret-32b!".getBytes(StandardCharsets.UTF_8));
        String host = System.getenv().getOrDefault("TEST_MYSQL_HOST", "localhost");
        String port = System.getenv().getOrDefault("TEST_MYSQL_PORT", "3306");
        localUser = System.getenv().getOrDefault("TEST_MYSQL_USER", "root");
        localPass = System.getenv().getOrDefault("TEST_MYSQL_PASSWORD", "");
        localAdminUrl = "jdbc:mysql://" + host + ":" + port + "/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";

        try (Connection conn = DriverManager.getConnection(localAdminUrl, localUser, localPass);
             Statement st = conn.createStatement()) {
            st.execute("CREATE DATABASE `" + DISPOSABLE_DB + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
            dbReady = true;
        } catch (Exception ignored) {
            dbReady = false;
        }

        registry.add("spring.datasource.url", () -> "jdbc:mysql://" + host + ":" + port + "/" + DISPOSABLE_DB
                + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC");
        registry.add("spring.datasource.username", () -> localUser);
        registry.add("spring.datasource.password", () -> localPass);
        registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("pearl.auth.jwt-secret", () -> jwtSecret);
        registry.add("pearl.auth.otp-pepper", () -> "pearl-fixture-test-otp-pepper-32chars");
        registry.add("pearl.auth.email-from", () -> "noreply@fixture.pearlsociety.test");
        registry.add("pearl.storage.provider", () -> "local");
        registry.add("pearl.storage.local-root", () -> tempProofDir.toAbsolutePath().toString());
        registry.add("pearl.ai.gemini-extraction-enabled", () -> "false");
        registry.add("pearl.fixture.enabled", () -> "false");
    }

    @AfterAll
    static void tearDownDisposableDb() throws Exception {
        if (dbReady && localAdminUrl != null) {
            try (Connection conn = DriverManager.getConnection(localAdminUrl, localUser, localPass);
                 Statement st = conn.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS `" + DISPOSABLE_DB + "`");
            }
        }
        if (tempProofDir != null && Files.exists(tempProofDir)) {
            Files.walk(tempProofDir)
                    .sorted((a, b) -> b.compareTo(a))
                    .forEach(p -> {
                        try { Files.deleteIfExists(p); } catch (Exception ignored) {}
                    });
        }
    }

    @Autowired
    private TestWorkflowFixtureService fixtureService;

    @Autowired
    private BankImportService bankImportService;

    @Autowired
    private PaymentSubmissionService paymentSubmissionService;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void fixtureIdempotencyCleanupAndFullSettlementWorkflow() {
        Assumptions.assumeTrue(dbReady, "Local MySQL not available for disposable fixture integration test");

        // 1. Blank password rejected
        assertThrows(IllegalStateException.class, () -> fixtureService.seedFixture("  "));

        // 2. Seed twice -> idempotent
        String testPass = "FixturePass#2026!" + UUID.randomUUID().toString().substring(0, 6);
        FixtureSummary first = fixtureService.seedFixture(testPass);
        assertFalse(first.alreadySeeded());

        FixtureSummary second = fixtureService.seedFixture(testPass);
        assertTrue(second.alreadySeeded());
        assertEquals(first.societyId(), second.societyId());
        assertEquals(first.matchableSubmissionId(), second.matchableSubmissionId());

        // 3. Cleanup & re-seed cleanly
        fixtureService.cleanupFixture();
        Integer socAfterCleanup = jdbc.queryForObject(
                "SELECT COUNT(*) FROM societies WHERE slug = ?",
                Integer.class, TestWorkflowFixtureService.FIXTURE_SOCIETY_SLUG);
        assertEquals(0, socAfterCleanup);

        FixtureSummary summary = fixtureService.seedFixture(testPass);
        long societyId = summary.societyId();
        long adminId = summary.adminUserId();

        // 4. Staged batch cannot confirm while incomplete row is present
        AuthException incompleteEx = assertThrows(AuthException.class, () ->
                bankImportService.confirmImport(adminId, societyId, summary.stagedReceiptImportId(),
                        false, false, "req-f1", "127.0.0.1"));
        assertEquals("INCOMPLETE_ROWS", incompleteEx.code());

        // Remove the incomplete row, complete the missing date on the receipt row
        Long incompleteTxId = jdbc.queryForObject("""
                SELECT id FROM bank_transactions
                WHERE society_id = ? AND import_id = ? AND normalized_utr IS NULL
                """, Long.class, societyId, summary.stagedReceiptImportId());
        assertNotNull(incompleteTxId);
        bankImportService.deleteUnconfirmedBankTransaction(adminId, societyId, incompleteTxId, "req-f2", "127.0.0.1");

        Long receiptTxId = jdbc.queryForObject("""
                SELECT id FROM bank_transactions
                WHERE society_id = ? AND import_id = ? AND normalized_utr = ?
                """, Long.class, societyId, summary.stagedReceiptImportId(), TestWorkflowFixtureService.UTR_MATCHABLE);
        assertNotNull(receiptTxId);
        bankImportService.updateBankTransaction(adminId, societyId, receiptTxId,
                TestWorkflowFixtureService.UTR_MATCHABLE, new BigDecimal("2500.00"), LocalDate.of(2026, 12, 1),
                "Fixture Resident", "req-f3", "127.0.0.1");

        // 5. Standalone receipt batch requires explicit receipt confirmation
        AuthException receiptAckEx = assertThrows(AuthException.class, () ->
                bankImportService.confirmImport(adminId, societyId, summary.stagedReceiptImportId(),
                        false, false, "req-f4", "127.0.0.1"));
        assertEquals("RECEIPT_CONFIRMATION_REQUIRED", receiptAckEx.code());

        // Circular-proof batch requires explicit circular acknowledgment
        AuthException circularAckEx = assertThrows(AuthException.class, () ->
                bankImportService.confirmImport(adminId, societyId, summary.circularImportId(),
                        true, false, "req-f5", "127.0.0.1"));
        assertEquals("CIRCULAR_EVIDENCE_CONFIRMATION_REQUIRED", circularAckEx.code());

        // Confirm staged receipt batch -> matches matchableSubmissionId without crediting ledger
        Map<String, Object> confirmRes = bankImportService.confirmImport(
                adminId, societyId, summary.stagedReceiptImportId(), true, false, "req-f6", "127.0.0.1");
        assertEquals(true, confirmRes.get("confirmed"));
        assertEquals(1, confirmRes.get("newly_matched_submissions"));

        Integer ledgerCountBeforeApproval = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger_entries WHERE society_id = ?", Integer.class, societyId);
        assertEquals(1, ledgerCountBeforeApproval); // only the prior reference settled row

        String matchedStatus = jdbc.queryForObject(
                "SELECT status FROM payment_submissions WHERE id = ?",
                String.class, summary.matchableSubmissionId());
        assertEquals("matched", matchedStatus);

        // 6. Explicit admin approval settles ledger & invoice exactly once
        Map<String, Object> approved = paymentSubmissionService.approveSubmission(
                adminId, societyId, summary.matchableSubmissionId(),
                new ApproveSubmissionRequest(receiptTxId, null, null, null, null),
                "req-f7", "127.0.0.1");
        assertEquals("approved", approved.get("status"));

        Integer ledgerCountAfterApproval = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger_entries WHERE society_id = ? AND normalized_utr = ?",
                Integer.class, societyId, TestWorkflowFixtureService.UTR_MATCHABLE);
        assertEquals(1, ledgerCountAfterApproval);

        String invoiceStatus = jdbc.queryForObject(
                "SELECT status FROM invoices WHERE id = ?", String.class, summary.invoiceId());
        assertEquals("paid", invoiceStatus);

        // 7. Retry approval on same submission is idempotent -> still 1 ledger entry
        Map<String, Object> retried = paymentSubmissionService.approveSubmission(
                adminId, societyId, summary.matchableSubmissionId(),
                new ApproveSubmissionRequest(receiptTxId, null, null, null, null),
                "req-f8", "127.0.0.1");
        assertEquals("approved", retried.get("status"));
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger_entries WHERE society_id = ? AND normalized_utr = ?",
                Integer.class, societyId, TestWorkflowFixtureService.UTR_MATCHABLE));

        // 8. Attempting to approve unmatched submission against already-consumed bank tx fails with 409
        Long unmatchedSubId = jdbc.queryForObject("""
                SELECT id FROM payment_submissions
                WHERE society_id = ? AND extracted_normalized_utr = ?
                """, Long.class, societyId, TestWorkflowFixtureService.UTR_UNMATCHED);
        AuthException consumedEx = assertThrows(AuthException.class, () ->
                paymentSubmissionService.approveSubmission(
                        adminId, societyId, unmatchedSubId,
                        new ApproveSubmissionRequest(receiptTxId, null, null, null, null),
                        "req-f9", "127.0.0.1"));
        assertEquals(HttpStatus.CONFLICT, consumedEx.status());
        assertEquals("BANK_TX_CONSUMED", consumedEx.code());

        // Cleanup at end
        fixtureService.cleanupFixture();
    }
}
