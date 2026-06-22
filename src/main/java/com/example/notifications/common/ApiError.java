package com.example.notifications.common;

import java.time.Instant;
import java.util.List;

public record ApiError(String code, String message, List<FieldError> fieldErrors, Instant timestamp) {

    public record FieldError(String field, String message) {
    }

    public static ApiError of(String code, String message) {
        return new ApiError(code, message, List.of(), Instant.now());
    }

    public static ApiError of(String code, String message, List<FieldError> fieldErrors) {
        return new ApiError(code, message, fieldErrors, Instant.now());
    }
}
