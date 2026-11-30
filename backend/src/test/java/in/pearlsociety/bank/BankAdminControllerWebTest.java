package in.pearlsociety.bank;

import in.pearlsociety.auth.AuthExceptionHandler;
import in.pearlsociety.auth.JwtAuthFilter;
import in.pearlsociety.auth.JwtService;
import in.pearlsociety.common.RequestIdFilter;
import in.pearlsociety.config.CorsConfig;
import in.pearlsociety.config.SecurityConfig;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.impl.DefaultClaims;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {BankAdminController.class})
@Import({SecurityConfig.class, CorsConfig.class, RequestIdFilter.class, JwtAuthFilter.class, AuthExceptionHandler.class})
class BankAdminControllerWebTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private BankImportService bankImportService;

    @MockBean
    private JwtService jwtService;

    @MockBean
    private JdbcTemplate jdbc;

    @Test
    void retryReconcile_unauthenticated_returns401Json() throws Exception {
        mockMvc.perform(post("/api/v1/admin/societies/1/bank-statements/8/retry-reconcile"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHENTICATED"));
    }

    @Test
    void retryReconcile_authenticated_returns200Json() throws Exception {
        Claims claims = new DefaultClaims(Map.of("sub", "1", "token_use", "access"));
        when(jwtService.parseAccessToken("valid-token")).thenReturn(claims);
        when(jdbc.queryForObject(contains("FROM users WHERE id = ?"), eq(Integer.class), eq(1L))).thenReturn(1);
        when(bankImportService.retryImportReconciliation(eq(1L), eq(1L), eq(8L), any(), any()))
                .thenReturn(Map.of("import_id", 8L, "newly_matched_submissions", 1, "warnings", List.of()));

        mockMvc.perform(post("/api/v1/admin/societies/1/bank-statements/8/retry-reconcile")
                        .header("Authorization", "Bearer valid-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.newly_matched_submissions").value(1));
    }
}
