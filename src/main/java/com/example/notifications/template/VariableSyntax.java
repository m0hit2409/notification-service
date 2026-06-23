package com.example.notifications.template;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Single owner of the {{var}} grammar. Template.extractVariableNames() (send-time validation)
// and SimpleVariableTemplateRenderer (send-time rendering) must agree on exactly the same syntax
// - if they ever drifted, a notification could pass validation and still throw
// MissingVariableException later in DispatchWorker, which treats that as "should never happen".
final class VariableSyntax {

    private static final Pattern PATTERN = Pattern.compile("\\{\\{\\s*([a-zA-Z0-9_]+)\\s*}}");

    private VariableSyntax() {
    }

    static Matcher matcher(String text) {
        return PATTERN.matcher(text);
    }
}
