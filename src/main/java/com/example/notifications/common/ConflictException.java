package com.example.notifications.common;

// Well-formed input that conflicts with existing data or current resource state (-> HTTP 409)
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
