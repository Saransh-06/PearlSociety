package in.pearlsociety.e2e;

import in.pearlsociety.ai.GeminiMatchProposer;
import in.pearlsociety.ai.GeminiMatchProposer.ProposalOutcome;
import in.pearlsociety.ai.GeminiMatchProposer.ProposedPair;
import in.pearlsociety.ai.PaymentExtractor;
import in.pearlsociety.ai.PaymentExtractor.ExtractionOutcome;
import in.pearlsociety.ai.PaymentExtractor.ExtractionResult;
import in.pearlsociety.auth.AuthDtos.AdminLoginRequest;
import in.pearlsociety.auth.AuthDtos.OtpRequest;
import in.pearlsociety.auth.AuthDtos.ResidentSignupRequest;
import in.pearlsociety.auth.AuthDtos.VerifyOtpRequest;
import in.pearlsociety.auth.AuthException;
import in.pearlsociety.auth.AuthService;
import in.pearlsociety.bank.BankImportService;
import in.pearlsociety.invoice.InvoiceDtos.GenerateInvoicesRequest;
import in.pearlsociety.invoice.InvoiceService;
import in.pearlsociety.payment.PaymentDtos.ApproveSubmissionRequest;
import in.pearlsociety.payment.PaymentDtos.RejectSubmissionRequest;
import in.pearlsociety.payment.PaymentSubmissionService;
import in.pearlsociety.payment.PaymentSubmissionService.UploadOutcome;
import in.pearlsociety.society.MembershipService;
import in.pearlsociety.society.SocietyStructureService;
import in.pearlsociety.society.SocietyStructureService.CreateBuildingRequest;
import in.pearlsociety.society.SocietyStructureService.CreateFlatRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.MySQLContainer;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

/**
 * Full end-to-end backend & Flyway MySQL integration test against a uniquely named
 * disposable MySQL database (Testcontainers mysql:8.0 when Docker is available, or
 * a disposable local MySQL schema created and dropped solely for this test run).
 * <p>
 * External services (SMTP via {@link JavaMailSender}, Gemini via {@link PaymentExtractor}
 * and {@link GeminiMatchProposer}) are mocked deterministically; all MySQL, Flyway,
 * Spring transaction, locking, and local storage behaviors run for real.
 */
@SpringBootTest
class EndToEndMySqlIntegrationTest {

    private static final String DISPOSABLE_DB = "pearl_e2e_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    private static final Pattern OTP_PATTERN = Pattern.compile("\\b(\\d{6})\\b");

