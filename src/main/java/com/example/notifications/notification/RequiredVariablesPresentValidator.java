package com.example.notifications.notification;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

@Component
@Order(1)
public class RequiredVariablesPresentValidator implements NotificationValidator {

    @Override
    public void validate(NotificationValidationContext context) {
        Map<String, String> supplied = context.variables() == null ? Map.of() : context.variables();
        Set<String> missing = new LinkedHashSet<>(context.template().extractVariableNames());
        missing.removeAll(supplied.keySet());
        if (!missing.isEmpty()) {
            throw new NotificationValidationException("Missing required template variables: " + missing);
        }
    }
}
