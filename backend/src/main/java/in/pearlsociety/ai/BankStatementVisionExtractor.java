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
 * Gemini multimodal extractor for bank statements (scanned PDFs, screenshots) and single-transaction
 * records (UPI / PhonePe / GPay / Paytm receipts).
 * Never invents or guesses missing fields: unreadable/absent values are returned as missing so the
 * admin can review and complete staged candidate rows before confirmation.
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
            You are a financial document extraction assistant for Pearl Society.
            Examine ONLY the attached document (bank statement PDF/image OR single-transaction UPI/bank receipt).
            Classify "document_type" as "bank_statement" (multi-row statement) or "transaction_receipt" (single payment/UPI record).
            For a single-transaction receipt, return 1 item in "rows". For a statement, return 1 item per visible transaction.
            Never guess, estimate, or invent any UTR, amount, or date, and never infer a date from a transaction ID.
            If any field is missing or unreadable, set it to null.
            Mark "direction" as "credit" (incoming deposit/received), "debit" (outgoing withdrawal/charge), or "unknown".
            Return raw JSON matching this schema exactly:
            {
              "document_type": "bank_statement" | "transaction_receipt",
              "rows": [
                {
                  "row_number": integer,
                  "page_number": integer or null,
                  "transaction_date": "YYYY-MM-DD" or null,
                  "transaction_time": "HH:MM" or null,
                  "amount": number or null,
                  "currency": "INR" or string or null,
                  "direction": "credit" | "debit" | "unknown",
                  "utr": string or null,
                  "narration": string or null,
                  "payer_name": string or null,
                  "payment_app": string or null,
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
            String paymentApp,
            String direction,
            String recordType,
            String extractionStatus,
            List<String> missingFields,
            double confidence,
            String rawText) {}

    public record VisionOutcome(
            boolean invoked,
            boolean aiUnavailable,
            String geminiStatus,
            String geminiErrorCategory,
            String modelUsed,
            String documentType,
            int totalRowsObserved,
            int rowsSkippedDebit,
            int rowsFailed,
            List<VisionRow> acceptedCredits,
            List<String> warnings) {
        public VisionOutcome(
                boolean invoked,
                boolean aiUnavailable,
                String modelUsed,
                String documentType,
                int totalRowsObserved,
                int rowsSkippedDebit,
                int rowsFailed,
                List<VisionRow> acceptedCredits,
                List<String> warnings) {
            this(invoked, aiUnavailable,
                    invoked ? (aiUnavailable ? "failed" : "succeeded") : (aiUnavailable ? "disabled" : "not_needed"),
                    null, modelUsed, documentType, totalRowsObserved, rowsSkippedDebit, rowsFailed,
                    acceptedCredits, warnings);
        }
    }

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
            return new VisionOutcome(false, false, null, "unreadable", 0, 0, 0, List.of(),
                    List.of("Unsupported file type for vision extraction: " + mimeType));
        }
        if (!extractionEnabled) {
            return new VisionOutcome(false, true, "disabled", "disabled", null, "unreadable", 0, 0, 0, List.of(),
                    List.of("AI extraction is disabled; upload a CSV, XLSX, or text-based PDF instead."));
        }
        if (!support.isConfigured()) {
            return new VisionOutcome(false, true, "not_configured", "not_configured", null, "unreadable", 0, 0, 0, List.of(),
                    List.of("AI extraction is unavailable (GEMINI_API_KEY not configured); upload a CSV, XLSX, or text-based PDF instead."));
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
            String errCat = call.statusCode() > 0 ? "http_" + call.statusCode() : "transport_or_timeout";
            return new VisionOutcome(true, true, "failed", errCat, support.model(), "unreadable", 0, 0, 0, List.of(),
                    List.of(call.failureReason() + "; upload a CSV, XLSX, or text-based PDF instead."));
        }

        try {
            JsonNode root = objectMapper.readTree(call.text());
            String docTypeRaw = textOrNull(root.get("document_type"));
            String documentType = "transaction_receipt".equalsIgnoreCase(docTypeRaw)
                    ? "transaction_receipt"
                    : "bank_statement";
            String defaultRecordType = "transaction_receipt".equals(documentType)
                    ? "transaction_receipt"
                    : "statement_row";

            JsonNode rowsNode = root.path("rows");
            if (!rowsNode.isArray()) {
                return new VisionOutcome(true, false, support.model(), documentType, 0, 0, 0, List.of(),
                        List.of("AI extraction returned invalid structure; upload CSV/XLSX or review manually."));
            }

            List<VisionRow> candidates = new ArrayList<>();
            List<String> warnings = new ArrayList<>();
            int observed = 0;
            int skippedDebit = 0;
            int failed = 0;

            for (JsonNode node : rowsNode) {
                observed++;
                int rowNum = node.path("row_number").asInt(observed);
                Integer pageNum = node.hasNonNull("page_number") ? node.path("page_number").asInt() : null;
                String directionRaw = textOrNull(node.get("direction"));
                String dirNorm = directionRaw != null ? directionRaw.trim().toLowerCase(Locale.ROOT) : "unknown";
                if (!dirNorm.equals("credit") && !dirNorm.equals("debit")) {
                    dirNorm = "unknown";
                }

                if ("debit".equals(dirNorm) && "bank_statement".equals(documentType)) {
                    skippedDebit++;
                    continue;
                }

                double confidence = node.path("confidence").asDouble(0.0);
                String rawUtr = textOrNull(node.get("utr"));
                String normalizedUtr = UtrNormalizer.normalize(rawUtr);
                boolean validUtr = UtrNormalizer.isValidLength(normalizedUtr);
                BigDecimal amount = parsePositiveAmount(node.get("amount"));
                LocalDate txDate = parseStrictIsoDate(textOrNull(node.get("transaction_date")));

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
                String paymentApp = textOrNull(node.get("payment_app"));
                if (paymentApp != null && paymentApp.length() > 100) paymentApp = paymentApp.substring(0, 100);

                if (!validUtr && amount == null && txDate == null && payer == null && narration == null) {
                    failed++;
                    warnings.add("Row " + rowNum + ": no readable transaction fields found");
                    continue;
                }

                List<String> missingFields = new ArrayList<>();
                if (!validUtr) missingFields.add("utr");
                if (amount == null) missingFields.add("amount");
                if (txDate == null) missingFields.add("transaction_date");
                if (!"credit".equals(dirNorm)) missingFields.add("direction");
                if (confidence < MIN_CONFIDENCE) missingFields.add("low_confidence");

                String extractionStatus = missingFields.isEmpty() ? "extracted" : "needs_review";
                if (!missingFields.isEmpty()) {
                    warnings.add("Row " + rowNum + ": staged for admin review (needs: " + String.join(", ", missingFields) + ")");
                }

                String rawText = narration != null ? narration : ((rawUtr != null ? rawUtr : "receipt") + (amount != null ? " " + amount : ""));
                candidates.add(new VisionRow(
                        rowNum,
                        pageNum,
                        rawUtr != null ? rawUtr.trim() : null,
                        validUtr ? normalizedUtr : null,
                        amount,
                        currency,
                        txDate,
                        payer,
                        narration,
                        paymentApp,
                        dirNorm,
                        defaultRecordType,
                        extractionStatus,
                        missingFields,
                        confidence,
                        rawText));
            }

            if (candidates.isEmpty() && warnings.isEmpty()) {
                warnings.add("No transaction candidates were detected in this file.");
            }

            return new VisionOutcome(true, false, "succeeded", null, support.model(), documentType, observed, skippedDebit, failed, candidates, warnings);
        } catch (Exception e) {
            return new VisionOutcome(true, false, "failed", "invalid_json", support.model(), "unreadable", 0, 0, 0, List.of(),
                    List.of("AI extraction returned unparseable JSON; upload CSV/XLSX or review manually."));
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
