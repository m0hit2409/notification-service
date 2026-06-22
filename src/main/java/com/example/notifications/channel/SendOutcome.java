package com.example.notifications.channel;

public record SendOutcome(boolean success, FailureType failureType, String errorMessage) {

    public static SendOutcome ok() {
        return new SendOutcome(true, FailureType.NONE, null);
    }

    public static SendOutcome transientFailure(String errorMessage) {
        return new SendOutcome(false, FailureType.TRANSIENT, errorMessage);
    }

    public static SendOutcome permanentFailure(String errorMessage) {
        return new SendOutcome(false, FailureType.PERMANENT, errorMessage);
    }
}
