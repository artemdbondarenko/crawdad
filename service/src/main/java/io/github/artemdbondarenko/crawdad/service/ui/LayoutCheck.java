package io.github.artemdbondarenko.crawdad.service.ui;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks {@code layout.json} of a package against layout format 1 ({@code LAYOUT-2}) and the limits of
 * {@code LAYOUT-3}, as {@code protocol/schema/ui-layout.schema.json} and the client do. The reason names a place
 * in the file, such as {@code variants[0].root.slots[1]}, never a value from it: it goes to the log.
 */
public final class LayoutCheck {

    /** The widgets the client has ({@code PAGE-2}). */
    static final Set<String> WIDGETS = Set.of("title", "status", "new-chat", "pairing", "conversation", "mode",
            "composer", "chat-list", "chat-name", "pairing-request", "changes", "change", "changes-button");

    /** The parts of the page that fold ({@code LAYOUT-7}). */
    static final Set<String> COLUMNS = Set.of("chats", "chat", "changes", "file");

    static final int MAX_VARIANTS = 8;
    static final int MAX_LEVELS = 4;
    static final int MAX_NODES = 64;

    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]{0,31}");
    private static final Set<String> KINDS = Set.of("widgets", "regions", "screens");
    private static final Set<String> SCREENS = Set.of("pairing", "chat");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    /** A layout that is refused, with where and why. */
    private static final class Refused extends Exception {

        private static final long serialVersionUID = 1L;

        Refused(String reason) {
            super(reason, null, false, false);
        }
    }

    /** What one variant has: its columns, and its widgets on both sub-screens and on each of them alone. */
    private static final class Placed {

        private final Set<String> columns = new HashSet<>();
        private final List<String> both = new ArrayList<>();
        private final Map<String, List<String>> screens = Map.of("pairing", new ArrayList<>(), "chat",
                new ArrayList<>());
    }

    private int nodes;

    private LayoutCheck() {}

    /** Why {@code layout} is refused; empty when it is a valid layout. */
    public static Optional<String> problem(byte[] layout) {
        JsonNode root;
        try {
            root = JSON.readTree(layout);
        } catch (JacksonException e) {
            return Optional.of("not one JSON value");
        }
        try {
            new LayoutCheck().layout(root);
            return Optional.empty();
        } catch (Refused e) {
            return Optional.of(e.getMessage());
        }
    }

    private void layout(JsonNode root) throws Refused {
        object(root, "the file", Set.of("format", "variants"), Set.of("format", "variants"));
        JsonNode format = root.get("format");
        if (!format.isIntegralNumber() || format.asLong() != 1) {
            throw new Refused("format is not 1");
        }
        JsonNode variants = root.get("variants");
        if (!variants.isArray() || variants.isEmpty() || variants.size() > MAX_VARIANTS) {
            throw new Refused("variants is not a list of 1 to " + MAX_VARIANTS + " variants");
        }
        for (int i = 0; i < variants.size(); i++) {
            variant(variants.get(i), "variants[" + i + "]", i == variants.size() - 1);
        }
    }

    private void variant(JsonNode variant, String where, boolean last) throws Refused {
        object(variant, where, Set.of("media", "one_of", "root"), Set.of("root"));
        JsonNode media = variant.get("media");
        if (media != null && last) {
            throw new Refused(where + " is the last variant and has media");
        }
        if (media != null && !media.isString()) {
            throw new Refused(where + ".media is not text");
        }
        Placed placed = new Placed();
        region(variant.get("root"), where + ".root", 1, placed);
        unique(placed.both, placed.screens.get("pairing"), where, "pairing");
        unique(placed.both, placed.screens.get("chat"), where, "chat");
        if (variant.has("one_of")) {
            oneOf(variant.get("one_of"), where + ".one_of", placed.columns);
        }
    }

    private static void oneOf(JsonNode oneOf, String where, Set<String> columns) throws Refused {
        list(oneOf, where);
        Set<String> named = new HashSet<>();
        for (int i = 0; i < oneOf.size(); i++) {
            String column = column(oneOf.get(i), where + "[" + i + "]");
            if (!columns.contains(column)) {
                throw new Refused(where + "[" + i + "] is a column the variant does not have");
            }
            named.add(column);
        }
        if (named.size() < 2 || named.size() != oneOf.size()) {
            throw new Refused(where + " is not a list of 2 to 4 different columns");
        }
    }

    private static String column(JsonNode column, String where) throws Refused {
        if (!column.isString() || !COLUMNS.contains(column.stringValue())) {
            throw new Refused(where + " is not a column the format has");
        }
        return column.stringValue();
    }

    private void region(JsonNode region, String where, int level, Placed placed) throws Refused {
        if (level > MAX_LEVELS) {
            throw new Refused(where + " is deeper than " + MAX_LEVELS + " levels of regions");
        }
        object(region, where, Set.of("region", "slots"), Set.of("region", "slots"));
        count(where);
        name(region.get("region"), where + ".region");
        JsonNode slots = list(region.get("slots"), where + ".slots");
        for (int i = 0; i < slots.size(); i++) {
            slot(slots.get(i), where + ".slots[" + i + "]", level, placed);
        }
    }

    private void slot(JsonNode slot, String where, int level, Placed placed) throws Refused {
        object(slot, where, Set.of("slot", "column", "folded", "widgets", "regions", "screens"), Set.of("slot"));
        count(where);
        name(slot.get("slot"), where + ".slot");
        if (slot.has("column") && !placed.columns.add(column(slot.get("column"), where + ".column"))) {
            throw new Refused(where + ".column is in the variant twice");
        }
        if (slot.has("folded") && !(slot.has("column") && slot.get("folded").isBoolean()
                && slot.get("folded").booleanValue())) {
            throw new Refused(where + ".folded is not true in a slot with a column");
        }
        if (KINDS.stream().filter(slot::has).count() != 1) {
            throw new Refused(where + " does not have exactly one of widgets, regions and screens");
        }
        if (slot.has("widgets")) {
            widgets(slot.get("widgets"), where + ".widgets", placed.both);
        } else if (slot.has("regions")) {
            JsonNode regions = list(slot.get("regions"), where + ".regions");
            for (int i = 0; i < regions.size(); i++) {
                region(regions.get(i), where + ".regions[" + i + "]", level + 1, placed);
            }
        } else {
            JsonNode screens = slot.get("screens");
            object(screens, where + ".screens", SCREENS, SCREENS);
            for (String screen : List.of("pairing", "chat")) {
                widgets(screens.get(screen), where + ".screens." + screen, placed.screens.get(screen));
            }
        }
    }

    private static void widgets(JsonNode widgets, String where, List<String> placed) throws Refused {
        list(widgets, where);
        for (int i = 0; i < widgets.size(); i++) {
            JsonNode widget = widgets.get(i);
            if (!widget.isString() || !WIDGETS.contains(widget.stringValue())) {
                throw new Refused(where + "[" + i + "] is not a widget the client has");
            }
            placed.add(widget.stringValue());
        }
    }

    /** A widget at most once on a sub-screen, counting the widgets shown on both. */
    private static void unique(List<String> both, List<String> screen, String where, String name) throws Refused {
        Set<String> seen = new HashSet<>();
        for (String widget : both) {
            if (!seen.add(widget)) {
                throw new Refused(where + " places a widget twice");
            }
        }
        for (String widget : screen) {
            if (!seen.add(widget)) {
                throw new Refused(where + " places a widget twice on the sub-screen " + name);
            }
        }
    }

    private void count(String where) throws Refused {
        nodes++;
        if (nodes > MAX_NODES) {
            throw new Refused(where + " is past " + MAX_NODES + " regions and slots");
        }
    }

    private static void object(JsonNode node, String where, Set<String> allowed, Set<String> required)
            throws Refused {
        if (node == null || !node.isObject()) {
            throw new Refused(where + " is not an object");
        }
        for (String key : node.propertyNames()) {
            if (!allowed.contains(key)) {
                throw new Refused(where + " has a key the format does not have");
            }
        }
        for (String key : required) {
            if (!node.has(key)) {
                throw new Refused(where + " has no " + key);
            }
        }
    }

    private static JsonNode list(JsonNode node, String where) throws Refused {
        if (node == null || !node.isArray()) {
            throw new Refused(where + " is not a list");
        }
        return node;
    }

    private static void name(JsonNode name, String where) throws Refused {
        if (!name.isString() || !NAME.matcher(name.stringValue()).matches()) {
            throw new Refused(where + " is not a name of lowercase letters, digits and hyphens");
        }
    }
}
