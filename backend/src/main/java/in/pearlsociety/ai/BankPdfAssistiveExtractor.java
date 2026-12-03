package in.pearlsociety.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.pearlsociety.ai.GeminiHttpSupport.CallResult;
import in.pearlsociety.payment.UtrNormalizer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Gemini parser for ambiguous/unstructured bank statement PDF lines.
 * Never invents transactions: only rows with strict structured JSON, valid UTR/amount/date,
 * {@code is_credit=true}, and {@code confidence >= 0.85} are accepted; all others are flagged for manual review.
 */
@Component
public class BankPdfAssistiveExtractor {
    public static final double MIN_ASSISTIVE_CONFIDENCE = 0.85;

    private static final String SYSTEM_PROMPT = """
            You are assisting a deterministic bank statement parser for Pearl Society.
            Below are ambiguous text lines from a society's bank statement PDF.
            For each line, extract ONLY clearly stated incoming credit fields. Never invent or guess a UTR, amount, or date.
            If a line is a debit/withdrawal, set "is_credit": false.
            If any field is uncertain, set it to null and "confidence": 0.0.
            Return raw JSON matching this schema:
            {
              "rows": [
                {
                  "line_number": integer,
                  "page_number": integer or null,
                  "is_credit": boolean,
                  "utr": string or null,
                  "amount": number or null,
                  "transaction_date": "YYYY-MM-DD" or null,
                  "payer_name": string or null,
                  "narration": string or null,
                  "confidence": number
                }
              ]
            }
            """;

    public record AmbiguousLine(int lineNumber, String text, Integer pageNumber) {
        public AmbiguousLine(int lineNumber, String text) {
            this(lineNumber, text, null);
        }
    }

    public record AssistiveRow(
            int lineNumber,
            Integer pageNumber,
            String rawUtr,
            String normalizedUtr,
            BigDecimal amount,
            LocalDate transactionDate,
            String payerName,
            String narration,
            double confidence,
            String rawText) {
        public AssistiveRow(int lineNumber, String rawUtr, String normalizedUtr,
                            BigDecimal amount, LocalDate transactionDate, String rawText) {
            this(lineNumber, null, rawUtr, normalizedUtr, amount, transactionDate, null, rawText, 1.0, rawText);
        }
    }

    public record AssistiveOutcome(
            boolean invoked,
            String modelUsed,
            List<AssistiveRow> acceptedCredits,
            List<String> warnings) {}

    private final ObjectMapper objectMapper;
    private final GeminiHttpSupport support;

    @Autowired
    public BankPdfAssistiveExtractor(
            ObjectMapper objectMapper,
            @Value("${pearl.ai.gemini-api-key:}") String apiKey,
            @Value("${pearl.ai.gemini-model:gemini-3.5-flash-lite}") String model,
            @Value("${pearl.ai.gemini-endpoint:https://generativelanguage.googleapis.com/v1beta}") String endpoint,
            @Value("${pearl.ai.gemini-timeout-seconds:25}") int timeoutSeconds,
            @Value("${pearl.ai.gemini-max-retries:2}") int maxRetries,
            @Value("${pearl.ai.gemini-rate-limit-per-minute:30}") int rateLimitPerMinute) {
        this(objectMapper, new GeminiHttpSupport(
                objectMapper,
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(),
                apiKey, model, endpoint, timeoutSeconds, maxRetries, rateLimitPerMinute, 250L));
    }

    BankPdfAssistiveExtractor(ObjectMapper objectMapper, HttpClient httpClient, String apiKey, String model, String endpoint) {
        this(objectMapper, new GeminiHttpSupport(
                objectMapper, httpClient, apiKey, model, endpoint, 25, 1, 60, 0L));
    }

    BankPdfAssistiveExtractor(ObjectMapper objectMapper, GeminiHttpSupport support) {
        this.objectMapper = objectMapper;
        this.support = support;
    }

    public boolean isConfigured() {
        return support.isConfigured();
    }

    public String modelName() {
        return support.model();
    }

