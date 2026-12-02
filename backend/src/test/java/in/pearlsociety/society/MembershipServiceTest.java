package in.pearlsociety.society;

import in.pearlsociety.auth.AuthException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MembershipServiceTest {

    @Mock
    private JdbcTemplate jdbc;

    private MembershipService membershipService;

    @BeforeEach
    void setUp() {
        membershipService = new MembershipService(jdbc);
    }

    @Test
    void requestJoin_unverifiedUser_throwsForbidden() {
        when(jdbc.query(contains("FROM users WHERE id = ?"), any(ResultSetExtractor.class), eq(10L)))
                .thenReturn(Map.of("id", 10L, "full_name", "Alice", "email_verified", false));

        AuthException ex = assertThrows(AuthException.class,
                () -> membershipService.requestJoin(10L, 1L, new JoinRequestDto("A-402", null), "req-1", "127.0.0.1"));
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
        assertEquals("EMAIL_VERIFICATION_REQUIRED", ex.code());
    }

    @Test
    void approveJoin_nonAdminOrWrongSociety_throwsForbidden() {
        when(jdbc.queryForObject(contains("FROM society_memberships sm"), eq(Integer.class), eq(99L), eq(2L)))
                .thenReturn(0);

        AuthException ex = assertThrows(AuthException.class,
                () -> membershipService.approveJoin(99L, 2L, 50L, "req-2", "127.0.0.1"));
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
        assertEquals("FORBIDDEN", ex.code());
    }

    @Test
    void rejectJoin_nonAdmin_throwsForbidden() {
        when(jdbc.queryForObject(contains("FROM society_memberships sm"), eq(Integer.class), eq(99L), eq(1L)))
                .thenReturn(0);

        AuthException ex = assertThrows(AuthException.class,
                () -> membershipService.rejectJoin(99L, 1L, 50L, "req-3", "127.0.0.1"));
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
    }

    @Test
    void assignTreasurer_targetIsAdmin_throwsConflict() {
        when(jdbc.queryForObject(contains("FROM society_memberships sm"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM society_memberships sm"), eq(50L), eq(1L)))
                .thenReturn(List.of(Map.of("id", 50L, "user_id", 20L, "role", "admin")));

        AuthException ex = assertThrows(AuthException.class,
                () -> membershipService.assignTreasurer(1L, 1L, 50L, "req-4", "127.0.0.1"));
        assertEquals(HttpStatus.CONFLICT, ex.status());
        assertEquals("CANNOT_DEMOTE_ADMIN", ex.code());
    }

    @Test
    void assignTreasurer_residentMember_promotesToTreasurer() {
        when(jdbc.queryForObject(contains("FROM society_memberships sm"), eq(Integer.class), eq(1L), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForList(contains("FROM society_memberships sm"), eq(50L), eq(1L)))
                .thenReturn(List.of(Map.of("id", 50L, "user_id", 20L, "role", "resident")));

        Map<String, Object> res = membershipService.assignTreasurer(1L, 1L, 50L, "req-5", "127.0.0.1");

        assertEquals("treasurer", res.get("role"));
        assertEquals("active", res.get("status"));
        verify(jdbc).update(contains("UPDATE society_memberships SET role = 'treasurer'"), eq(50L), eq(1L));
        verify(jdbc).update(contains("INSERT INTO audit_logs"), eq(1L), eq(1L), eq(50L), eq("req-5"), eq("127.0.0.1"));
    }

    @Test
    void pendingRequests_crossSocietyIsolation_throwsForbidden() {
        when(jdbc.queryForObject(contains("FROM society_memberships sm"), eq(Integer.class), eq(1L), eq(999L)))
                .thenReturn(0);

        AuthException ex = assertThrows(AuthException.class,
                () -> membershipService.pendingRequests(1L, 999L));
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
    }

    @Test
    void requestJoin_unknownFlatNumber_throwsNotFoundWithoutCreatingFlat() {
        when(jdbc.query(contains("FROM users WHERE id = ?"), any(org.springframework.jdbc.core.ResultSetExtractor.class), eq(20L)))
                .thenReturn(Map.of("id", 20L, "full_name", "Rohan", "email_verified", true));
        when(jdbc.queryForObject(contains("FROM societies WHERE id = ?"), eq(Integer.class), eq(1L)))
                .thenReturn(1);
        when(jdbc.queryForObject(contains("FROM buildings WHERE id = ?"), eq(Integer.class), eq(2L), eq(1L)))
                .thenReturn(1);
        when(jdbc.query(contains("LOWER(TRIM(unit_number)) = LOWER(?)"), any(org.springframework.jdbc.core.RowMapper.class),
                eq(1L), eq(2L), eq(2L), eq("z-999")))
                .thenReturn(List.of());

        AuthException ex = assertThrows(AuthException.class,
                () -> membershipService.requestJoin(20L, 1L, new JoinRequestDto("  z-999 ", null, 2L), "req-j1", "127.0.0.1"));
        assertEquals(HttpStatus.NOT_FOUND, ex.status());
        assertEquals("FLAT_NOT_FOUND", ex.code());
        verify(jdbc, never()).update(contains("INSERT INTO flats"), any(Object[].class));
    }
}
