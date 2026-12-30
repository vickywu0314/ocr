package com.ocrservice.api;

public record ApiResponse<T>(ErrorCode code, String message, String requestId, T data) {

    public static <T> ApiResponse<T> ok(String requestId, T data) {
        return new ApiResponse<>(ErrorCode.OK, "", requestId, data);
    }

    public static ApiResponse<Void> error(ErrorCode code, String message, String requestId) {
        return new ApiResponse<>(code, message, requestId, null);
    }
}
