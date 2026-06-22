package com.example.notifications.template;

import com.example.notifications.channel.Channel;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SimpleVariableTemplateRendererTest {

    private final SimpleVariableTemplateRenderer renderer = new SimpleVariableTemplateRenderer();

    @Test
    void substitutesAllVariablesInSubjectAndBody() {
        Template template = new Template(1L, "order-confirmation", Channel.EMAIL,
                "Order {{orderId}} confirmed", "Hi {{firstName}}, order {{orderId}} is on its way.");

        RenderedContent rendered = renderer.render(template, Map.of("orderId", "O1", "firstName", "Asha"));

        assertThat(rendered.subject()).isEqualTo("Order O1 confirmed");
        assertThat(rendered.body()).isEqualTo("Hi Asha, order O1 is on its way.");
    }

    @Test
    void throwsWithAllMissingVariableNamesWhenSeveralAreAbsent() {
        Template template = new Template(1L, "t", Channel.SMS, null, "{{a}} and {{b}}");

        assertThatThrownBy(() -> renderer.render(template, Map.of("a", "x")))
                .isInstanceOf(MissingVariableException.class)
                .satisfies(ex -> assertThat(((MissingVariableException) ex).getMissing()).containsExactly("b"));
    }

    @Test
    void textWithoutPlaceholdersPassesThroughUnchanged() {
        Template template = new Template(1L, "t", Channel.IN_APP, null, "no placeholders here");

        RenderedContent rendered = renderer.render(template, Map.of());

        assertThat(rendered.body()).isEqualTo("no placeholders here");
    }
}
