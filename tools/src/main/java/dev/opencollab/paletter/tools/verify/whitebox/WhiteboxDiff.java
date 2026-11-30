package dev.opencollab.paletter.tools.verify.whitebox;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * What changed between the {@code whitebox.json} of two builds. A line that starts with {@code !} is a change of the
 * serialisation itself (a component, its network flag, its kind, a key or a tag type); a line that starts with
 * {@code ~} only says that the code of a writer changed while its keys did not, which is a reason to compare the
 * captures of the two builds, not a change by itself. The same goes for a reflection schema that was found in one build
 * and not in the other: the list is read where a function registers one component alone, which compilers decide.
 * {@link #changes} has the same changes with what {@link WhiteboxAttention} needs to tell whether a capture shows them.
 */
public final class WhiteboxDiff {
    private static final List<String> KEY_LISTS = List.of("writes", "writesExtra", "writesNested", "reads", "schema");

    /** What kind of change a {@link Change} is. */
    public enum Op {
        /** A component or trait that the build has now; {@code key} is empty. */
        ADDED,
        REMOVED,
        /** A key in the lists of what the code sends, or (for {@code reads}) what it parses, that is new. */
        KEY_ADDED,
        KEY_REMOVED,
        /** The component is sent now ({@code key} is {@code network}). */
        NETWORK,
        /** How a component writes itself (its kind, the functions it calls), not what: its keys say what and are listed apart. */
        HOW,
        /** Anything else that changes the serialisation but no capture can show, such as the type of a value. */
        OTHER,
        /** The code of a writer changed, its keys did not: not a change by itself. */
        NOTE
    }

    /**
     * One change.
     *
     * @param line      the line of {@link #diff}
     * @param component what changed: the wire name ({@code block:minecraft:climbable}), or {@code block:envelope}
     * @param op        what kind of change
     * @param key       the key of {@link Op#KEY_ADDED} and {@link Op#KEY_REMOVED}, else empty
     * @param sends     for a key: whether it is one the code writes, not one it only reads
     * @param plain     the change in plain words
     * @param sent      for {@link Op#ADDED}: whether the component goes over the network
     */
    public record Change(String line, String component, Op op, String key, boolean sends, String plain, boolean sent) {
    }

    private WhiteboxDiff() {
    }

    /** @return the changes from {@code before} to {@code after}, one per line; empty when nothing changed */
    public static List<String> diff(JsonObject before, JsonObject after) {
        return changes(before, after).stream().map(Change::line).toList();
    }

    /** @return the same changes as {@link #diff}, with what they are about */
    public static List<Change> changes(JsonObject before, JsonObject after) {
        List<Change> lines = new ArrayList<>();
        if (!before.get("platform").equals(after.get("platform"))) {
            lines.add(other("! compared across platforms: " + before.get("platform").getAsString() + " and " + after.get("platform").getAsString()
                + " (keys built in place and tag types are only read on Linux)", "platform",
                "the two builds were read on different platforms (keys built in place and tag types are only read on Linux)"));
        }
        JsonObject layoutBefore = before.getAsJsonObject("layout");
        JsonObject layoutAfter = after.getAsJsonObject("layout");
        for (String family : List.of("item", "block")) {
            if (!layoutBefore.get(family).equals(layoutAfter.get(family))) {
                lines.add(other("! " + family + " component classes: the virtual function slots moved from " + layoutBefore.get(family) + " to "
                    + layoutAfter.get(family), family + ":classes", "the layout of the " + family + " component classes changed: the analysis may be off"));
            }
        }
        for (String group : List.of("itemComponents", "blockComponents", "traits")) {
            String label = group.equals("traits") ? "trait" : group.replace("Components", " component");
            entries(lines, label, group.equals("traits") ? "trait" : label.substring(0, label.indexOf(' ')), before.getAsJsonObject(group), after.getAsJsonObject(group));
        }
        // Classes without a name are told apart by what they write: class names and code differ between builds
        List<String> unnamedBefore = unnamed(before);
        List<String> unnamedAfter = unnamed(after);
        for (String written : unnamedAfter) {
            if (!unnamedBefore.remove(written)) {
                lines.add(other("! new item class without a component name: " + written, "item:class without a name",
                    "new class without a component name, writes " + written.substring(written.indexOf('[')) + ": it is matched to a capture by its keys"));
            }
        }
        unnamedBefore.forEach(written -> lines.add(other("! removed item class without a component name: " + written, "item:class without a name",
            "class without a component name that wrote " + written.substring(written.indexOf('[')) + " is gone")));
        for (String family : List.of("item", "block")) {
            entry(lines, family + " envelope", family + ":envelope", before.getAsJsonObject("envelopes").getAsJsonObject(family),
                after.getAsJsonObject("envelopes").getAsJsonObject(family));
        }
        return lines;
    }

    private static Change other(String line, String component, String plain) {
        return new Change(line, component, Op.OTHER, "", false, plain, false);
    }

    private static void entries(List<Change> lines, String label, String family, JsonObject before, JsonObject after) {
        Set<String> names = new TreeSet<>(before.keySet());
        names.addAll(after.keySet());
        for (String name : names) {
            String wire = family + ":" + name;
            if (!before.has(name)) {
                // A trait has no network flag: it is sent whenever it is used
                boolean sent = !after.getAsJsonObject(name).has("network") || after.getAsJsonObject(name).get("network").getAsBoolean();
                lines.add(new Change("! new " + label + " " + name + ": " + after.get(name), wire, Op.ADDED, "", false,
                    sent ? "new, sent to the client" : "new, not sent to the client", sent));
            } else if (!after.has(name)) {
                lines.add(new Change("! removed " + label + " " + name, wire, Op.REMOVED, "", false, "gone", false));
            } else {
                entry(lines, label + " " + name, wire, before.getAsJsonObject(name), after.getAsJsonObject(name));
            }
        }
    }

    private static void entry(List<Change> lines, String label, String wire, JsonObject before, JsonObject after) {
        int size = lines.size();
        for (String field : List.of("network", "kind")) {
            if (before.has(field) && after.has(field) && !before.get(field).equals(after.get(field))) {
                String line = "! " + label + ": " + field + " " + before.get(field).getAsString() + " -> " + after.get(field).getAsString();
                if (field.equals("network")) {
                    boolean sent = after.get(field).getAsBoolean();
                    lines.add(new Change(line, wire, Op.NETWORK, "network", false, sent ? "is now sent to the client" : "is no longer sent to the client", sent));
                } else {
                    lines.add(new Change(line, wire, Op.HOW, "", false,
                        "is now written by " + after.get(field).getAsString() + " code (was " + before.get(field).getAsString() + ")", false));
                }
            }
        }
        for (String list : KEY_LISTS) {
            if (list.equals("schema") && before.has(list) != after.has(list)) {
                lines.add(new Change("~ " + label + ": the reflection schema's keys were " + (after.has(list) ? "found: " + after.get(list) : "not found"),
                    wire, Op.NOTE, "", false, "", false));
                continue;
            }
            Set<String> old = strings(before, list);
            Set<String> now = strings(after, list);
            boolean sends = !list.equals("reads");
            for (String key : now) {
                if (!old.contains(key)) {
                    lines.add(new Change("! " + label + ": " + list + " + " + key, wire, Op.KEY_ADDED, key, sends,
                        (sends ? "now sends `" : "now reads `") + key + "`", false));
                }
            }
            for (String key : old) {
                if (!now.contains(key)) {
                    lines.add(new Change("! " + label + ": " + list + " - " + key, wire, Op.KEY_REMOVED, key, sends,
                        (sends ? "no longer sends `" : "no longer reads `") + key + "`", false));
                }
            }
        }
        if (before.has("types") && after.has("types")) {
            for (Map.Entry<String, JsonElement> type : after.getAsJsonObject("types").entrySet()) {
                JsonElement old = before.getAsJsonObject("types").get(type.getKey());
                if (old != null && !old.equals(type.getValue())) {
                    lines.add(other("! " + label + ": type of " + type.getKey() + " " + old.getAsString() + " -> " + type.getValue().getAsString(), wire,
                        "`" + type.getKey() + "` is now written as " + type.getValue().getAsString() + " (was " + old.getAsString() + ")"));
                }
            }
        }
        if (before.has("hooks") != after.has("hooks") || before.has("hooks") && !before.get("hooks").equals(after.get("hooks"))) {
            lines.add(new Change("! " + label + ": hooks " + before.get("hooks") + " -> " + after.get("hooks"), wire, Op.HOW, "", false,
                "the functions it calls to write itself changed", false));
        }
        long changes = lines.subList(size, lines.size()).stream().filter(change -> change.line().startsWith("!")).count();
        if (changes == 0 && before.has("code") && after.has("code") && !before.get("code").equals(after.get("code"))) {
            lines.add(new Change("~ " + label + ": the writer's code changed, its keys did not", wire, Op.NOTE, "", false, "", false));
        }
    }

    /** The classes without a name that are sent, each as its kind and what it writes; one entry per class. */
    private static List<String> unnamed(JsonObject facts) {
        List<String> classes = new ArrayList<>();
        for (JsonElement element : facts.getAsJsonObject("itemClassesWithoutName").getAsJsonArray("sent")) {
            JsonObject entry = element.getAsJsonObject();
            for (int i = 0; i < (entry.has("count") ? entry.get("count").getAsInt() : 1); i++) {
                classes.add(entry.get("kind").getAsString() + " " + strings(entry, "writes"));
            }
        }
        return classes;
    }

    private static Set<String> strings(JsonObject object, String list) {
        Set<String> strings = new TreeSet<>();
        if (object.has(list)) {
            object.getAsJsonArray(list).forEach(element -> strings.add(element.getAsString()));
        }
        return strings;
    }
}