    public AssistiveOutcome parseAmbiguousLines(List<AmbiguousLine> lines) {
        if (lines == null || lines.isEmpty()) {
            return new AssistiveOutcome(false, null, List.of(), List.of());
        }
        if (!support.isConfigured()) {
            return new AssistiveOutcome(false, null, List.of(),
                    List.of("Ambiguous PDF lines require manual review (assistive AI parser not configured)"));
        }
        StringBuilder sb = new StringBuilder(SYSTEM_PROMPT).append("\nLines:\n");
        for (AmbiguousLine l : lines) {
            sb.append(l.lineNumber());
            if (l.pageNumber() != null) {
                sb.append(" (page ").append(l.pageNumber()).append(')');
            }
            sb.append(": ").append(l.text()).append('\n');
        }

        Map<String, Object> body = Map.of(
                "contents", List.of(Map.of(
                        "role", "user",
                        "parts", List.of(Map.of("text", sb.toString())))),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json"));

        CallResult call = support.generateJson("bank_pdf_assistive_parse", body);
        if (!call.success()) {
            return new AssistiveOutcome(true, support.model(), List.of(),
                    List.of("Assistive PDF parser unavailable (" + call.failureReason() + "); ambiguous lines flagged for manual review"));
        }
        return validateResponseJson(call.text(), lines);
    }

    AssistiveOutcome validateResponseJson(String rawJson, List<AmbiguousLine> inputLines) {
        List<AssistiveRow> accepted = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Map<Integer, AmbiguousLine> lineByNumber = inputLines.stream()
                .collect(Collectors.toMap(AmbiguousLine::lineNumber, l -> l, (a, b) -> a));
        Set<Integer> validLineNumbers = lineByNumber.keySet();

        try {
            JsonNode root = objectMapper.readTree(rawJson);
            JsonNode rowsNode = root.path("rows");
            if (!rowsNode.isArray()) {
                return new AssistiveOutcome(true, support.model(), List.of(),
                        List.of("Assistive PDF parser returned invalid schema; ambiguous lines flagged for manual review"));
            }

            for (JsonNode row : rowsNode) {
                int lineNum = row.path("line_number").asInt(-1);
                if (!validLineNumbers.contains(lineNum)) {
                    continue;
                }
                if (!row.path("is_credit").asBoolean(false)) {
                    continue;
                }
                double confidence = Math.max(0.0, Math.min(1.0, row.path("confidence").asDouble(0.0)));
                String rawUtr = textOrNull(row, "utr");
                String normUtr = UtrNormalizer.normalize(rawUtr);
                BigDecimal amount = row.hasNonNull("amount") && row.get("amount").isNumber()
                        ? row.get("amount").decimalValue() : null;
                LocalDate date = null;
                if (row.hasNonNull("transaction_date")) {
                    try { date = LocalDate.parse(row.get("transaction_date").asText().trim()); } catch (Exception ignored) {}
                }

                if (confidence < MIN_ASSISTIVE_CONFIDENCE
                        || !UtrNormalizer.isValidLength(normUtr)
                        || amount == null || amount.compareTo(BigDecimal.ZERO) <= 0
                        || date == null) {
                    warnings.add("PDF line " + lineNum + ": assistive parser output uncertain or incomplete; flagged for manual review");
                    continue;
                }

                AmbiguousLine src = lineByNumber.get(lineNum);
                Integer pageNum = row.hasNonNull("page_number") && row.get("page_number").isInt()
                        ? Integer.valueOf(row.get("page_number").asInt())
                        : src.pageNumber();
                String payer = textOrNull(row, "payer_name");
                String narration = textOrNull(row, "narration");
                if (narration == null) {
                    narration = src.text();
                }

                accepted.add(new AssistiveRow(
                        lineNum, pageNum, rawUtr, normUtr, amount, date, payer, narration, confidence, src.text()));
            }
        } catch (Exception e) {
            warnings.add("Assistive PDF parser returned unparseable JSON; ambiguous lines flagged for manual review");
        }
        return new AssistiveOutcome(true, support.model(), accepted, warnings);
    }

    private static String textOrNull(JsonNode node, String field) {
        if (!node.hasNonNull(field)) return null;
        String val = node.get(field).asText().trim();
        return val.isEmpty() ? null : val;
    }
}
