package com.example.notifications.template;

import java.util.Map;

// Strategy: the variable-substitution algorithm is swappable without touching callers
public interface TemplateRenderer {

    RenderedContent render(Template template, Map<String, String> variables);
}
