package com.example.notifications.notification;

import com.example.notifications.channel.FailureMarkers;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

@Component
@Order(2)
public class RecipientFormatValidator implements NotificationValidator {

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern PHONE = Pattern.compile("^\\+?[0-9]{7,15}$");

    @Override
    public void validate(NotificationValidationContext context) {
        String recipient = context.recipient();
        // A deliberate failure-injection marker isn't a real address - skip format rules so it
        // can be used to exercise retry/backoff on every channel, including digits-only SMS.
        if (FailureMarkers.isMarked(recipient)) {
            return;
        }
        boolean valid = switch (context.template().getChannel()) {
            case EMAIL -> EMAIL.matcher(recipient).matches();
            case SMS -> PHONE.matcher(recipient).matches();
            case PUSH, IN_APP -> !recipient.isBlank();
        };
        if (!valid) {
            throw new NotificationValidationException(
                    "Invalid recipient format for channel " + context.template().getChannel() + ": " + recipient);
        }
    }
}
