package in.pearlsociety.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;

/**
 * Shared Gemini REST transport with server-side key handling, request timeouts,
 * sliding-window rate limiting, transient-error retries, and secret-free usage logging.
 */
public class GeminiHttpSupport {
    private static final Logger log = LoggerFactory.getLogger(GeminiHttpSupport.class);

    public record CallResult(boolean success, String text, int statusCode, String failureReason) {
        public static CallResult ok(String text, int statusCode) {
            return new CallResult(true, text, statusCode, null);
        }

        public static CallResult failure(int statusCode, String reason) {
            return new CallResult(false, null, statusCode, reason);
        }
    }

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String apiKey;
    private final String model;
    private final String endpoint;
    private final int timeoutSeconds;
    private final int maxRetries;
    private final int rateLimitPerMinute;
    private final long retryBaseDelayMs;
    private final Deque<Long> requestTimestamps = new ArrayDeque<>();

    public GeminiHttpSupport(
            ObjectMapper objectMapper,
            HttpClient httpClient,
            String apiKey,
            String model,
            String endpoint,
            int timeoutSeconds,
            int maxRetries,
            int rateLimitPerMinute,
            long retryBaseDelayMs) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = (model == null || model.isBlank()) ? "gemini-3.5-flash-lite" : model.trim();
        this.endpoint = (endpoint == null || endpoint.isBlank())
                ? "https://generativelanguage.googleapis.com/v1beta"
                : endpoint.trim();
        this.timeoutSeconds = Math.max(2, timeoutSeconds);
        this.maxRetries = Math.max(0, maxRetries);
        this.rateLimitPerMinute = Math.max(1, rateLimitPerMinute);
        this.retryBaseDelayMs = Math.max(0, retryBaseDelayMs);
    }

    public boolean isConfigured() {
        return !apiKey.isBlank();
    }

    public String model() {
        return model;
    }

    public CallResult generateJson(String operation, Map<String, Object> requestBody) {
        if (!isConfigured()) {
            return CallResult.failure(0, "AI extraction provider key is not configured");
        }
        if (!tryAcquireRateSlot()) {
            log.warn("Gemini rate limit exceeded op={} model={} limitPerMin={}", operation, model, rateLimitPerMinute);
            return CallResult.failure(429, "AI service rate limit exceeded; routed to manual review");
        }

        String payload;
        try {
            payload = objectMapper.writeValueAsString(requestBody);
        } catch (Exception e) {
            return CallResult.failure(0, "Failed to serialize AI request");
        }

        String url = endpoint + "/models/" + model + ":generateContent";
        long startNs = System.nanoTime();
        int attempts = 0;

        while (true) {
            attempts++;
            try {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(url))
                        .timeout(Duration.ofSeconds(timeoutSeconds))
                        .header("Content-Type", "application/json")
                        .header("x-goog-api-key", apiKey)
                        .POST(HttpRequest.BodyPublishers.ofString(payload))
                        .build();

                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                int code = response.statusCode();
                long latencyMs = (System.nanoTime() - startNs) / 1_000_000;

                if (code >= 200 && code < 300) {
                    JsonNode root = objectMapper.readTree(response.body());
                    String text = extractCandidateText(root);
                    log.info("Gemini usage op={} model={} status={} attempts={} latencyMs={}",
                            operation, model, code, attempts, latencyMs);
                    if (text == null || text.isBlank()) {
                        return CallResult.failure(code, "AI service returned empty content");
                    }
                    return CallResult.ok(text, code);
                }

                if (isRetryableStatus(code) && attempts <= maxRetries) {
                    sleepBackoff(attempts);
                    continue;
                }

                log.warn("Gemini API error op={} model={} status={} attempts={} latencyMs={}",
                        operation, model, code, attempts, latencyMs);
                String reason = switch (code) {
                    case 404 -> "AI model unavailable (HTTP 404); verify GEMINI_MODEL configuration and review manually";
                    case 401, 403 -> "AI service authentication failed (HTTP " + code + "); verify GEMINI_API_KEY configuration and review manually";
                    case 429 -> "AI service rate limit exceeded (HTTP 429); routed to manual review";
                    default -> "AI service returned HTTP " + code;
                };
                return CallResult.failure(code, reason);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return CallResult.failure(0, "AI request interrupted");
            } catch (IOException ioe) {
                if (attempts <= maxRetries) {
                    try {
                        sleepBackoff(attempts);
                        continue;
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return CallResult.failure(0, "AI request interrupted");
                    }
                }
                long latencyMs = (System.nanoTime() - startNs) / 1_000_000;
                log.warn("Gemini transport failure op={} model={} attempts={} latencyMs={} error={}",
                        operation, model, attempts, latencyMs, ioe.getClass().getSimpleName());
                return CallResult.failure(0, "AI service unavailable or timed out");
            } catch (Exception e) {
                long latencyMs = (System.nanoTime() - startNs) / 1_000_000;
                log.warn("Gemini failure op={} model={} attempts={} latencyMs={} error={}",
                        operation, model, attempts, latencyMs, e.getClass().getSimpleName());
                return CallResult.failure(0, "AI service unavailable or unparseable");
            }
        }
    }

    private synchronized boolean tryAcquireRateSlot() {
        long now = System.currentTimeMillis();
        long cutoff = now - 60_000L;
        while (!requestTimestamps.isEmpty() && requestTimestamps.peekFirst() < cutoff) {
            requestTimestamps.pollFirst();
        }
        if (requestTimestamps.size() >= rateLimitPerMinute) {
            return false;
        }
        requestTimestamps.addLast(now);
        return true;
    }

    private static String extractCandidateText(JsonNode root) {
        JsonNode parts = root.path("candidates").path(0).path("content").path("parts");
        if (!parts.isArray() || parts.isEmpty()) {
            return null;
        }
        String fallback = null;
        for (JsonNode part : parts) {
            String t = part.path("text").asText(null);
            if (t == null || t.isBlank()) {
                continue;
            }
            if (!part.path("thought").asBoolean(false)) {
                return stripMarkdownJsonFence(t);
            }
            fallback = t;
        }
        return fallback != null ? stripMarkdownJsonFence(fallback) : null;
    }

    private static String stripMarkdownJsonFence(String raw) {
        String trimmed = raw.trim();
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            if (firstNewline > 0) {
                trimmed = trimmed.substring(firstNewline + 1);
            }
            if (trimmed.endsWith("```")) {
                trimmed = trimmed.substring(0, trimmed.length() - 3);
            }
        }
        return trimmed.trim();
    }

    private static boolean isRetryableStatus(int code) {
        return code == 429 || code == 500 || code == 502 || code == 503 || code == 504;
    }

    private void sleepBackoff(int attempt) throws InterruptedException {
        if (retryBaseDelayMs <= 0) return;
        long delay = retryBaseDelayMs * (1L << Math.min(attempt - 1, 3));
        Thread.sleep(delay);
    }
}
