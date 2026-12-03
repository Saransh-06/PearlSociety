package in.pearlsociety.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.pearlsociety.ai.GeminiHttpSupport.CallResult;
import in.pearlsociety.storage.FileSniffer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Gemini REST API extraction adapter. Never fabricates extraction data or falls back to demo values:
 * disabled feature flags, missing keys, timeouts, rate limits, HTTP failures, or invalid/unparseable JSON
 * all return {@link ExtractionOutcome#failure(String)} so the submission is routed to {@code pending_review}.
 */
@Component
public class GeminiPaymentExtractor implements PaymentExtractor {

    private static final Set<String> SUPPORTED_MIME_TYPES = Set.of(
            "image/png", "image/jpeg", "image/webp", "application/pdf");

    private static final DateTimeFormatter STRICT_ISO_DATE = DateTimeFormatter
            .ofPattern("uuuu-MM-dd")
            .withResolverStyle(ResolverStyle.STRICT);

    private static final String PROMPT = """
            You are an OCR extraction assistant for payment proofs.
            Examine ONLY the attached payment proof document (image or PDF) and extract clearly visible values.
            Never guess, estimate, or infer missing or unreadable values; return null for any field that is not clearly readable.
            Return raw JSON matching this schema exactly:
            {
              "amount": decimal string or null,
              "utr": string or null,
              "transaction_date": "YYYY-MM-DD" or null,
              "transaction_time": "HH:MM" or null,
              "payer_name": string or null,
              "recipient": string or null,
              "payment_app": string or null,
              "confidence": "low" | "medium" | "high"
            }
            """;

    private final ObjectMapper objectMapper;
    private final GeminiHttpSupport support;
    private final boolean extractionEnabled;

    @Autowired
    public GeminiPaymentExtractor(
            ObjectMapper objectMapper,
            @Value("${pearl.ai.gemini-extraction-enabled:true}") boolean extractionEnabled,
            @Value("${pearl.ai.gemini-api-key:}") String apiKey,
            @Value("${pearl.ai.gemini-model:gemini-3.5-flash-lite}") String model,
            @Value("${pearl.ai.gemini-endpoint:https://generativelanguage.googleapis.com/v1beta}") String endpoint,
            @Value("${pearl.ai.gemini-timeout-seconds:25}") int timeoutSeconds,
            @Value("${pearl.ai.gemini-max-retries:2}") int maxRetries,
            @Value("${pearl.ai.gemini-rate-limit-per-minute:30}") int rateLimitPerMinute) {
        this(objectMapper,
                new GeminiHttpSupport(
                        objectMapper,
                        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(),
                        apiKey, model, endpoint, timeoutSeconds, maxRetries, rateLimitPerMinute, 250L),
                extractionEnabled);
    }

    GeminiPaymentExtractor(ObjectMapper objectMapper, HttpClient httpClient, String apiKey, String model, String endpoint) {
        this(objectMapper, new GeminiHttpSupport(
                objectMapper, httpClient, apiKey, model, endpoint, 25, 1, 60, 0L), true);
    }

    GeminiPaymentExtractor(ObjectMapper objectMapper, GeminiHttpSupport support) {
        this(objectMapper, support, true);
    }

    GeminiPaymentExtractor(ObjectMapper objectMapper, GeminiHttpSupport support, boolean extractionEnabled) {
        this.objectMapper = objectMapper;
        this.support = support;
        this.extractionEnabled = extractionEnabled;
    }

    @Override
    public boolean isConfigured() {
        return extractionEnabled && support.isConfigured();
    }

    public boolean isExtractionEnabled() {
        return extractionEnabled;
    }

    @Override
    public String modelName() {
        return support.model();
    }

    @Override
    public ExtractionOutcome extract(byte[] fileBytes, String mimeType, String hintText) {
        if (!extractionEnabled) {
            return ExtractionOutcome.failure("AI extraction is turned off by configuration; manual review required");
        }
        if (!support.isConfigured()) {
            return ExtractionOutcome.failure("AI extraction unavailable (GEMINI_API_KEY not configured); manual review required");
        }
        if (fileBytes == null || fileBytes.length == 0 || fileBytes.length > FileSniffer.MAX_PROOF_BYTES) {
            return ExtractionOutcome.failure("Uploaded proof file size is invalid for AI extraction");
        }
        if (mimeType == null || !SUPPORTED_MIME_TYPES.contains(mimeType)) {
            return ExtractionOutcome.failure("Unsupported proof MIME type for AI extraction");
        }

        // Send only the uploaded proof document and extraction instructions (no resident/bank details).
        Map<String, Object> body = Map.of(
                "contents", List.of(Map.of(
                        "role", "user",
                        "parts", List.of(
                                Map.of("text", PROMPT),
                                Map.of("inlineData", Map.of(
                                        "mimeType", mimeType,
                                        "data", Base64.getEncoder().encodeToString(fileBytes)))))),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json"));

        CallResult call = support.generateJson("proof_extraction", body);
        if (!call.success()) {
            return ExtractionOutcome.failure(call.failureReason());
        }
        return parseStructuredJson(call.text());
    }

    ExtractionOutcome parseStructuredJson(String rawJson) {
        try {
            JsonNode node = objectMapper.readTree(rawJson);
            if (!node.isObject()) {
                return ExtractionOutcome.failure("AI extraction returned non-object JSON");
            }

            String utr = textOrNull(node, "utr");

            BigDecimal amount = null;
            if (node.hasNonNull("amount")) {
                amount = parseNonNegativeDecimal(node.get("amount"));
                if (amount == null) {
                    return ExtractionOutcome.failure("AI extraction returned invalid amount");
                }
            }

            LocalDate date = null;
            if (node.hasNonNull("transaction_date")) {
                String dateStr = textOrNull(node, "transaction_date");
                if (dateStr != null) {
                    date = parseStrictIsoDate(dateStr);
                    if (date == null) {
                        return ExtractionOutcome.failure("AI extraction returned invalid transaction_date");
                    }
                }
            }

            LocalTime time = parseTimeOrNull(textOrNull(node, "transaction_time"));
            String payerName = textOrNull(node, "payer_name");
            String recipient = textOrNull(node, "recipient");
            String paymentApp = textOrNull(node, "payment_app");
            String displayedStatus = textOrNull(node, "displayed_status");

            Map<String, Double> confidence = parseConfidence(node.path("confidence"));

            List<String> missing = new ArrayList<>();
            if (utr == null) missing.add("utr");
            if (amount == null) missing.add("amount");
            if (date == null) missing.add("transaction_date");

            // Never persist raw model output.
            return ExtractionOutcome.ok(new ExtractionResult(
                    amount, utr, date, time, recipient, payerName, displayedStatus, confidence, missing, null, paymentApp));
        } catch (Exception e) {
            return ExtractionOutcome.failure("AI extraction returned invalid JSON");
        }
    }

    private static BigDecimal parseNonNegativeDecimal(JsonNode amountNode) {
        try {
            BigDecimal value;
            if (amountNode.isNumber()) {
                value = amountNode.decimalValue();
            } else if (amountNode.isTextual()) {
                String raw = amountNode.asText().trim();
                if (raw.isEmpty()) return null;
                value = new BigDecimal(raw);
            } else {
                return null;
            }
            if (value.compareTo(BigDecimal.ZERO) < 0) {
                return null;
            }
            return value;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static LocalDate parseStrictIsoDate(String value) {
        try {
            return LocalDate.parse(value.trim(), STRICT_ISO_DATE);
        } catch (Exception e) {
            return null;
        }
    }

    private static LocalTime parseTimeOrNull(String value) {
        if (value == null) return null;
        try {
            return LocalTime.parse(value.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static Map<String, Double> parseConfidence(JsonNode confNode) {
        Map<String, Double> confidence = new LinkedHashMap<>();
        if (confNode.isTextual()) {
            double score = switch (confNode.asText().trim().toLowerCase(Locale.ROOT)) {
                case "high" -> 0.95;
                case "medium" -> 0.75;
                default -> 0.30;
            };
            confidence.put("utr", score);
            confidence.put("amount", score);
            confidence.put("date", score);
            confidence.put("overall", score);
            return confidence;
        }
        if (confNode.isObject()) {
            for (String key : List.of("amount", "utr", "date")) {
                if (confNode.hasNonNull(key) && confNode.get(key).isNumber()) {
                    confidence.put(key, Math.max(0.0, Math.min(1.0, confNode.get(key).asDouble())));
                }
            }
            if (!confidence.isEmpty()) {
                return confidence;
            }
        }
        // Unrecognized or missing confidence defaults to low so manual review is required.
        confidence.put("overall", 0.30);
        return confidence;
    }

    private static String textOrNull(JsonNode node, String field) {
        if (!node.hasNonNull(field)) return null;
        if (!node.get(field).isTextual()) return null;
        String val = node.get(field).asText().trim();
        return val.isEmpty() ? null : val;
    }
}
