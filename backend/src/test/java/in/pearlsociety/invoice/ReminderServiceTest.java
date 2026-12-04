package in.pearlsociety.invoice;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.pearlsociety.auth.AuthException;
import in.pearlsociety.auth.EmailSender;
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
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ReminderServiceTest {

    @Mock
    private JdbcTemplate jdbc;

    @Mock
    private EmailSender emailSender;

    private ReminderService service;

    @BeforeEach
    void setUp() {
        service = new ReminderService(jdbc, emailSender, new ObjectMapper());
        when(jdbc.queryForObject(contains("sm.role = 'admin'"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
    }

    private void stubFlatResidentAndInvoice() {
        when(jdbc.queryForList(contains("FROM flats f"), eq(10L), eq(1L)))
                .thenReturn(List.of(Map.of("id", 10L, "unit_number", "A-101", "society_name", "Pearl Heights")));
        when(jdbc.queryForList(contains("FROM flat_members fm"), eq(1L), eq(10L)))
                .thenReturn(List.of(Map.of("user_id", 99L, "full_name", "Asha Rao", "email", "asha@example.com")));
        when(jdbc.queryForList(contains("FROM invoices"), eq(1L), eq(10L), eq(50L)))
                .thenReturn(List.of(Map.of(
                        "id", 50L,
                        "billing_period", "2026-12",
                        "category", "maintenance",
                        "title", "Dec Maintenance",
                        "description", "Maintenance",
                        "due_date", Date.valueOf(LocalDate.of(2026, 12, 15)),
                        "balance_amount", new BigDecimal("2500.00"),
                        "status", "unpaid")));
    }

    @Test
    void previewReminder_masksEmailAndBuildsMessage() {
        stubFlatResidentAndInvoice();
        when(emailSender.isConfigured()).thenReturn(true);

        Map<String, Object> preview = service.previewReminder(1L, 1L, 10L, List.of(50L), "Please pay by Friday.");

        assertEquals("A-101", preview.get("unit_number"));
        assertEquals("a***@example.com", preview.get("recipient_masked_email"));
        assertEquals(new BigDecimal("2500.00"), preview.get("total_balance"));
        assertTrue(((String) preview.get("message_preview")).contains("Dec Maintenance"));
    }

    @Test
    void sendReminder_unconfiguredProvider_recordsFailedAndThrows503() {
        stubFlatResidentAndInvoice();
        when(jdbc.queryForObject(contains("INTERVAL ? HOUR"), eq(Integer.class), eq(1L), eq(10L), eq(24)))
                .thenReturn(0);
        when(jdbc.queryForObject(contains("INTERVAL 1 HOUR"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(0);
        when(emailSender.isConfigured()).thenReturn(false);
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class)))
                .thenAnswer(inv -> {
                    ((GeneratedKeyHolder) inv.getArgument(1)).getKeyList().add(Map.of("GENERATED_KEY", 701L));
                    return 1;
                });

        AuthException ex = assertThrows(AuthException.class,
                () -> service.sendReminder(1L, 1L, 10L, List.of(50L), null, "req-1", "127.0.0.1"));
        assertEquals(503, ex.status().value());
        assertEquals("EMAIL_NOT_CONFIGURED", ex.code());
        verify(emailSender, never()).sendTransactionalEmail(anyString(), anyString(), anyString());
        verify(jdbc).update(contains("INSERT INTO audit_logs"), eq(1L), eq(1L), eq("payment_reminder.failed"),
                eq(701L), eq(10L), anyString(), eq("req-1"), eq("127.0.0.1"));
    }

    @Test
    void sendReminder_cooldownActive_blocksDuplicateSendWith429() {
        stubFlatResidentAndInvoice();
        when(jdbc.queryForObject(contains("INTERVAL ? HOUR"), eq(Integer.class), eq(1L), eq(10L), eq(24)))
                .thenReturn(1);

        AuthException ex = assertThrows(AuthException.class,
                () -> service.sendReminder(1L, 1L, 10L, List.of(50L), null, "req-2", "127.0.0.1"));
        assertEquals(429, ex.status().value());
        assertEquals("REMINDER_COOLDOWN", ex.code());
        verify(emailSender, never()).sendTransactionalEmail(anyString(), anyString(), anyString());
    }
}
