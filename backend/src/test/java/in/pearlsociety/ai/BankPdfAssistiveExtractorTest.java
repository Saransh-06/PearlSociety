package in.pearlsociety.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.pearlsociety.ai.BankPdfAssistiveExtractor.AmbiguousLine;
import in.pearlsociety.ai.BankPdfAssistiveExtractor.AssistiveOutcome;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class BankPdfAssistiveExtractorTest {

    private final BankPdfAssistiveExtractor extractor = new BankPdfAssistiveExtractor(
            new ObjectMapper(), mock(HttpClient.class), "test-key", "gemini-1.5-flash", "https://example.test");

    @Test
    void validateResponseJson_acceptsHighConfidenceCreditAndSkipsDebitsAndLowConfidence() {
        List<AmbiguousLine> inputs = List.of(
                new AmbiguousLine(4, "2026-11-18 UTR TXN12345678 incoming 3000"),
                new AmbiguousLine(5, "2026-11-18 debit 500"),
                new AmbiguousLine(6, "2026-11-18 blurry line")
        );
        String json = """
                {
                  "rows": [
                    {"line_number": 4, "is_credit": true, "utr": "txn-12345678", "amount": 3000.00, "transaction_date": "2026-11-18", "confidence": 0.94},
                    {"line_number": 5, "is_credit": false, "utr": "TXNDEBIT01", "amount": 500.00, "transaction_date": "2026-11-18", "confidence": 0.99},
                    {"line_number": 6, "is_credit": true, "utr": "TXNUNCERTAIN", "amount": 1000.00, "transaction_date": "2026-11-18", "confidence": 0.55},
                    {"line_number": 999, "is_credit": true, "utr": "TXNINVENTED1", "amount": 9999.00, "transaction_date": "2026-11-18", "confidence": 0.99}
                  ]
                }
                """;

        AssistiveOutcome outcome = extractor.validateResponseJson(json, inputs);

        assertTrue(outcome.invoked());
        assertEquals("gemini-1.5-flash", outcome.modelUsed());
        assertEquals(1, outcome.acceptedCredits().size());
        assertEquals("TXN12345678", outcome.acceptedCredits().getFirst().normalizedUtr());
        assertEquals(0, new BigDecimal("3000.00").compareTo(outcome.acceptedCredits().getFirst().amount()));
        assertEquals(LocalDate.of(2026, 11, 18), outcome.acceptedCredits().getFirst().transactionDate());
        assertEquals(1, outcome.warnings().size());
    }

    @Test
    void validateResponseJson_malformedJson_neverInventsTransactions() {
        AssistiveOutcome outcome = extractor.validateResponseJson("not-json", List.of(new AmbiguousLine(1, "row")));
        assertTrue(outcome.acceptedCredits().isEmpty());
        assertFalse(outcome.warnings().isEmpty());
    }
}
