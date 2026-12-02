package in.pearlsociety.society;

import in.pearlsociety.auth.AuthException;
import in.pearlsociety.auth.AuthService;
import in.pearlsociety.society.SocietyRegistrationDtos.BuildingSeed;
import in.pearlsociety.society.SocietyRegistrationDtos.CreateInvitationRequest;
import in.pearlsociety.society.SocietyRegistrationDtos.FlatSeed;
import in.pearlsociety.society.SocietyRegistrationDtos.SocietyRegisterRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SocietyRegistrationServiceTest {

    private static final String OPERATOR_SECRET = "operator-secret-token-at-least-32-chars!!";
    private static final String PEPPER_SECRET = "invitation-pepper-secret-at-least-32-chars";

    @Mock
    private JdbcTemplate jdbc;

    @Mock
    private AuthService authService;

    private SocietyRegistrationService service;

    @BeforeEach
    void setUp() {
        service = new SocietyRegistrationService(jdbc, authService, OPERATOR_SECRET, PEPPER_SECRET);
    }

    @Test
    void disabledWhenSecretsMissing_returns503WithoutBreakingStartup() {
        SocietyRegistrationService disabled = new SocietyRegistrationService(jdbc, authService, "", "");
        assertFalse(disabled.isEnabled());

        AuthException opEx = assertThrows(AuthException.class,
                () -> disabled.createInvitation(OPERATOR_SECRET, new CreateInvitationRequest("Hint", 24), "r1", "127.0.0.1"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, opEx.status());

        AuthException regEx = assertThrows(AuthException.class,
                () -> disabled.validateInvitation("some-token-value-1234567890", "127.0.0.1"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, regEx.status());
    }

    @Test
    void operatorAuthorization_rejectsMissingOrWrongTokenWith401() {
        AuthException missing = assertThrows(AuthException.class, () -> service.listInvitations(null));
        assertEquals(HttpStatus.UNAUTHORIZED, missing.status());

        AuthException wrong = assertThrows(AuthException.class, () -> service.listInvitations("wrong-operator-token"));
        assertEquals(HttpStatus.UNAUTHORIZED, wrong.status());
    }

    @Test
    void createInvitation_returnsTokenAndAuditsCreation() {
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class)))
                .thenAnswer(inv -> {
                    ((GeneratedKeyHolder) inv.getArgument(1)).getKeyList().add(Map.of("GENERATED_KEY", 77L));
                    return 1;
                });

        Map<String, Object> created = service.createInvitation(
                OPERATOR_SECRET, new CreateInvitationRequest("Emerald Towers", 24), "req-c1", "127.0.0.1");

        assertEquals(77L, created.get("invitation_id"));
        String token = (String) created.get("invite_token");
        assertNotNull(token);
        assertTrue(token.length() >= 40);
        verify(jdbc).update(contains("society_invitation.created"), eq(77L), anyString(), eq("Emerald Towers"),
                eq("req-c1"), eq("127.0.0.1"));
    }

    @Test
    void validateInvitation_expiredUsedOrRevoked_throwsGenericInvalidError() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        Map<String, Object> expired = new HashMap<>();
        expired.put("id", 1L);
        expired.put("expires_at", Timestamp.valueOf(now.minusHours(1)));
        expired.put("used_at", null);
        expired.put("revoked_at", null);
        when(jdbc.queryForList(contains("FROM society_registration_invitations"), anyString()))
                .thenReturn(List.of(expired));

        AuthException ex1 = assertThrows(AuthException.class,
                () -> service.validateInvitation("raw-token-1234567890123456", "127.0.0.1"));
        assertEquals(HttpStatus.BAD_REQUEST, ex1.status());
        assertEquals("INVALID_INVITATION", ex1.code());

        Map<String, Object> used = new HashMap<>(expired);
        used.put("expires_at", Timestamp.valueOf(now.plusHours(10)));
        used.put("used_at", Timestamp.valueOf(now.minusMinutes(5)));
        when(jdbc.queryForList(contains("FROM society_registration_invitations"), anyString()))
                .thenReturn(List.of(used));
        assertThrows(AuthException.class,
                () -> service.validateInvitation("raw-token-1234567890123456", "127.0.0.1"));

        Map<String, Object> revoked = new HashMap<>(expired);
        revoked.put("expires_at", Timestamp.valueOf(now.plusHours(10)));
        revoked.put("revoked_at", Timestamp.valueOf(now.minusMinutes(5)));
        when(jdbc.queryForList(contains("FROM society_registration_invitations"), anyString()))
                .thenReturn(List.of(revoked));
        assertThrows(AuthException.class,
                () -> service.validateInvitation("raw-token-1234567890123456", "127.0.0.1"));
    }

    @Test
    void revokeInvitation_unusedSucceeds_usedThrowsConflict() {
        Map<String, Object> unused = new HashMap<>();
        unused.put("id", 5L);
        unused.put("used_at", null);
        unused.put("revoked_at", null);
        when(jdbc.queryForList(contains("FROM society_registration_invitations"), eq(5L)))
                .thenReturn(List.of(unused));

        Map<String, Object> res = service.revokeInvitation(OPERATOR_SECRET, 5L, "req-rv1", "127.0.0.1");
        assertEquals("revoked", res.get("status"));
        verify(jdbc).update(contains("society_invitation.revoked"), eq(5L), eq("req-rv1"), eq("127.0.0.1"));

        Map<String, Object> used = new HashMap<>();
        used.put("id", 6L);
        used.put("used_at", Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC)));
        used.put("revoked_at", null);
        when(jdbc.queryForList(contains("FROM society_registration_invitations"), eq(6L)))
                .thenReturn(List.of(used));

        AuthException ex = assertThrows(AuthException.class,
                () -> service.revokeInvitation(OPERATOR_SECRET, 6L, "req-rv2", "127.0.0.1"));
        assertEquals(HttpStatus.CONFLICT, ex.status());
    }

    @Test
    void registerSociety_duplicateSlugOrEmail_throwsConflictWithoutConsumingInvite() {
        Map<String, Object> activeInvite = new HashMap<>();
        activeInvite.put("id", 10L);
        activeInvite.put("expires_at", Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC).plusHours(24)));
        activeInvite.put("used_at", null);
        activeInvite.put("revoked_at", null);
        when(jdbc.queryForList(contains("FROM society_registration_invitations"), anyString()))
                .thenReturn(List.of(activeInvite));
        when(jdbc.queryForObject(contains("FROM societies WHERE slug = ?"), eq(Integer.class), eq("pearl-chs")))
                .thenReturn(1);
        when(jdbc.queryForObject(contains("FROM users WHERE normalized_email = ?"), eq(Integer.class), eq("admin@pearl.test")))
                .thenReturn(0);

        SocietyRegisterRequest req = new SocietyRegisterRequest(
                "valid-invite-token-1234567890",
                "Pearl CHS", "pearl-chs", null, null, null,
                List.of(new BuildingSeed("Tower A", List.of(new FlatSeed("A-101", new BigDecimal("3000.00"))))),
                "Admin User", "admin@pearl.test", "StrongPassword#12345");

        AuthException ex = assertThrows(AuthException.class,
                () -> service.registerSociety(req, "req-reg1", "127.0.0.1"));
        assertEquals(HttpStatus.CONFLICT, ex.status());
        assertEquals("REGISTRATION_CONFLICT", ex.code());
        verify(jdbc, never()).update(contains("UPDATE society_registration_invitations"), any(), any(), any(), any());
    }

    @Test
    void registerSociety_validInput_hashesPasswordWithArgon2AndConsumesInvite() {
        Map<String, Object> activeInvite = new HashMap<>();
        activeInvite.put("id", 10L);
        activeInvite.put("expires_at", Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC).plusHours(24)));
        activeInvite.put("used_at", null);
        activeInvite.put("revoked_at", null);
        when(jdbc.queryForList(contains("FROM society_registration_invitations"), anyString()))
                .thenReturn(List.of(activeInvite));
        when(jdbc.queryForObject(contains("FROM societies WHERE slug = ?"), eq(Integer.class), eq("emerald-chs")))
                .thenReturn(0);
        when(jdbc.queryForObject(contains("FROM users WHERE normalized_email = ?"), eq(Integer.class), eq("admin@emerald.test")))
                .thenReturn(0);

        AtomicLong idSeq = new AtomicLong(100);
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class)))
                .thenAnswer(inv -> {
                    ((GeneratedKeyHolder) inv.getArgument(1)).getKeyList().add(Map.of("GENERATED_KEY", idSeq.incrementAndGet()));
                    return 1;
                });
        lenient().when(jdbc.update(contains("UPDATE society_registration_invitations"), anyLong(), anyLong(), eq("127.0.0.1"), eq(10L)))
                .thenReturn(1);

        SocietyRegisterRequest req = new SocietyRegisterRequest(
                "valid-invite-token-1234567890",
                "Emerald CHS", "emerald-chs", "REG-99", "Pune", "emerald@upi",
                List.of(new BuildingSeed("Tower A", List.of(
                        new FlatSeed("A-101", new BigDecimal("3000.00")),
                        new FlatSeed("A-102", new BigDecimal("3500.00"))))),
                "Meera Admin", "admin@emerald.test", "StrongPassword#12345");

        Map<String, Object> res = service.registerSociety(req, "req-reg2", "127.0.0.1");

        assertEquals("emerald-chs", res.get("society_slug"));
        assertEquals(1, res.get("buildings_count"));
        assertEquals(2, res.get("flats_count"));
        assertEquals(true, res.get("email_verification_required"));

        ArgumentCaptor<String> hashCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(contains("INSERT INTO admin_credentials"), anyLong(), anyLong(), hashCaptor.capture());
        assertTrue(hashCaptor.getValue().startsWith("$argon2id$"));
        assertFalse(hashCaptor.getValue().contains("StrongPassword#12345"));
        verify(authService).requestOtp("admin@emerald.test", "signup_verification", "127.0.0.1");
    }
}
