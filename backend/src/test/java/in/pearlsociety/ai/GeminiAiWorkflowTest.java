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

    @Test
    @SuppressWarnings("unchecked")
    void geminiPaymentExtractor_strictSchemaStringAmountAndConfidence_parsesAndOmitsRawJson() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> resp = mock(HttpResponse.class);
        when(resp.statusCode()).thenReturn(200);
        when(resp.body()).thenReturn("""
                {
                  "candidates": [{
                    "content": {
                      "parts": [{
                        "text": "{\\"utr\\": \\"UTR-44556677\\", \\"amount\\": \\"2500.50\\", \\"transaction_date\\": \\"2026-11-25\\", \\"confidence\\": \\"high\\"}"
                      }]
                    }
                  }]
                }
                """);
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(resp);

        GeminiPaymentExtractor extractor = new GeminiPaymentExtractor(
                mapper, http, "test-key", "gemini-1.5-flash", "https://example.test");

        ExtractionOutcome outcome = extractor.extract(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47}, "image/png", "ignored hint");

        assertTrue(outcome.success());
        assertEquals("UTR-44556677", outcome.result().utr());
        assertEquals(0, new BigDecimal("2500.50").compareTo(outcome.result().amount()));
        assertEquals(LocalDate.of(2026, 11, 25), outcome.result().transactionDate());
        assertTrue(outcome.result().confidence().get("overall") >= 0.9);
        assertNull(outcome.result().rawResponseJson());
    }

    @Test
    void geminiPaymentExtractor_missingFields_returnsNullsAndMissingList() {
        GeminiPaymentExtractor extractor = new GeminiPaymentExtractor(
                mapper, mock(HttpClient.class), "test-key", "gemini-1.5-flash", "https://example.test");

        ExtractionOutcome outcome = extractor.parseStructuredJson("""
                {"utr": null, "amount": "1500.00", "transaction_date": null, "confidence": "low"}
                """);

        assertTrue(outcome.success());
        assertNull(outcome.result().utr());
        assertEquals(0, new BigDecimal("1500.00").compareTo(outcome.result().amount()));
        assertNull(outcome.result().transactionDate());
        assertTrue(outcome.result().missingFields().containsAll(List.of("utr", "transaction_date")));
        assertTrue(outcome.result().confidence().get("overall") < 0.70);
    }

    @Test
    void geminiPaymentExtractor_invalidAmountOrInvalidIsoDate_failsSafely() {
        GeminiPaymentExtractor extractor = new GeminiPaymentExtractor(
                mapper, mock(HttpClient.class), "test-key", "gemini-1.5-flash", "https://example.test");

        ExtractionOutcome negAmt = extractor.parseStructuredJson("""
                {"utr": "TXN12345678", "amount": "-50.00", "transaction_date": "2026-11-20", "confidence": "high"}
                """);
        assertFalse(negAmt.success());

        ExtractionOutcome badAmt = extractor.parseStructuredJson("""
                {"utr": "TXN12345678", "amount": "not-a-decimal", "transaction_date": "2026-11-20", "confidence": "high"}
                """);
        assertFalse(badAmt.success());

        ExtractionOutcome badDate = extractor.parseStructuredJson("""
                {"utr": "TXN12345678", "amount": "100.00", "transaction_date": "2026-02-30", "confidence": "high"}
                """);
        assertFalse(badDate.success());
    }

    @Test
    void geminiPaymentExtractor_disabledFlag_blocksHttpAndMarksNotConfigured() {
        HttpClient http = mock(HttpClient.class);
        GeminiHttpSupport support = new GeminiHttpSupport(
                mapper, http, "test-key", "gemini-1.5-flash", "https://example.test", 5, 0, 10, 0L);
        GeminiPaymentExtractor extractor = new GeminiPaymentExtractor(mapper, support, false);

        assertFalse(extractor.isConfigured());
        ExtractionOutcome outcome = extractor.extract(new byte[]{1, 2, 3}, "image/png", null);

        assertFalse(outcome.success());
        verifyNoInteractions(http);
    }

    @Test
    void geminiPaymentExtractor_extractsPayerRecipientTimeAndPaymentApp() {
        GeminiPaymentExtractor extractor = new GeminiPaymentExtractor(
                mapper, mock(HttpClient.class), "test-key", "gemini-1.5-flash", "https://example.test");

        ExtractionOutcome outcome = extractor.parseStructuredJson("""
                {
                  "amount": "3250.00",
                  "utr": "UPI412345678901",
                  "transaction_date": "2026-12-01",
                  "transaction_time": "14:22",
                  "payer_name": "Rohan Mehta",
                  "recipient": "Pearl Society",
                  "payment_app": "Google Pay",
                  "confidence": "high"
                }
                """);

        assertTrue(outcome.success());
        assertEquals("Google Pay", outcome.result().paymentApp());
        assertEquals("Rohan Mehta", outcome.result().payerName());
        assertEquals("Pearl Society", outcome.result().recipient());
        assertEquals(java.time.LocalTime.of(14, 22), outcome.result().transactionTime());
    }

    @Test
    @SuppressWarnings("unchecked")
    void geminiPaymentExtractor_gemini35FlashLitePayload_omitsUnsupportedTemperatureAndUsesUserRole() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> resp = mock(HttpResponse.class);
        when(resp.statusCode()).thenReturn(200);
        when(resp.body()).thenReturn("""
                {"candidates":[{"content":{"parts":[{"text":"{\\"amount\\": 27.00, \\"utr\\": null, \\"transaction_date\\": null, \\"confidence\\": \\"low\\"}"}]}}]}
                """);
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(resp);

        GeminiPaymentExtractor extractor = new GeminiPaymentExtractor(
                mapper, http, "test-key", "gemini-3.5-flash-lite", "https://generativelanguage.googleapis.com/v1beta");
        ExtractionOutcome outcome = extractor.extract(new byte[]{1, 2, 3}, "image/png", null);

        assertTrue(outcome.success());
        assertEquals(0, new BigDecimal("27.00").compareTo(outcome.result().amount()));
        assertNull(outcome.result().utr());
        assertNull(outcome.result().transactionDate());

        org.mockito.ArgumentCaptor<HttpRequest> cap = org.mockito.ArgumentCaptor.forClass(HttpRequest.class);
        verify(http).send(cap.capture(), any());
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent",
                cap.getValue().uri().toString());
        assertEquals("test-key", cap.getValue().headers().firstValue("x-goog-api-key").orElse(null));

        java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate(4096);
        cap.getValue().bodyPublisher().orElseThrow().subscribe(new java.util.concurrent.Flow.Subscriber<>() {
            @Override public void onSubscribe(java.util.concurrent.Flow.Subscription s) { s.request(Long.MAX_VALUE); }
            @Override public void onNext(java.nio.ByteBuffer item) { buf.put(item); }
            @Override public void onError(Throwable t) {}
            @Override public void onComplete() {}
        });
        String sentJson = new String(buf.array(), 0, buf.position(), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(sentJson.contains("\"role\":\"user\""));
        assertTrue(sentJson.contains("\"responseMimeType\":\"application/json\""));
        assertFalse(sentJson.contains("\"temperature\""));
        assertFalse(sentJson.contains("\"topP\""));
        assertFalse(sentJson.contains("\"topK\""));
    }
}
