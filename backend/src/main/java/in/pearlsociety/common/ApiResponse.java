package in.pearlsociety.common;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * Standard API response envelope used by all endpoints.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(
        boolean success,
        T data,
        ApiError error,
        Meta meta
) {
    public record Meta(String requestId, Instant timestamp) {}
    public record ApiError(String code, String message, Object details) {}

    public static <T> ApiResponse<T> ok(T data, String requestId) {
        return new ApiResponse<>(true, data, null, new Meta(requestId, Instant.now()));
    }

    public static <T> ApiResponse<T> error(String code, String message, String requestId) {
        return new ApiResponse<>(false, null, new ApiError(code, message, null), new Meta(requestId, Instant.now()));
    }

    public static <T> ApiResponse<T> error(String code, String message, Object details, String requestId) {
        return new ApiResponse<>(false, null, new ApiError(code, message, details), new Meta(requestId, Instant.now()));
    }
}
