package com.example.notifications.channel;

// Shared with RecipientFormatValidator so a marker recipient bypasses per-channel format
// rules (a phone-number-shaped SMS recipient can't otherwise embed a readable test marker).
public final class FailureMarkers {

    public static final String TRANSIENT = "failtransient";
    public static final String PERMANENT = "failpermanent";

    private FailureMarkers() {
    }

    public static boolean isMarked(String recipient) {
        String lower = recipient.toLowerCase();
        return lower.contains(TRANSIENT) || lower.contains(PERMANENT);
    }
}
