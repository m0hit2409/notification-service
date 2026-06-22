package com.example.notifications.template;

import java.util.Set;

public class MissingVariableException extends RuntimeException {

    private final Set<String> missing;

    public MissingVariableException(Set<String> missing) {
        super("Missing required template variables: " + missing);
        this.missing = missing;
    }

    public Set<String> getMissing() {
        return missing;
    }
}
