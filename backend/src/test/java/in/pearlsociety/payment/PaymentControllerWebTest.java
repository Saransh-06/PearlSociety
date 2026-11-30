package in.pearlsociety.payment;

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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {PaymentController.class})
@Import({SecurityConfig.class, CorsConfig.class, RequestIdFilter.class, JwtAuthFilter.class, AuthExceptionHandler.class})
class PaymentControllerWebTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private PaymentSubmissionService paymentService;

    @MockBean
    private JwtService jwtService;

    @MockBean
    private JdbcTemplate jdbc;

    @Test
    void proofDownload_unauthenticated_returns401Json() throws Exception {
        mockMvc.perform(get("/api/v1/societies/1/payments/submissions/15/proof"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHENTICATED"));
    }

    @Test
    void rejectSubmission_missingReason_returns400Json() throws Exception {
        Claims claims = new DefaultClaims(Map.of("sub", "1", "token_use", "access"));
        when(jwtService.parseAccessToken("valid-token")).thenReturn(claims);
        when(jdbc.queryForObject(contains("FROM users WHERE id = ?"), eq(Integer.class), eq(1L))).thenReturn(1);

        mockMvc.perform(post("/api/v1/admin/societies/1/submissions/15/reject")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    @Test
    void approvalRequests_unauthenticated_returns401Json() throws Exception {
        mockMvc.perform(get("/api/v1/admin/societies/1/approval-requests"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHENTICATED"));
    }

    @Test
    void approveApprovalRequest_authenticated_returns200Json() throws Exception {
        Claims claims = new DefaultClaims(Map.of("sub", "1", "token_use", "access"));
        when(jwtService.parseAccessToken("valid-token")).thenReturn(claims);
        when(jdbc.queryForObject(contains("FROM users WHERE id = ?"), eq(Integer.class), eq(1L))).thenReturn(1);
        when(paymentService.approveApprovalRequest(eq(1L), eq(1L), eq(21L), any(), any(), any()))
                .thenReturn(Map.of("submission_id", 15L, "status", "approved"));

        mockMvc.perform(post("/api/v1/admin/societies/1/approval-requests/21/approve")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"Verified\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.status").value("approved"));
    }

    @Test
    void rejectApprovalRequest_missingReason_returns400Json() throws Exception {
        Claims claims = new DefaultClaims(Map.of("sub", "1", "token_use", "access"));
        when(jwtService.parseAccessToken("valid-token")).thenReturn(claims);
        when(jdbc.queryForObject(contains("FROM users WHERE id = ?"), eq(Integer.class), eq(1L))).thenReturn(1);

        mockMvc.perform(post("/api/v1/admin/societies/1/approval-requests/21/reject")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    @Test
    void listAiProposals_authenticated_returns200Json() throws Exception {
        Claims claims = new DefaultClaims(Map.of("sub", "1", "token_use", "access"));
        when(jwtService.parseAccessToken("valid-token")).thenReturn(claims);
        when(jdbc.queryForObject(contains("FROM users WHERE id = ?"), eq(Integer.class), eq(1L))).thenReturn(1);
        when(paymentService.listAiProposals(eq(1L), eq(1L), eq("valid_match"), eq(1), eq(20)))
                .thenReturn(Map.of("items", java.util.List.of(), "pagination", Map.of("page", 1, "total_items", 0)));

        mockMvc.perform(get("/api/v1/admin/societies/1/ai-proposals?validation_status=valid_match")
                        .header("Authorization", "Bearer valid-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }
}
