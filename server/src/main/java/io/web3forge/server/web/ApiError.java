package io.web3forge.server.web;

/**
 * Uniform error payload returned by {@link GlobalExceptionHandler}.
 */
public record ApiError(String code, String message, long timestamp) {

    public static ApiError of(String code, String message) {
        return new ApiError(code, message, System.currentTimeMillis());
    }
}