    private static MySQLContainer<?> container;
    private static String localAdminUrl;
    private static String localUser;
    private static String localPass;
    private static boolean dbReady = false;
    private static Path tempProofDir;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) throws Exception {
        tempProofDir = Files.createTempDirectory("pearl-e2e-proofs-");
        String jwtSecret = Base64.getEncoder().encodeToString("pearl-e2e-test-jwt-secret-32-bytes!".getBytes(StandardCharsets.UTF_8));

        if (isDockerAvailable()) {
            container = new MySQLContainer<>("mysql:8.0")
                    .withDatabaseName(DISPOSABLE_DB)
                    .withUsername("pearl_test")
                    .withPassword("pearl_test_pass");
            container.start();
            dbReady = true;
            registry.add("spring.datasource.url", () -> container.getJdbcUrl() + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC");
            registry.add("spring.datasource.username", container::getUsername);
            registry.add("spring.datasource.password", container::getPassword);
        } else {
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
        }

        registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("pearl.auth.jwt-secret", () -> jwtSecret);
        registry.add("pearl.auth.otp-pepper", () -> "pearl-e2e-test-otp-pepper-32-chars-min");
        registry.add("pearl.auth.email-from", () -> "noreply@e2e.pearlsociety.test");
        registry.add("pearl.storage.provider", () -> "local");
        registry.add("pearl.storage.local-root", () -> tempProofDir.toAbsolutePath().toString());
        registry.add("management.health.mail.enabled", () -> "false");
    }

    @AfterAll
    static void cleanupDisposableResources() {
        if (container != null) {
            container.stop();
        } else if (dbReady && localAdminUrl != null) {
            try (Connection conn = DriverManager.getConnection(localAdminUrl, localUser, localPass);
                 Statement st = conn.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS `" + DISPOSABLE_DB + "`");
            } catch (Exception ignored) {
            }
        }
        if (tempProofDir != null) {
            try (var walk = Files.walk(tempProofDir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    try { Files.deleteIfExists(p); } catch (Exception ignored) {}
                });
            } catch (Exception ignored) {
            }
        }
    }

    private static boolean isDockerAvailable() {
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable t) {
            return false;
        }
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private AuthService authService;
    @Autowired private SocietyStructureService structureService;
    @Autowired private MembershipService membershipService;
    @Autowired private InvoiceService invoiceService;
    @Autowired private BankImportService bankImportService;
    @Autowired private PaymentSubmissionService paymentService;

    @MockBean private JavaMailSender mailSender;
    @MockBean private PaymentExtractor paymentExtractor;
    @MockBean private GeminiMatchProposer matchProposer;

    @Test
    void fullEndToEndWorkflow_flywayAuthReconciliationApprovalIsolationAndRace() throws Exception {
        Assumptions.assumeTrue(dbReady, "Neither Docker nor disposable local MySQL is available");

        // 1. Verify Flyway V000-V009 applied cleanly and inspect MySQL version
        String mysqlVersion = jdbc.queryForObject("SELECT VERSION()", String.class);
        assertNotNull(mysqlVersion);
        List<Map<String, Object>> migrations = jdbc.queryForList(
                "SELECT version, success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank ASC");
        assertTrue(migrations.size() >= 10, "Expected V000 through V009 applied, found " + migrations.size());
        assertTrue(migrations.stream().allMatch(m -> Boolean.TRUE.equals(m.get("success")) || Integer.valueOf(1).equals(m.get("success"))));

        // Capture OTPs dispatched via mocked JavaMailSender
        AtomicReference<String> lastOtp = new AtomicReference<>();
        doAnswer(inv -> {
            SimpleMailMessage msg = inv.getArgument(0);
            Matcher m = OTP_PATTERN.matcher(msg.getText() == null ? "" : msg.getText());
            if (m.find()) {
                lastOtp.set(m.group(1));
            }
            return null;
        }).when(mailSender).send(any(SimpleMailMessage.class));

        // 2. Provision Society A & Society B, admin user (Argon2id + admin_credentials), buildings & flats
        long societyA = insertSociety("Pearl Society A", "pearl-e2e-a");
        long societyB = insertSociety("Pearl Society B", "pearl-e2e-b");
        long adminId = insertProvisionedAdmin(societyA, "admin.e2e@example.com", "AdminPass#2026!");
        long adminBId = insertProvisionedAdmin(societyB, "adminb.e2e@example.com", "AdminPassB#2026!");

        // Verify Admin 2-step login (password -> admin_login OTP)
        Map<String, Object> adminLoginRes = authService.adminLogin(
                new AdminLoginRequest(societyA, "admin.e2e@example.com", "AdminPass#2026!"), "127.0.0.1");
        assertEquals("admin_login", adminLoginRes.get("purpose"));
        assertNotNull(lastOtp.get());
        AuthService.VerifyResult adminVerify = authService.verifyOtp(
                new VerifyOtpRequest("admin.e2e@example.com", lastOtp.get(), "admin_login", societyA));
        assertTrue(adminVerify.success());

        Map<String, Object> bldgA = structureService.createBuilding(adminId, societyA, new CreateBuildingRequest("Wing A"), "r1", "127.0.0.1");
        long bldgAId = ((Number) bldgA.get("id")).longValue();
        Map<String, Object> flatA101 = structureService.createFlat(adminId, societyA,
                new CreateFlatRequest(bldgAId, "A-101", (short) 1, new BigDecimal("1100.00"), new BigDecimal("3000.00")), "r2", "127.0.0.1");
        long flatAId = ((Number) flatA101.get("id")).longValue();

        Map<String, Object> flatB101 = structureService.createFlat(adminBId, societyB,
                new CreateFlatRequest(null, "B-101", (short) 1, new BigDecimal("1000.00"), new BigDecimal("2500.00")), "r3", "127.0.0.1");
        long flatBId = ((Number) flatB101.get("id")).longValue();

        // 3. Resident signup OTP persistence, verification, membership approval, and later login
        authService.residentSignup(new ResidentSignupRequest(
                "E2E Resident", "resident.e2e@example.com", "+919999900001", societyA, bldgAId, flatAId), "127.0.0.1");
        String signupOtp = lastOtp.get();
        assertNotNull(signupOtp);

        AuthService.VerifyResult signupVerify = authService.verifyOtp(
                new VerifyOtpRequest("resident.e2e@example.com", signupOtp, "signup_verification"));
        assertTrue(signupVerify.success());
        long residentId = signupVerify.session().userId();

        List<Map<String, Object>> pendingReqs = membershipService.pendingRequests(adminId, societyA);
        assertEquals(1, pendingReqs.size());
        long membershipId = ((Number) pendingReqs.getFirst().get("membership_id")).longValue();
        membershipService.approveJoin(adminId, societyA, membershipId, "r4", "127.0.0.1");

        // Clear cooldown for test and verify later resident OTP login + refresh rotation
        jdbc.update("DELETE FROM email_otp_limits");
        authService.requestOtp("resident.e2e@example.com", "login", "127.0.0.1");
        AuthService.VerifyResult loginVerify = authService.verifyOtp(
                new VerifyOtpRequest("resident.e2e@example.com", lastOtp.get(), "login"));
        assertTrue(loginVerify.success());
        AuthService.SessionResult rotated = authService.refresh(loginVerify.session().refreshCookie());
        assertNotNull(rotated);

        // 4. Create monthly invoice (2026-11: ₹3000.00) and submit 2 proofs before bank import
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        invoiceService.generateMonthlyInvoices(adminId, societyA,
                new GenerateInvoicesRequest("2026-11", today.plusDays(10), "Nov 2026 Maintenance", null), "r5", "127.0.0.1");

        when(paymentExtractor.isConfigured()).thenReturn(true);
        when(paymentExtractor.modelName()).thenReturn("gemini-1.5-flash");

        byte[] png1 = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 1, 1};
        byte[] png2 = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 2, 2, 2};
        when(paymentExtractor.extract(any(), any(), any()))
                .thenReturn(ExtractionOutcome.ok(new ExtractionResult(
                        new BigDecimal("3000.00"), "TXN-E2E-1001", today, null,
                        "pearlsociety@hdfc", "E2E Resident", "SUCCESS",
                        Map.of("amount", 0.98, "utr", 0.97), List.of(), "{}")))
                .thenReturn(ExtractionOutcome.ok(new ExtractionResult(
                        new BigDecimal("3000.00"), "TXN-E2E-2002", today, null,
                        "pearlsociety@hdfc", "E2E Resident", "SUCCESS",
                        Map.of("amount", 0.96, "utr", 0.95), List.of(), "{}")));

        UploadOutcome up1 = paymentService.uploadSubmission(residentId, societyA, flatAId,
                new MockMultipartFile("file", "p1.png", "image/png", png1), null, "idem-e2e-1", "r6", "127.0.0.1");
        UploadOutcome up2 = paymentService.uploadSubmission(residentId, societyA, flatAId,
                new MockMultipartFile("file", "p2.png", "image/png", png2), null, "idem-e2e-2", "r7", "127.0.0.1");
        long sub1Id = ((Number) up1.body().get("submission_id")).longValue();
        long sub2Id = ((Number) up2.body().get("submission_id")).longValue();
        assertEquals("pending_review", up1.body().get("status"));
        assertEquals("pending_review", up2.body().get("status"));

        // 5. Verify no ledger/invoice mutation before approval
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE society_id = ?", Integer.class, societyA));
        assertEquals(new BigDecimal("3000.00"),
                jdbc.queryForObject("SELECT balance_amount FROM invoices WHERE society_id = ? AND flat_id = ?", BigDecimal.class, societyA, flatAId));

        // Import bank CSV + run GeminiMatchProposer (including 1 valid, 1 UTR mismatch, 1 hallucinated ID)
        when(matchProposer.isConfigured()).thenReturn(true);
        when(matchProposer.proposeMatches(anyList(), anyList())).thenAnswer(inv -> {
            List<GeminiMatchProposer.CandidateBankTx> banks = inv.getArgument(1);
            long bankTx1Id = banks.stream().filter(b -> "TXNE2E1001".equals(b.normalizedUtr())).findFirst().orElseThrow().bankTransactionId();
            return new ProposalOutcome(true, "gemini-1.5-flash", List.of(
                    new ProposedPair(sub1Id, bankTx1Id, 0.97, "Exact match"),
                    new ProposedPair(sub2Id, bankTx1Id, 0.91, "Mismatched UTR proposal"),
                    new ProposedPair(999999L, bankTx1Id, 0.99, "Hallucinated ID")), List.of());
        });

        String csv = "Date,UTR,Credit,Narration\n"
                + today + ",TXN-E2E-1001,3000.00,UPI/E2E/1001\n"
                + today + ",TXN-E2E-2002,3000.00,UPI/E2E/2002\n"
                + today + ",TXN-E2E-3003,1500.00,UPI/E2E/3003\n";
        Map<String, Object> importRes = bankImportService.importStatement(adminId, societyA,
                new MockMultipartFile("file", "stmt.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)), "r8", "127.0.0.1");
        long importId = ((Number) importRes.get("import_id")).longValue();
        assertEquals(3, importRes.get("transactions_imported"));
        assertEquals(0, importRes.get("newly_matched_submissions"));

        Map<String, Object> confirmRes = bankImportService.confirmImport(adminId, societyA, importId, "r8c", "127.0.0.1");
        assertEquals(2, confirmRes.get("newly_matched_submissions"));

        // Verify still no ledger/invoice mutation after match!
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE society_id = ?", Integer.class, societyA));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> approvalQueue = (List<Map<String, Object>>) paymentService
                .listApprovalRequests(adminId, societyA, "pending", 1, 20).get("items");
        assertEquals(2, approvalQueue.size());
        long req1Id = approvalQueue.stream()
                .filter(r -> ((Number) r.get("submission_id")).longValue() == sub1Id)
                .map(r -> ((Number) r.get("request_id")).longValue()).findFirst().orElseThrow();
        long req2Id = approvalQueue.stream()
                .filter(r -> ((Number) r.get("submission_id")).longValue() == sub2Id)
                .map(r -> ((Number) r.get("request_id")).longValue()).findFirst().orElseThrow();

        // 6. Approve request 1 -> verify bank_tx consumed, ledger, allocation, invoice paid, audit, notification
        Map<String, Object> approveRes = paymentService.approveApprovalRequest(
                adminId, societyA, req1Id, new ApproveSubmissionRequest(null, "Verified Nov"), "r9", "127.0.0.1");
        assertEquals("approved", approveRes.get("status"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE society_id = ?", Integer.class, societyA));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM payment_allocations WHERE society_id = ?", Integer.class, societyA));
        assertEquals("paid", jdbc.queryForObject("SELECT status FROM invoices WHERE society_id = ? AND flat_id = ?", String.class, societyA, flatAId));
        assertEquals(new BigDecimal("0.00"),
                jdbc.queryForObject("SELECT balance_amount FROM invoices WHERE society_id = ? AND flat_id = ?", BigDecimal.class, societyA, flatAId));
        assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE user_id = ? AND notification_type = 'submission_approved'", Integer.class, residentId) >= 1);

        // 7. Reject request 2 -> verify no financial state changes
        paymentService.rejectApprovalRequest(adminId, societyA, req2Id, new RejectSubmissionRequest("Duplicate claim"), "r10", "127.0.0.1");
        assertEquals("rejected", jdbc.queryForObject("SELECT status FROM payment_submissions WHERE id = ?", String.class, sub2Id));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE society_id = ?", Integer.class, societyA));
        assertEquals(Boolean.FALSE, jdbc.queryForObject(
                "SELECT is_consumed FROM bank_transactions WHERE society_id = ? AND normalized_utr = 'TXNE2E2002'", Boolean.class, societyA));

        // 8. Idempotency checks: upload retry, duplicate bank import, retry-reconcile, re-approve
        UploadOutcome idemRetry = paymentService.uploadSubmission(residentId, societyA, flatAId,
                new MockMultipartFile("file", "p1.png", "image/png", png1), null, "idem-e2e-1", "r11", "127.0.0.1");
        assertFalse(idemRetry.created());
        AuthException dupImport = assertThrows(AuthException.class, () -> bankImportService.importStatement(adminId, societyA,
                new MockMultipartFile("file", "stmt.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)), "r12", "127.0.0.1"));
        assertEquals(HttpStatus.CONFLICT, dupImport.status());
        Map<String, Object> retryReconcile = bankImportService.retryImportReconciliation(adminId, societyA, importId, "r13", "127.0.0.1");
        assertEquals(0, retryReconcile.get("newly_matched_submissions"));
        Map<String, Object> reApprove = paymentService.approveApprovalRequest(adminId, societyA, req1Id, null, "r14", "127.0.0.1");
        assertEquals("approved", reApprove.get("status"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE society_id = ?", Integer.class, societyA));

        // 9. Cross-society isolation checks
        assertThrows(AuthException.class, () -> paymentService.listApprovalRequests(adminId, societyB, "pending", 1, 20));
        assertThrows(AuthException.class, () -> invoiceService.getResidentDashboard(residentId, societyB));
        assertThrows(AuthException.class, () -> invoiceService.getResidentInvoices(residentId, societyA, flatBId));

        // 10. Partial payment + competing concurrent approvals against TXN-E2E-3003 (₹1500.00)
        invoiceService.generateMonthlyInvoices(adminId, societyA,
                new GenerateInvoicesRequest("2026-12", today.plusDays(40), "Dec 2026 Maintenance", null), "r15", "127.0.0.1");

        byte[] png3 = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 3, 3, 3};
        byte[] png4 = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 4, 4, 4};
        when(paymentExtractor.extract(any(), any(), any()))
                .thenReturn(ExtractionOutcome.failure("Unreadable screenshot 3"))
                .thenReturn(ExtractionOutcome.failure("Unreadable screenshot 4"));
        long sub3Id = ((Number) paymentService.uploadSubmission(residentId, societyA, flatAId,
                new MockMultipartFile("file", "p3.png", "image/png", png3), null, "idem-e2e-3", "r16", "127.0.0.1").body().get("submission_id")).longValue();
        long sub4Id = ((Number) paymentService.uploadSubmission(residentId, societyA, flatAId,
                new MockMultipartFile("file", "p4.png", "image/png", png4), null, "idem-e2e-4", "r17", "127.0.0.1").body().get("submission_id")).longValue();

        long bankTx3Id = jdbc.queryForObject(
                "SELECT id FROM bank_transactions WHERE society_id = ? AND normalized_utr = 'TXNE2E3003'", Long.class, societyA);

        CountDownLatch gate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> f1 = pool.submit(() -> {
                gate.await(5, TimeUnit.SECONDS);
                try {
                    paymentService.approveSubmission(adminId, societyA, sub3Id, new ApproveSubmissionRequest(bankTx3Id, "Manual 3"), "race1", "127.0.0.1");
                    return "OK";
                } catch (AuthException e) {
                    return e.code();
                }
            });
            Future<String> f2 = pool.submit(() -> {
                gate.await(5, TimeUnit.SECONDS);
                try {
                    paymentService.approveSubmission(adminId, societyA, sub4Id, new ApproveSubmissionRequest(bankTx3Id, "Manual 4"), "race2", "127.0.0.1");
                    return "OK";
                } catch (AuthException e) {
                    return e.code();
                }
            });
            gate.countDown();
            List<String> raceOutcomes = List.of(f1.get(10, TimeUnit.SECONDS), f2.get(10, TimeUnit.SECONDS));
            assertTrue(raceOutcomes.contains("OK"));
            assertTrue(raceOutcomes.contains("BANK_TX_CONSUMED"));
        } finally {
            pool.shutdownNow();
        }

        // Verify partial payment allocated ₹1500.00 to 2026-12 invoice, leaving ₹1500.00 balance
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries WHERE society_id = ?", Integer.class, societyA));
        Map<String, Object> decInv = jdbc.queryForMap(
                "SELECT paid_amount, balance_amount, status FROM invoices WHERE society_id = ? AND flat_id = ? AND billing_period = '2026-12'",
                societyA, flatAId);
        assertEquals(new BigDecimal("1500.00"), decInv.get("paid_amount"));
        assertEquals(new BigDecimal("1500.00"), decInv.get("balance_amount"));
        assertEquals("partially_paid", decInv.get("status"));
    }

    private long insertSociety(String name, String slug) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO societies (name, slug, upi_id, active) VALUES (?, ?, 'pearlsociety@hdfc', TRUE)",
                    new String[]{"id"});
            ps.setString(1, name);
            ps.setString(2, slug);
            return ps;
        }, kh);
        return kh.getKey().longValue();
    }

    private long insertProvisionedAdmin(long societyId, String email, String rawPassword) {
        KeyHolder userKh = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO users (email, normalized_email, full_name, email_verified, email_verified_at, account_status) VALUES (?, ?, 'Admin User', TRUE, UTC_TIMESTAMP(6), 'active')",
                    new String[]{"id"});
            ps.setString(1, email);
            ps.setString(2, email);
            return ps;
        }, userKh);
        long userId = userKh.getKey().longValue();

        KeyHolder memKh = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO society_memberships (society_id, user_id, role, status, approved_at) VALUES (?, ?, 'admin', 'active', UTC_TIMESTAMP(6))",
                    new String[]{"id"});
            ps.setLong(1, societyId);
            ps.setLong(2, userId);
            return ps;
        }, memKh);
        long memId = memKh.getKey().longValue();

        String hash = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8().encode(rawPassword);
        jdbc.update("INSERT INTO admin_credentials (society_id, membership_id, password_hash, must_change_password) VALUES (?, ?, ?, FALSE)",
                societyId, memId, hash);
        return userId;
    }
}
