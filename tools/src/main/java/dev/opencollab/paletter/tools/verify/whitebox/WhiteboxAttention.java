package dev.opencollab.paletter.tools.verify.whitebox;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.opencollab.paletter.tools.model.MappingWindows;
import dev.opencollab.paletter.tools.verify.whitebox.WhiteboxDiff.Change;
import dev.opencollab.paletter.tools.verify.whitebox.WhiteboxDiff.Op;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

/**
 * Which white-box changes of a build no committed capture of it covers, as the rows of a table for the update report.
 * Covered is decided from the data, per kind of change:
 * <ul>
 *     <li>a component that is sent now: the captures of the build have it, or the model has a window for its protocol with
 *     a run of an experiment toggle that BDS accepted it in (such a component is captured only in that run); one that is gone: the component model has
 *     the build's protocol in a window that says the build lacks it;</li>
 *     <li>a key added: the captures of the component have it as a key or a value, or, for an envelope, a leaf of the
 *     model's envelope window of the build's protocol has it; a key removed: the captures of the component lack it,
 *     or the envelope window of the protocol has no leaf for it;</li>
 *     <li>how a component writes itself (kind, hooks): the component is captured, its keys are listed apart;</li>
 *     <li>anything else (the type of a value, the layout of the classes) no capture shows: it stays, with that said.</li>
 * </ul>
 */
public final class WhiteboxAttention {
    /** One row of the table: what changed and how. */
    public record Row(String component, String change) {
    }

    private WhiteboxAttention() {
    }

    /**
     * @param captured the captures of the build
     * @param mappings {@code data/model/mappings.json}
     * @param build    the BDS version of the facts, to find its protocol in the mappings
     * @return the changes of the {@code !} lines that no capture covers
     */
    public static List<Row> open(List<Change> changes, WhiteboxCoverage.Captured captured, JsonObject mappings, String build) {
        OptionalInt protocol = protocol(mappings, build);
        List<Row> rows = new ArrayList<>();
        for (Change change : changes) {
            if (!change.line().startsWith("!") || covered(change, captured, mappings, protocol)) {
                continue;
            }
            // A key that is both written and read is one row
            if (!change.sends() && (change.op() == Op.KEY_ADDED || change.op() == Op.KEY_REMOVED)
                && changes.stream().anyMatch(other -> other.sends() && other.op() == change.op() && other.component().equals(change.component())
                    && other.key().equals(change.key()))) {
                continue;
            }
            rows.add(new Row(change.component(), change.plain() + (change.op() == Op.OTHER ? " (no capture can show this: check it by hand)" : "")));
        }
        return rows;
    }

    /** @return the rows as a markdown table, one line each */
    public static List<String> table(List<Row> rows) {
        List<String> lines = new ArrayList<>(List.of("| Component | Change |", "|---|---|"));
        rows.forEach(row -> lines.add("| `" + row.component() + "` | " + row.change().replace("|", "\\|") + " |"));
        return lines;
    }

    private static boolean covered(Change change, WhiteboxCoverage.Captured captured, JsonObject mappings, OptionalInt protocol) {
        String component = change.component();
        boolean envelope = component.endsWith(":envelope");
        return switch (change.op()) {
            case ADDED, NETWORK -> change.sent() ? captured.has(component) || capturedWithToggle(mappings, component, protocol) : change.op() == Op.ADDED || absent(mappings, component, protocol);
            case REMOVED -> absent(mappings, component, protocol);
            case HOW -> captured.has(component);
            case KEY_ADDED -> envelope ? mentioned(captured, component, change.key()) || leaf(mappings, component, change.key(), protocol)
                : captured.mentions(component, change.key());
            case KEY_REMOVED -> envelope ? envelopeWindow(mappings, component, protocol) != null && !leaf(mappings, component, change.key(), protocol)
                : captured.has(component) && !captured.mentions(component, change.key());
            case OTHER, NOTE -> false;
        };
    }

    /** The places a capture has the keys of an envelope under: the block's, or the item's properties, tags and components such as the icon. */
    private static boolean mentioned(WhiteboxCoverage.Captured captured, String envelope, String key) {
        if (envelope.startsWith("block")) {
            return captured.mentions(WhiteboxCoverage.BLOCK_ENVELOPE, key);
        }
        return captured.mentions("item:item_properties", key) || captured.mentions("item:item_tags", key) || captured.has("item:" + key);
    }

    private static boolean leaf(JsonObject mappings, String envelope, String key, OptionalInt protocol) {
        JsonObject window = envelopeWindow(mappings, envelope, protocol);
        return window != null && window.getAsJsonObject("leaves").keySet().stream().anyMatch(path -> List.of(path.split("\\.")).contains(key));
    }

    private static JsonObject envelopeWindow(JsonObject mappings, String envelope, OptionalInt protocol) {
        if (protocol.isEmpty()) {
            return null;
        }
        for (JsonElement element : mappings.getAsJsonObject("envelope").getAsJsonArray(envelope.substring(0, envelope.indexOf(':')))) {
            if (holds(element.getAsJsonObject(), protocol.getAsInt())) {
                return element.getAsJsonObject();
            }
        }
        return null;
    }

    private static boolean holds(JsonObject window, int protocol) {
        return window.getAsJsonArray("protocols").asList().stream().anyMatch(p -> p.getAsInt() == protocol);
    }

    private static boolean capturedWithToggle(JsonObject mappings, String component, OptionalInt protocol) {
        JsonObject mapped = mappings.getAsJsonObject("components").getAsJsonObject(component);
        return mapped != null && protocol.isPresent() && MappingWindows.of(mapped).stream().anyMatch(window -> holds(window, protocol.getAsInt())
            && window.has(MappingWindows.EXPERIMENTS) && window.getAsJsonObject(MappingWindows.EXPERIMENTS).entrySet().stream()
                .anyMatch(run -> run.getValue().getAsJsonObject().getAsJsonObject("variants").get("accepted").getAsInt() > 0));
    }

    /** @return whether the component model has no such component, or lists the protocol in a window that says the build lacks it */
    private static boolean absent(JsonObject mappings, String component, OptionalInt protocol) {
        JsonObject mapped = mappings.getAsJsonObject("components").getAsJsonObject(component);
        if (mapped == null) {
            return true;
        }
        return protocol.isPresent() && MappingWindows.of(mapped).stream()
            .anyMatch(window -> holds(window, protocol.getAsInt()) && window.has("status") && window.get("status").getAsString().equals(MappingWindows.ABSENT));
    }

    private static OptionalInt protocol(JsonObject mappings, String build) {
        for (JsonElement element : mappings.getAsJsonArray("captures")) {
            JsonObject capture = element.getAsJsonObject();
            if (capture.get("bdsVersion").getAsString().equals(build)) {
                return OptionalInt.of(capture.get("windowProtocol").getAsInt());
            }
        }
        return OptionalInt.empty();
    }
}
