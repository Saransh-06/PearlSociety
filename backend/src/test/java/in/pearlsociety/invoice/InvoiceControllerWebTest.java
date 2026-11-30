package in.pearlsociety.invoice;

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

import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {InvoiceAdminController.class, ResidentInvoiceController.class})
@Import({SecurityConfig.class, CorsConfig.class, RequestIdFilter.class, JwtAuthFilter.class, AuthExceptionHandler.class})
class InvoiceControllerWebTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private InvoiceService invoiceService;

    @MockBean
    private JwtService jwtService;

    @MockBean
    private JdbcTemplate jdbc;

    @Test
    void residentInvoices_unauthenticated_returns401Json() throws Exception {
        mockMvc.perform(get("/api/v1/resident/societies/1/invoices"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHENTICATED"));
    }

    @Test
    void generateInvoices_invalidBillingPeriod_returns400Json() throws Exception {
        Claims claims = new DefaultClaims(Map.of("sub", "1", "token_use", "access"));
        when(jwtService.parseAccessToken("valid-token")).thenReturn(claims);
        when(jdbc.queryForObject(contains("FROM users WHERE id = ?"), eq(Integer.class), eq(1L))).thenReturn(1);

        mockMvc.perform(post("/api/v1/admin/societies/1/invoices/generate")
                        .header("Authorization", "Bearer valid-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"billing_period\":\"November-2026\",\"due_date\":\"2026-11-25\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }
}
