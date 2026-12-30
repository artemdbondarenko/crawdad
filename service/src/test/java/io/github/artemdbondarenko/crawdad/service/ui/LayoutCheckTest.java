package io.github.artemdbondarenko.crawdad.service.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * {@link LayoutCheck} against the shared layout fixtures and {@code protocol/schema/ui-layout.schema.json}
 * ({@code LAYOUT-2}, {@code LAYOUT-3}).
 */
class LayoutCheckTest {

    private static final Path EXAMPLES = Path.of("..", "protocol", "schema", "examples", "ui-layout");
    private static final Path SCHEMA = Path.of("..", "protocol", "schema", "ui-layout.schema.json");

    /** What JSON Schema does not express; only the code refuses these. */
    private static final Set<String> BEYOND_THE_SCHEMA = Set.of("duplicate-key.json", "five-levels.json",
            "sixty-five-nodes.json", "sixty-five-nodes-across-variants.json", "last-variant-with-media.json",
            "same-widget-twice.json", "same-widget-in-slot-and-screen.json", "same-widget-twice-in-a-screen.json",
            "same-widget-in-two-screen-slots.json", "same-column-twice.json", "one-of-missing-column.json");
    /** Not one JSON value: the schema is not asked about them. */
    private static final Set<String> NOT_JSON = Set.of("not-json.json", "trailing-tokens.json");

    private static Schema schema;

    @BeforeAll
    static void loadSchema() throws IOException {
        schema = SchemaRegistry.withDialect(Dialects.getDraft202012()).getSchema(Files.readString(SCHEMA));
    }

    static Stream<Path> valid() throws IOException {
        return fixtures("valid");
    }

    static Stream<Path> invalid() throws IOException {
        return fixtures("invalid");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("valid")
    @Tag("LAYOUT-2")
    @Tag("LAYOUT-3")
    void acceptsAValidLayoutThatAlsoPassesTheSchema(Path fixture) throws IOException {
        byte[] layout = Files.readAllBytes(fixture);

        assertThat(LayoutCheck.problem(layout)).isEmpty();
        assertThat(schema.validate(new String(layout, StandardCharsets.UTF_8), InputFormat.JSON)).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalid")
    @Tag("LAYOUT-2")
    @Tag("LAYOUT-3")
    void refusesAnInvalidLayoutWithAReason(Path fixture) throws IOException {
        assertThat(LayoutCheck.problem(Files.readAllBytes(fixture))).hasValueSatisfying(
                reason -> assertThat(reason).isNotBlank());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalid")
    @Tag("LAYOUT-2")
    void theSchemaRefusesEverythingItCanExpress(Path fixture) throws IOException {
        String name = fixture.getFileName().toString();
        if (NOT_JSON.contains(name)) {
            return;
        }
        boolean passes = schema.validate(Files.readString(fixture), InputFormat.JSON).isEmpty();

        assertThat(passes).as("the schema accepts it").isEqualTo(BEYOND_THE_SCHEMA.contains(name));
    }

    @Test
    @Tag("LAYOUT-3")
    @Tag("UIPKG-8")
    void namesThePlaceAndNeverAValueFromTheFile() throws IOException {
        assertThat(LayoutCheck.problem(Files.readAllBytes(EXAMPLES.resolve("invalid/unknown-widget.json"))))
                .contains("variants[0].root.slots[0].screens.chat[0] is not a widget the client has");
        assertThat(LayoutCheck.problem(Files.readAllBytes(EXAMPLES.resolve("invalid/bad-slot-name.json"))))
                .contains("variants[0].root.slots[0].slot is not a name of lowercase letters, digits and hyphens");
        assertThat(LayoutCheck.problem(Files.readAllBytes(EXAMPLES.resolve("invalid/unknown-top-key.json"))))
                .contains("the file has a key the format does not have");
    }

    @Test
    @Tag("LAYOUT-3")
    void refusesEachLimitWhereItIsPassed() throws IOException {
        assertThat(problemOf("five-levels")).contains(
                "variants[0].root.slots[0].regions[0].slots[0].regions[0].slots[0].regions[0].slots[0].regions[0]"
                        + " is deeper than 4 levels of regions");
        assertThat(problemOf("sixty-five-nodes")).contains("variants[0].root.slots[63] is past 64 regions and slots");
        assertThat(problemOf("sixty-five-nodes-across-variants"))
                .contains("variants[1].root.slots[31] is past 64 regions and slots");
        assertThat(problemOf("last-variant-with-media")).contains("variants[0] is the last variant and has media");
        assertThat(problemOf("same-widget-in-slot-and-screen"))
                .contains("variants[0] places a widget twice on the sub-screen chat");
        assertThat(problemOf("same-widget-twice")).contains("variants[0] places a widget twice");
        assertThat(problemOf("same-column-twice")).contains(
                "variants[0].root.slots[1].regions[0].slots[0].column is in the variant twice");
        assertThat(problemOf("folded-without-column")).contains(
                "variants[0].root.slots[0].folded is not true in a slot with a column");
        assertThat(problemOf("one-of-missing-column")).contains(
                "variants[0].one_of[1] is a column the variant does not have");
        assertThat(problemOf("one-of-one-column")).contains(
                "variants[0].one_of is not a list of 2 to 4 different columns");
    }

    private static Optional<String> problemOf(String fixture) throws IOException {
        return LayoutCheck.problem(Files.readAllBytes(EXAMPLES.resolve("invalid/" + fixture + ".json")));
    }

    private static Stream<Path> fixtures(String kind) throws IOException {
        try (Stream<Path> files = Files.list(EXAMPLES.resolve(kind))) {
            List<Path> sorted = files.filter(path -> path.toString().endsWith(".json")).sorted().toList();
            assertThat(sorted).as(kind).isNotEmpty();
            return sorted.stream();
        }
    }
}
