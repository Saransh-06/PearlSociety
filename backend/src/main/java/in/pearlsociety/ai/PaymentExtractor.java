package in.pearlsociety.ai;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

public interface PaymentExtractor {
    ExtractionOutcome extract(byte[] fileBytes, String mimeType, String hintText);

    default boolean isConfigured() {
        return true;
    }

    default String modelName() {
        return null;
    }

    record ExtractionResult(
            BigDecimal amount,
            String utr,
            LocalDate transactionDate,
            LocalTime transactionTime,
            String recipient,
            String payerName,
            String displayedStatus,
            Map<String, Double> confidence,
            List<String> missingFields,
            String rawResponseJson,
            String paymentApp) {
        public ExtractionResult(
                BigDecimal amount,
                String utr,
                LocalDate transactionDate,
                LocalTime transactionTime,
                String recipient,
                String payerName,
                String displayedStatus,
                Map<String, Double> confidence,
                List<String> missingFields,
                String rawResponseJson) {
            this(amount, utr, transactionDate, transactionTime, recipient, payerName,
                    displayedStatus, confidence, missingFields, rawResponseJson, null);
        }
    }

    record ExtractionOutcome(boolean success, ExtractionResult result, String failureReason) {
        public static ExtractionOutcome ok(ExtractionResult result) {
            return new ExtractionOutcome(true, result, null);
        }

        public static ExtractionOutcome failure(String reason) {
            return new ExtractionOutcome(false, null, reason);
        }
    }
}
