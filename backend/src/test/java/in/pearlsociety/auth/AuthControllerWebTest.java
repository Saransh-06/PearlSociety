package in.pearlsociety.auth;

import in.pearlsociety.common.RequestIdFilter;
import in.pearlsociety.config.CorsConfig;
import in.pearlsociety.config.SecurityConfig;
import in.pearlsociety.society.MembershipService;
import in.pearlsociety.society.SocietyController;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.impl.DefaultClaims;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {AuthController.class, UserController.class, SocietyController.class})
@Import({SecurityConfig.class, CorsConfig.class, RequestIdFilter.class, JwtAuthFilter.class, AuthExceptionHandler.class})
class AuthControllerWebTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private AuthService authService;

    @MockBean
    private MembershipService membershipService;

    @MockBean
    private JwtService jwtService;

    @MockBean
    private JdbcTemplate jdbc;

    @Test
    void usersMe_unauthenticated_returnsConsistent401Json() throws Exception {
        mockMvc.perform(get("/api/v1/users/me").header("X-Request-Id", "req-unauth"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.meta.requestId").value("req-unauth"));
    }

    @Test
    void signup_invalidEmail_returns400InvalidInputJson() throws Exception {
        mockMvc.perform(post("/api/v1/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"not-an-email\",\"full_name\":\"A\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    @Test
    void otpRequest_invalidPurpose_returns400Json() throws Exception {
        mockMvc.perform(post("/api/v1/auth/otp/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\",\"purpose\":\"admin_promote\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    @Test
    void usersMe_authenticated_returnsProfileWithMembershipsAndFlats() throws Exception {
        Claims claims = new DefaultClaims(Map.of("sub", "42", "token_use", "access"));
        when(jwtService.parseAccessToken("valid-token")).thenReturn(claims);
        when(jdbc.queryForObject(contains("FROM users WHERE id = ?"), eq(Integer.class), eq(42L))).thenReturn(1);
        when(authService.getCurrentUser(42L)).thenReturn(Map.of(
                "id", 42L,
                "email", "alice@example.com",
                "full_name", "Alice",
                "email_verified", true,
                "memberships", List.of(Map.of(
                        "membership_id", 10L,
                        "society_id", 1L,
                        "society_name", "Pearl Society",
                        "slug", "pearl-society",
                        "role", "resident",
                        "status", "active",
                        "flats", List.of(Map.of("flat_id", 4L, "unit_number", "A-402", "is_primary", true))
                ))));

        mockMvc.perform(get("/api/v1/users/me")
                        .header("Authorization", "Bearer valid-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(42))
                .andExpect(jsonPath("$.data.memberships[0].flats[0].unit_number").value("A-402"));
    }

    @Test
    void logout_clearsRefreshCookie() throws Exception {
        mockMvc.perform(post("/api/v1/auth/logout"))
                .andExpect(status().isOk())
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("ps_refresh=;")))
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Max-Age=0")));
    }

    @Test
    void refresh_withoutCookie_returns401AndClearsCookie() throws Exception {
        when(authService.refresh(null)).thenReturn(null);

        mockMvc.perform(post("/api/v1/auth/refresh"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INVALID_SESSION"))
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Max-Age=0")));
    }

    @Test
    void residentSignup_returns202Generic() throws Exception {
        mockMvc.perform(post("/api/v1/auth/resident/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"full_name\":\"Alice\",\"email\":\"alice@example.com\",\"society_id\":1,\"flat_id\":4}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.requires_email_verification").value(true));
    }

    @Test
    void adminLogin_returns202WithoutAccessToken() throws Exception {
        when(authService.adminLogin(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(Map.of("message", "Verification code sent", "purpose", "admin_login", "must_change_password", false));

        mockMvc.perform(post("/api/v1/auth/admin/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"society_id\":1,\"email\":\"admin@example.com\",\"password\":\"StrongAdminPass123!\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.purpose").value("admin_login"))
                .andExpect(jsonPath("$.data.access_token").doesNotExist());
    }
}
