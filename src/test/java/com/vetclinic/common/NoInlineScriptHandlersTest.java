package com.vetclinic.common;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Templates must not contain inline JavaScript (onclick="...", onsubmit="...", javascript: links, inline scripts). */
class NoInlineScriptHandlersTest {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates");
    private static final Pattern INLINE_HANDLER = Pattern.compile("\\son[a-z]+\\s*=", Pattern.CASE_INSENSITIVE);
    private static final Pattern INLINE_SCRIPT = Pattern.compile("<script(?![^>]*\\s(?:th:)?src\\s*=)[^>]*>", Pattern.CASE_INSENSITIVE);

    @Test
    void noTemplateUsesInlineHandlersOrInlineScripts() throws IOException {
        List<Path> templates;
        try (Stream<Path> files = Files.walk(TEMPLATES)) {
            templates = files.filter(p -> p.toString().endsWith(".html")).toList();
        }
        assertThat(templates).isNotEmpty();

        for (Path template : templates) {
            String html = Files.readString(template);
            assertThat(INLINE_HANDLER.matcher(html).find()).as("inline event handler in %s", template).isFalse();
            assertThat(INLINE_SCRIPT.matcher(html).find()).as("inline <script> in %s", template).isFalse();
            assertThat(html.toLowerCase(Locale.ROOT)).as("javascript: URL in %s", template)
                    .doesNotContain("javascript:");
        }
    }
}
