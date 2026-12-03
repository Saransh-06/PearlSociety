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
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Gemini multimodal extractor for scanned/image-only bank statement PDFs and statement screenshots.
 * Never invents or guesses rows: only clearly visible incoming credit rows with valid UTR, positive amount,
 * parseable date, and confidence &gt;= {@link #MIN_CONFIDENCE} are accepted; debits are counted as skipped,
 * and ambiguous/incomplete credit rows are counted as failed with warnings.
 */
@Component
public class BankStatementVisionExtractor {

    public static final double MIN_CONFIDENCE = 0.70;
    private static final Set<String> SUPPORTED_MIME_TYPES = Set.of(
            "application/pdf", "image/png", "image/jpeg", "image/webp");
    private static final DateTimeFormatter STRICT_ISO_DATE = DateTimeFormatter
            .ofPattern("uuuu-MM-dd")
            .withResolverStyle(ResolverStyle.STRICT);

    private static final String SYSTEM_PROMPT = """
            You are a bank statement OCR assistant for Pearl Society.
            Examine ONLY the attached bank statement file (image or scanned PDF) and extract clearly visible transaction rows.
            Never guess, estimate, or invent any UTR, amount, date, or transaction. If a field is unreadable, set it to null.
            Mark "direction" strictly as "credit" for incoming deposits/receipts or "debit" for outgoing withdrawals/charges.
            Return raw JSON matching this schema exactly:
            {
              "rows": [
                {
                  "row_number": integer,
                  "page_number": integer or null,
                  "transaction_date": "YYYY-MM-DD" or null,
                  "amount": number or null,
                  "currency": "INR" or string or null,
                  "direction": "credit" | "debit" | "unknown",
                  "utr": string or null,
                  "narration": string or null,
                  "payer_name": string or null,
                  "confidence": number
                }
              ]
            }
            """;

    public record VisionRow(
            int rowNumber,
            Integer pageNumber,
            String rawUtr,
            String normalizedUtr,
            BigDecimal amount,
            String currency,
            LocalDate transactionDate,
            String payerName,
            String narration,
            double confidence,
            String rawText) {}

    public record VisionOutcome(
            boolean invoked,
            boolean aiUnavailable,
            String modelUsed,
            int totalRowsObserved,
            int rowsSkippedDebit,
            int rowsFailed,
            List<VisionRow> acceptedCredits,
            List<String> warnings) {}

    private final ObjectMapper objectMapper;
    private final GeminiHttpSupport support;
    private final boolean extractionEnabled;

    @Autowired
    public BankStatementVisionExtractor(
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

    public BankStatementVisionExtractor(ObjectMapper objectMapper, GeminiHttpSupport support, boolean extractionEnabled) {
        this.objectMapper = objectMapper;
        this.support = support;
        this.extractionEnabled = extractionEnabled;
    }

    public boolean isConfigured() {
        return extractionEnabled && support.isConfigured();
    }

    public String modelName() {
        return support.model();
    }

    public VisionOutcome extractStatement(byte[] fileBytes, String mimeType) {
        if (fileBytes == null || fileBytes.length == 0 || !SUPPORTED_MIME_TYPES.contains(mimeType)) {
            return new VisionOutcome(false, false, null, 0, 0, 0, List.of(),
                    List.of("Unsupported file type for vision statement extraction: " + mimeType));
        }
        if (!extractionEnabled) {
            return new VisionOutcome(false, true, null, 0, 0, 0, List.of(),
                    List.of("AI statement extraction is disabled; upload a CSV, XLSX, or text-based PDF instead."));
        }
        if (!support.isConfigured()) {
            return new VisionOutcome(false, true, null, 0, 0, 0, List.of(),
                    List.of("AI statement extraction is unavailable (GEMINI_API_KEY not configured); upload a CSV, XLSX, or text-based PDF instead."));
        }

        Map<String, Object> body = Map.of(
                "contents", List.of(Map.of(
                        "role", "user",
                        "parts", List.of(
                                Map.of("text", SYSTEM_PROMPT),
                                Map.of("inlineData", Map.of(
                                        "mimeType", mimeType,
                                        "data", Base64.getEncoder().encodeToString(fileBytes)))))),
                "generationConfig", Map.of(
                        "responseMimeType", "application/json"));

        CallResult call = support.generateJson("bank_statement_vision_extract", body);
        if (!call.success()) {
            return new VisionOutcome(true, true, support.model(), 0, 0, 0, List.of(),
                    List.of(call.failureReason() + "; upload a CSV, XLSX, or text-based PDF instead."));
        }

        try {
            JsonNode root = objectMapper.readTree(call.text());
            JsonNode rowsNode = root.path("rows");
            if (!rowsNode.isArray()) {
                return new VisionOutcome(true, false, support.model(), 0, 0, 0, List.of(),
                        List.of("AI statement extraction returned invalid structure; upload CSV/XLSX or review manually."));
            }

            List<VisionRow> accepted = new ArrayList<>();
            List<String> warnings = new ArrayList<>();
            int observed = 0;
            int skippedDebit = 0;
            int failed = 0;

            for (JsonNode node : rowsNode) {
                observed++;
                int rowNum = node.path("row_number").asInt(observed);
                Integer pageNum = node.hasNonNull("page_number") ? node.path("page_number").asInt() : null;
                String direction = textOrNull(node.get("direction"));
                String dirNorm = direction != null ? direction.trim().toLowerCase(Locale.ROOT) : "unknown";

                if ("debit".equals(dirNorm)) {
                    skippedDebit++;
                    continue;
                }
                if (!"credit".equals(dirNorm)) {
                    failed++;
                    warnings.add("Row " + rowNum + ": unclear credit/debit direction; skipped");
                    continue;
                }

                double confidence = node.path("confidence").asDouble(0.0);
                if (confidence < MIN_CONFIDENCE) {
                    failed++;
                    warnings.add("Row " + rowNum + ": low AI extraction confidence (" + confidence + ")");
                    continue;
                }

                String rawUtr = textOrNull(node.get("utr"));
                String normalizedUtr = UtrNormalizer.normalize(rawUtr);
                if (!UtrNormalizer.isValidLength(normalizedUtr)) {
                    failed++;
                    warnings.add("Row " + rowNum + ": missing or invalid UTR");
                    continue;
                }

                BigDecimal amount = parsePositiveAmount(node.get("amount"));
                if (amount == null) {
                    failed++;
                    warnings.add("Row " + rowNum + ": missing or non-positive amount");
                    continue;
                }

                LocalDate txDate = parseStrictIsoDate(textOrNull(node.get("transaction_date")));
                if (txDate == null) {
                    failed++;
                    warnings.add("Row " + rowNum + ": missing or invalid transaction date");
                    continue;
                }

                String currency = textOrNull(node.get("currency"));
                if (currency == null || currency.length() > 10) {
                    currency = "INR";
                } else {
                    currency = currency.toUpperCase(Locale.ROOT);
                }

                String payer = textOrNull(node.get("payer_name"));
                if (payer != null && payer.length() > 255) payer = payer.substring(0, 255);
                String narration = textOrNull(node.get("narration"));
                if (narration != null && narration.length() > 500) narration = narration.substring(0, 500);
                String rawText = narration != null ? narration : (rawUtr + " " + amount);

                accepted.add(new VisionRow(
                        rowNum, pageNum, rawUtr.trim(), normalizedUtr, amount, currency,
                        txDate, payer, narration, confidence, rawText));
            }

            if (accepted.isEmpty() && warnings.isEmpty()) {
                warnings.add("No incoming credit transactions with valid UTR, amount, and date were found in this file.");
            }

            return new VisionOutcome(true, false, support.model(), observed, skippedDebit, failed, accepted, warnings);
        } catch (Exception e) {
            return new VisionOutcome(true, false, support.model(), 0, 0, 0, List.of(),
                    List.of("AI statement extraction returned unparseable JSON; upload CSV/XLSX or review manually."));
        }
    }

    private static String textOrNull(JsonNode node) {
        if (node == null || node.isNull()) return null;
        String val = node.asText();
        return (val == null || val.isBlank() || "null".equalsIgnoreCase(val.trim())) ? null : val.trim();
    }

    private static BigDecimal parsePositiveAmount(JsonNode node) {
        if (node == null || node.isNull()) return null;
        try {
            BigDecimal val = node.isNumber() ? node.decimalValue() : new BigDecimal(node.asText().replaceAll(",", "").trim());
            return val.compareTo(BigDecimal.ZERO) > 0 ? val : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static LocalDate parseStrictIsoDate(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return LocalDate.parse(raw.trim(), STRICT_ISO_DATE);
        } catch (Exception e) {
            return null;
        }
    }
}
