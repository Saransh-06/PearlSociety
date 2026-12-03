package in.pearlsociety.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.pearlsociety.ai.GeminiHttpSupport.CallResult;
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
 * Gemini AI match proposer: compares a society's candidate unconsumed bank transactions against
 * eligible resident submissions and proposes likely pairs.
 * <p>
 * Gemini only proposes candidates; the backend validates every proposal strictly against
 * normalized UTR equality, amount, date tolerance, society scope, duplicates, and unconsumed state
 * before any {@code admin_approval_requests} row is created.
 */
@Component
public class GeminiMatchProposer {
    public static final double MIN_PROPOSAL_CONFIDENCE = 0.70;

    private static final String SYSTEM_PROMPT = """
            You are a reconciliation assistant for Pearl Society.
            Compare the society's unconsumed incoming bank transactions against the society's pending resident payment submissions.
            Propose likely matching pairs ONLY when UTR, amount, and date align.
            Never invent IDs. Never propose a pair across unrelated UTRs or mismatched amounts.
            Return raw JSON matching this schema exactly:
            {
              "proposals": [
                {
                  "submission_id": integer,
                  "bank_transaction_id": integer,
                  "confidence": number,
                  "rationale": string
                }
              ]
            }
            """;

    public record CandidateSubmission(
            long submissionId,
            String normalizedUtr,
            BigDecimal amount,
            LocalDate transactionDate,
            String payerName) {}

    public record CandidateBankTx(
            long bankTransactionId,
            String normalizedUtr,
            BigDecimal amount,
            LocalDate transactionDate,
            String payerName) {}

    public record ProposedPair(
            long submissionId,
            long bankTransactionId,
            double confidence,
            String rationale) {}

    public record ProposalOutcome(
            boolean invoked,
            String modelUsed,
            List<ProposedPair> proposals,
            List<String> warnings) {}

    private final ObjectMapper objectMapper;
    private final GeminiHttpSupport support;

    @Autowired
    public GeminiMatchProposer(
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

    GeminiMatchProposer(ObjectMapper objectMapper, HttpClient httpClient, String apiKey, String model, String endpoint) {
        this(objectMapper, new GeminiHttpSupport(
                objectMapper, httpClient, apiKey, model, endpoint, 25, 1, 60, 0L));
    }

    GeminiMatchProposer(ObjectMapper objectMapper, GeminiHttpSupport support) {
        this.objectMapper = objectMapper;
        this.support = support;
    }

    public boolean isConfigured() {
        return support.isConfigured();
    }

    public ProposalOutcome proposeMatches(List<CandidateSubmission> submissions, List<CandidateBankTx> bankTransactions) {
        if (submissions == null || submissions.isEmpty() || bankTransactions == null || bankTransactions.isEmpty()) {
            return new ProposalOutcome(false, null, List.of(), List.of());
        }
        if (!support.isConfigured()) {
            return new ProposalOutcome(false, null, List.of(), List.of());
        }

        try {
            String inputJson = objectMapper.writeValueAsString(Map.of(
                    "submissions", submissions,
                    "bank_transactions", bankTransactions));

            Map<String, Object> body = Map.of(
                    "contents", List.of(Map.of(
                            "role", "user",
                            "parts", List.of(
                                    Map.of("text", SYSTEM_PROMPT + "\nCandidates:\n" + inputJson)))),
                    "generationConfig", Map.of(
                            "responseMimeType", "application/json"));

            CallResult call = support.generateJson("match_proposal", body);
            if (!call.success()) {
                return new ProposalOutcome(true, support.model(), List.of(),
                        List.of("AI match proposer unavailable (" + call.failureReason() + "); deterministic backend validation used"));
            }
            return parseProposalsJson(call.text(), submissions, bankTransactions);
        } catch (Exception e) {
            return new ProposalOutcome(true, support.model(), List.of(),
                    List.of("AI match proposer failed; deterministic backend validation used"));
        }
    }

    ProposalOutcome parseProposalsJson(
            String rawJson,
            List<CandidateSubmission> submissions,
            List<CandidateBankTx> bankTransactions) {
        Set<Long> validSubIds = submissions.stream().map(CandidateSubmission::submissionId).collect(Collectors.toSet());
        Set<Long> validBankIds = bankTransactions.stream().map(CandidateBankTx::bankTransactionId).collect(Collectors.toSet());
        List<ProposedPair> proposals = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        try {
            JsonNode root = objectMapper.readTree(rawJson);
            JsonNode arr = root.path("proposals");
            if (!arr.isArray()) {
                return new ProposalOutcome(true, support.model(), List.of(),
                        List.of("AI match proposer returned invalid schema; deterministic backend validation used"));
            }
            for (JsonNode item : arr) {
                if (!item.hasNonNull("submission_id") || !item.hasNonNull("bank_transaction_id")) {
                    continue;
                }
                long subId = item.get("submission_id").asLong(-1);
                long bankId = item.get("bank_transaction_id").asLong(-1);
                if (!validSubIds.contains(subId) || !validBankIds.contains(bankId)) {
                    warnings.add("Ignored AI match proposal referencing unknown submission or bank transaction ID");
                    continue;
                }
                double conf = Math.max(0.0, Math.min(1.0, item.path("confidence").asDouble(0.0)));
                String rationale = item.hasNonNull("rationale") ? item.get("rationale").asText().trim() : "";
                if (rationale.length() > 480) {
                    rationale = rationale.substring(0, 480);
                }
                proposals.add(new ProposedPair(subId, bankId, conf, rationale));
            }
        } catch (Exception e) {
            warnings.add("AI match proposer returned unparseable JSON; deterministic backend validation used");
        }
        return new ProposalOutcome(true, support.model(), proposals, warnings);
    }
}
