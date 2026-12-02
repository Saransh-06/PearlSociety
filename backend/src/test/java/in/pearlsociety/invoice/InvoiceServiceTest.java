package in.pearlsociety.invoice;

import in.pearlsociety.auth.AuthException;
import in.pearlsociety.invoice.InvoiceDtos.CreateBillRequest;
import in.pearlsociety.invoice.InvoiceDtos.CreateInvoiceRequest;
import in.pearlsociety.invoice.InvoiceDtos.GenerateInvoicesRequest;
import in.pearlsociety.invoice.InvoiceDtos.ManualSettleInvoiceRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.KeyHolder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InvoiceServiceTest {

    @Mock
    private JdbcTemplate jdbc;

    private InvoiceService invoiceService;

    @BeforeEach
    void setUp() {
        invoiceService = new InvoiceService(jdbc);
    }

    @Test
    void createInvoice_crossSocietyAdmin_throwsForbidden() {
        when(jdbc.queryForObject(contains("FROM society_memberships sm"), eq(Integer.class), eq(10L), eq(99L)))
                .thenReturn(0);

        AuthException ex = assertThrows(AuthException.class, () ->
                invoiceService.createInvoice(10L, 99L,
                        new CreateInvoiceRequest(4L, "2026-11", LocalDate.of(2026, 11, 25), new BigDecimal("3000.00"), null),
                        "req-1", "127.0.0.1"));
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
    }

    @Test
    void createInvoice_duplicateBillingPeriod_throwsConflict() {
        when(jdbc.queryForObject(contains("FROM society_memberships sm"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM flats WHERE id = ?"), eq(4L), eq(1L)))
                .thenReturn(List.of(Map.of(
                        "id", 4L, "unit_number", "A-402",
                        "monthly_maintenance", new BigDecimal("3000.00"), "active", true)));
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class)))
                .thenThrow(new DuplicateKeyException("uq_invoice_period"));

        AuthException ex = assertThrows(AuthException.class, () ->
                invoiceService.createInvoice(1L, 1L,
                        new CreateInvoiceRequest(4L, "2026-11", LocalDate.of(2026, 11, 25), null, null),
                        "req-2", "127.0.0.1"));
        assertEquals(HttpStatus.CONFLICT, ex.status());
        assertEquals("DUPLICATE_BILLING_PERIOD", ex.code());
    }

    @Test
    void generateMonthlyInvoices_idempotentRetry_skipsAlreadyBilledFlats() {
        when(jdbc.queryForObject(contains("FROM society_memberships sm"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM flats"), eq(1L)))
                .thenReturn(List.of(
                        Map.of("id", 1L, "unit_number", "A-101", "monthly_maintenance", new BigDecimal("3000.00")),
                        Map.of("id", 2L, "unit_number", "A-102", "monthly_maintenance", new BigDecimal("3500.50"))));
        // Simulate retry where flat 1 and flat 2 already have invoices for 2026-11
        when(jdbc.query(contains("SELECT flat_id FROM invoices"), any(RowMapper.class), eq(1L), eq("2026-11")))
                .thenReturn(List.of(1L, 2L));

        Map<String, Object> result = invoiceService.generateMonthlyInvoices(
                1L, 1L,
                new GenerateInvoicesRequest("2026-11", LocalDate.of(2026, 11, 25), null, null),
                "req-3", "127.0.0.1");

        assertEquals(0, result.get("created_count"));
        assertEquals(2, result.get("skipped_existing_count"));
        verify(jdbc, never()).update(contains("INSERT INTO invoices"), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void generateMonthlyInvoices_firstRun_createsMissingInvoicesOnly() {
        when(jdbc.queryForObject(contains("FROM society_memberships sm"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM flats"), eq(1L)))
                .thenReturn(List.of(
                        Map.of("id", 1L, "unit_number", "A-101", "monthly_maintenance", new BigDecimal("3000.00")),
                        Map.of("id", 2L, "unit_number", "A-102", "monthly_maintenance", new BigDecimal("3500.50"))));
        when(jdbc.query(contains("SELECT flat_id FROM invoices"), any(RowMapper.class), eq(1L), eq("2026-11")))
                .thenReturn(List.of(1L));

        Map<String, Object> result = invoiceService.generateMonthlyInvoices(
                1L, 1L,
                new GenerateInvoicesRequest("2026-11", LocalDate.of(2026, 11, 25), null, null),
                "req-4", "127.0.0.1");

        assertEquals(1, result.get("created_count"));
        assertEquals(1, result.get("skipped_existing_count"));
        verify(jdbc, times(1)).update(contains("INSERT INTO invoices"),
                eq(1L), eq(2L), eq("2026-11"), eq("Maintenance 2026-11"), any(),
                eq(new BigDecimal("3500.50")), eq(new BigDecimal("3500.50")), eq("unpaid"));
    }

    @Test
    void getResidentInvoices_accessingAnotherFlat_throwsForbidden() {
        when(jdbc.query(contains("FROM society_memberships sm"), any(RowMapper.class), eq(42L), eq(1L)))
                .thenReturn(List.of(10L));
        when(jdbc.query(contains("FROM flat_members fm"), any(RowMapper.class), eq(10L), eq(1L)))
                .thenReturn(List.of(4L)); // Resident only owns flat 4

        AuthException ex = assertThrows(AuthException.class,
                () -> invoiceService.getResidentInvoices(42L, 1L, 999L));
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
    }

    @Test
    void getResidentDashboard_noActiveMembership_throwsForbidden() {
        when(jdbc.query(contains("FROM society_memberships sm"), any(RowMapper.class), eq(42L), eq(2L)))
                .thenReturn(List.of());

        AuthException ex = assertThrows(AuthException.class,
                () -> invoiceService.getResidentDashboard(42L, 2L));
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
    }

    @Test
    void getAdminDashboard_partialInvoiceBalances_returnsDecimalTotals() {
        when(jdbc.queryForObject(contains("FROM society_memberships sm"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM societies WHERE id = ?"), eq(1L)))
                .thenReturn(List.of(Map.of("id", 1L, "name", "Pearl Society", "slug", "pearl-society")));
        when(jdbc.queryForObject(contains("SELECT COUNT(*) FROM flats"), eq(Integer.class), eq(1L)))
                .thenReturn(4);
        when(jdbc.queryForMap(contains("SUM(total_amount)"), eq(1L), eq(""), eq("")))
                .thenReturn(Map.of(
                        "total_billed", new BigDecimal("6000.00"),
                        "total_collected", new BigDecimal("1500.25"),
                        "total_outstanding", new BigDecimal("4499.75"),
                        "unpaid_count", 1L,
                        "partially_paid_count", 1L,
                        "paid_count", 0L,
                        "overdue_count", 0L));

        Map<String, Object> dashboard = invoiceService.getAdminDashboard(1L, 1L, null);
        @SuppressWarnings("unchecked")
        Map<String, Object> metrics = (Map<String, Object>) dashboard.get("metrics");
        assertEquals(new BigDecimal("6000.00"), metrics.get("total_billed"));
        assertEquals(new BigDecimal("1500.25"), metrics.get("total_collected"));
        assertEquals(new BigDecimal("4499.75"), metrics.get("total_outstanding"));
        assertEquals(1L, metrics.get("partially_paid_count"));
    }

    @Test
    void createInvoice_zeroAmount_setsPaidAndNoChargeDisplayStatus() {
        when(jdbc.queryForObject(contains("FROM society_memberships sm"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM flats WHERE id = ?"), eq(10L), eq(1L)))
                .thenReturn(List.of(Map.of("id", 10L, "unit_number", "A-101", "monthly_maintenance", BigDecimal.ZERO, "active", true)));
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class)))
                .thenAnswer(inv -> {
                    ((org.springframework.jdbc.support.GeneratedKeyHolder) inv.getArgument(1)).getKeyList().add(Map.of("GENERATED_KEY", 200L));
                    return 1;
                });

        Map<String, Object> created = invoiceService.createInvoice(1L, 1L,
                new CreateInvoiceRequest(10L, "2026-12", LocalDate.of(2026, 12, 15), BigDecimal.ZERO, "Zero fee"),
                "req-z", "127.0.0.1");

        assertEquals("paid", created.get("status"));
        assertEquals("no_charge", created.get("display_status"));
        assertEquals(new BigDecimal("0.00"), created.get("balance_amount"));
    }

    @Test
    void manualSettleInvoice_validAmount_updatesInvoiceRecordsSettlementAndAuditsWithoutBankTx() {
        when(jdbc.queryForObject(contains("FROM society_memberships sm"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM manual_invoice_settlements"), eq(1L), eq("idem-1")))
                .thenReturn(List.of());
        when(jdbc.queryForList(contains("FROM invoices"), eq(55L), eq(1L)))
                .thenReturn(List.of(Map.of(
                        "id", 55L, "flat_id", 10L, "billing_period", "2026-12",
                        "total_amount", new BigDecimal("3000.00"),
                        "paid_amount", new BigDecimal("0.00"),
                        "balance_amount", new BigDecimal("3000.00"),
                        "status", "unpaid")));
        lenient().when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class)))
                .thenAnswer(inv -> {
                    ((org.springframework.jdbc.support.GeneratedKeyHolder) inv.getArgument(1)).getKeyList().add(Map.of("GENERATED_KEY", 901L));
                    return 1;
                });

        Map<String, Object> res = invoiceService.manualSettleInvoice(
                1L, 1L, 55L,
                new ManualSettleInvoiceRequest(new BigDecimal("3000.00"), "cash", "RCPT-101", "Paid in office", "idem-1"),
                "req-s1", "127.0.0.1");

        assertEquals("paid", res.get("status"));
        assertEquals(new BigDecimal("0.00"), res.get("balance_amount"));
        verify(jdbc).update(contains("INSERT INTO audit_logs"), eq(1L), eq(1L), eq(55L), eq(901L), eq(10L),
                eq(new BigDecimal("3000.00")), eq("cash"), eq("RCPT-101"), eq("Paid in office"), eq("paid"),
                eq("req-s1"), eq("127.0.0.1"));
        verify(jdbc, never()).update(contains("bank_transactions"), any(Object[].class));
    }

    @Test
    void manualSettleInvoice_zeroBalanceOrOverpayment_throwsConflictOrUnprocessable() {
        when(jdbc.queryForObject(contains("FROM society_memberships sm"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM invoices"), eq(56L), eq(1L)))
                .thenReturn(List.of(Map.of(
                        "id", 56L, "flat_id", 10L, "billing_period", "2026-12",
                        "total_amount", BigDecimal.ZERO, "paid_amount", BigDecimal.ZERO,
                        "balance_amount", BigDecimal.ZERO, "status", "paid")));

        AuthException noDue = assertThrows(AuthException.class, () -> invoiceService.manualSettleInvoice(
                1L, 1L, 56L,
                new ManualSettleInvoiceRequest(new BigDecimal("100.00"), "cash", "R-1", "Test", null),
                "req-s2", "127.0.0.1"));
        assertEquals(HttpStatus.CONFLICT, noDue.status());
        assertEquals("NO_AMOUNT_DUE", noDue.code());
    }

    @Test
    void createBill_allActiveFlats_billsAllAndIsIdempotent() {
        when(jdbc.queryForObject(contains("FROM society_memberships sm"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM bill_batches"), eq(1L), eq("bill-idem-1")))
                .thenReturn(List.of());
        when(jdbc.queryForList(contains("FROM flats f"), eq(1L)))
                .thenReturn(List.of(
                        Map.of("flat_id", 10L, "unit_number", "A-101", "building_name", "Wing A"),
                        Map.of("flat_id", 11L, "unit_number", "A-102", "building_name", "Wing A")));
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class)))
                .thenAnswer(inv -> {
                    ((org.springframework.jdbc.support.GeneratedKeyHolder) inv.getArgument(1)).getKeyList().add(Map.of("GENERATED_KEY", 42L));
                    return 1;
                });

        Map<String, Object> bill = invoiceService.createBill(1L, 1L,
                new CreateBillRequest("Lift Repair", "repairs", "Annual repair", new BigDecimal("500.00"),
                        LocalDate.of(2026, 12, 20), "all_active_flats", null, "bill-idem-1"),
                "req-b1", "127.0.0.1");

        assertEquals(2, bill.get("flats_billed_count"));
        assertEquals(new BigDecimal("1000.00"), bill.get("total_amount"));
        assertEquals("BILL-42", bill.get("billing_period"));
        verify(jdbc, times(2)).update(contains("INSERT INTO invoices"), eq(1L), anyLong(), eq("BILL-42"),
                eq("repairs"), eq("Lift Repair"), eq(42L), eq("Annual repair"),
                eq(java.sql.Date.valueOf(LocalDate.of(2026, 12, 20))),
                eq(new BigDecimal("500.00")), eq(new BigDecimal("500.00")));
    }
}
