package in.pearlsociety.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.pearlsociety.ai.GeminiMatchProposer.CandidateBankTx;
import in.pearlsociety.ai.GeminiMatchProposer.CandidateSubmission;
import in.pearlsociety.ai.GeminiMatchProposer.ProposalOutcome;
import in.pearlsociety.ai.PaymentExtractor.ExtractionOutcome;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class GeminiAiWorkflowTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @SuppressWarnings("unchecked")
    void geminiPaymentExtractor_validStructuredResponse_parsesFieldsAndConfidence() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> resp = mock(HttpResponse.class);
        when(resp.statusCode()).thenReturn(200);
        when(resp.body()).thenReturn("""
                {
                  "candidates": [{
                    "content": {
                      "parts": [{
                        "text": "{\\"amount\\": 3000.00, \\"utr\\": \\"TXN-99887766\\", \\"transaction_date\\": \\"2026-11-20\\", \\"transaction_time\\": \\"14:30\\", \\"recipient\\": \\"Pearl Society\\", \\"payer_name\\": \\"Asha Rao\\", \\"displayed_status\\": \\"SUCCESS\\", \\"confidence\\": {\\"amount\\": 0.98, \\"utr\\": 0.96}, \\"missing_fields\\": []}"
                      }]
                    }
                  }]
                }
                """);
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(resp);

        GeminiPaymentExtractor extractor = new GeminiPaymentExtractor(
                mapper, http, "test-key", "gemini-1.5-flash", "https://example.test");

        ExtractionOutcome outcome = extractor.extract(new byte[]{1, 2, 3}, "image/png", null);

        assertTrue(outcome.success());
        assertEquals("gemini-1.5-flash", extractor.modelName());
        assertEquals(0, new BigDecimal("3000.00").compareTo(outcome.result().amount()));
        assertEquals("TXN-99887766", outcome.result().utr());
        assertEquals(LocalDate.of(2026, 11, 20), outcome.result().transactionDate());
        assertEquals(0.96, outcome.result().confidence().get("utr"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void geminiPaymentExtractor_malformedJson_failsWithoutFabricatingData() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> resp = mock(HttpResponse.class);
        when(resp.statusCode()).thenReturn(200);
        when(resp.body()).thenReturn("""
                {"candidates":[{"content":{"parts":[{"text":"not-valid-json"}]}}]}
                """);
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(resp);

        GeminiPaymentExtractor extractor = new GeminiPaymentExtractor(
                mapper, http, "test-key", "gemini-1.5-flash", "https://example.test");

        ExtractionOutcome outcome = extractor.extract(new byte[]{1, 2, 3}, "image/png", null);

        assertFalse(outcome.success());
        assertNull(outcome.result());
        assertNotNull(outcome.failureReason());
    }

    @Test
    @SuppressWarnings("unchecked")
    void geminiPaymentExtractor_transientIoFailure_retriesAndFailsGracefully() throws Exception {
        HttpClient http = mock(HttpClient.class);
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new IOException("Read timed out"));

        GeminiHttpSupport support = new GeminiHttpSupport(
                mapper, http, "test-key", "gemini-1.5-flash", "https://example.test",
                5, 1, 10, 0L);
        GeminiPaymentExtractor extractor = new GeminiPaymentExtractor(mapper, support);

        ExtractionOutcome outcome = extractor.extract(new byte[]{1, 2, 3}, "image/png", null);

        assertFalse(outcome.success());
        assertTrue(outcome.failureReason().contains("unavailable") || outcome.failureReason().contains("timed out"));
        verify(http, times(2)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void geminiHttpSupport_rateLimitExceeded_blocksCallWithoutHttp() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> resp = mock(HttpResponse.class);
        when(resp.statusCode()).thenReturn(200);
        when(resp.body()).thenReturn("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{}\"}]}}]}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(resp);

        GeminiHttpSupport support = new GeminiHttpSupport(
                mapper, http, "test-key", "gemini-1.5-flash", "https://example.test",
                5, 0, 1, 0L);

        assertTrue(support.generateJson("test", java.util.Map.of()).success());
        GeminiHttpSupport.CallResult second = support.generateJson("test", java.util.Map.of());

        assertFalse(second.success());
        assertEquals(429, second.statusCode());
        verify(http, times(1)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }

    @Test
    void geminiMatchProposer_filtersHallucinatedIdsAndParsesValidProposals() {
        GeminiMatchProposer proposer = new GeminiMatchProposer(
                mapper, mock(HttpClient.class), "test-key", "gemini-1.5-flash", "https://example.test");

        List<CandidateSubmission> subs = List.of(
                new CandidateSubmission(10L, "TXN12345678", new BigDecimal("3000.00"), LocalDate.of(2026, 11, 20), "Asha"));
        List<CandidateBankTx> banks = List.of(
                new CandidateBankTx(50L, "TXN12345678", new BigDecimal("3000.00"), LocalDate.of(2026, 11, 20), "Asha"));

        String json = """
                {
                  "proposals": [
                    {"submission_id": 10, "bank_transaction_id": 50, "confidence": 0.96, "rationale": "Exact UTR and amount"},
                    {"submission_id": 999, "bank_transaction_id": 50, "confidence": 0.99, "rationale": "Cross-society or unknown ID"}
                  ]
                }
                """;

        ProposalOutcome outcome = proposer.parseProposalsJson(json, subs, banks);

        assertTrue(outcome.invoked());
        assertEquals(1, outcome.proposals().size());
        assertEquals(10L, outcome.proposals().getFirst().submissionId());
        assertEquals(50L, outcome.proposals().getFirst().bankTransactionId());
        assertEquals(1, outcome.warnings().size());
    }
}
