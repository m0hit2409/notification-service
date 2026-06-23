package com.example.notifications.template;

import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;

@Component
public class SimpleVariableTemplateRenderer implements TemplateRenderer {

    @Override
    public RenderedContent render(Template template, Map<String, String> variables) {
        Set<String> missing = new LinkedHashSet<>();
        String renderedSubject = substitute(template.getSubject(), variables, missing);
        String renderedBody = substitute(template.getBody(), variables, missing);
        if (!missing.isEmpty()) {
            throw new MissingVariableException(missing);
        }
        return new RenderedContent(renderedSubject, renderedBody);
    }

    private static String substitute(String text, Map<String, String> variables, Set<String> missing) {
        if (text == null) {
            return null;
        }
        Matcher matcher = VariableSyntax.matcher(text);
        StringBuilder result = new StringBuilder();
        int lastEnd = 0;
        while (matcher.find()) {
            result.append(text, lastEnd, matcher.start());
            String name = matcher.group(1);
            String value = variables.get(name);
            if (value == null) {
                missing.add(name);
            } else {
                result.append(value);
            }
            lastEnd = matcher.end();
        }
        result.append(text.substring(lastEnd));
        return result.toString();
    }
}
