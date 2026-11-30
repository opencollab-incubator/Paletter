package dev.opencollab.paletter.tools.generate.component;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import dev.opencollab.paletter.tools.model.MappingWindows;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/**
 * Several experiment overlays of one window enabled together. The captures have one toggle on at a time, so what two do
 * together is not known; the merge applies what each changes over the window. Two that change the same thing differently
 * conflict: the encoder then fails instead of picking one.
 */
final class OverlayMerge {
    /**
     * The parts of a window mapping the encoder reads as a whole: what it writes, and what its drop messages say
     * ({@code unknownToBds}, {@code note}, {@code baseRejected}).
     */
    private static final List<String> WHOLE = List.of("status", "wire", "transforms", "unknownToBds", "note", "baseRejected");
    /** The parts it reads entry by entry: a field (by JSON path), a constant leaf, a form. */
    private static final List<String> ENTRIES = List.of("fields", "constants", "forms");

    private OverlayMerge() {
    }

    /**
     * @param mapping the merged window mapping, null on a conflict
     * @param conflict what two toggles change differently, null without a conflict
     */
    record Result(JsonObject mapping, String conflict) {
    }

    /**
     * @param base the window mapping without experiments
     * @param overlays the overlay mapping of each enabled toggle, in toggle order
     * @return the window with what every overlay changes against {@code base}, or the first conflict
     */
    static Result merge(JsonObject base, Map<String, JsonObject> overlays) {
        // change key (status, fields.<path>, ...) -> value, and the toggle that set it
        Map<String, JsonElement> changes = new LinkedHashMap<>();
        Map<String, String> by = new LinkedHashMap<>();
        for (Map.Entry<String, JsonObject> overlay : overlays.entrySet()) {
            for (Map.Entry<String, JsonElement> change : changes(base, overlay.getValue()).entrySet()) {
                JsonElement before = changes.putIfAbsent(change.getKey(), change.getValue());
                if (before != null && !before.equals(change.getValue())) {
                    return new Result(null, by.get(change.getKey()) + " and " + overlay.getKey() + " change " + change.getKey() + " differently");
                }
                by.putIfAbsent(change.getKey(), overlay.getKey());
            }
        }
        JsonObject merged = base.deepCopy();
        merged.remove(MappingWindows.EXPERIMENTS);
        changes.forEach((key, value) -> {
            int dot = key.indexOf('.');
            if (dot < 0) {
                set(merged, key, value);
            } else {
                String part = key.substring(0, dot);
                if (!merged.has(part)) {
                    merged.add(part, new JsonObject());
                }
                set(merged.getAsJsonObject(part), key.substring(dot + 1), value);
            }
        });
        return new Result(merged, null);
    }

    private static void set(JsonObject object, String key, JsonElement value) {
        if (value.isJsonNull()) {
            object.remove(key);
        } else {
            object.add(key, value.deepCopy());
        }
    }

    /** What an overlay changes against the window: key to its value with the toggle ({@link JsonNull} where it removes it). */
    private static Map<String, JsonElement> changes(JsonObject base, JsonObject overlay) {
        Map<String, JsonElement> changes = new LinkedHashMap<>();
        for (String key : WHOLE) {
            JsonElement with = value(overlay, key);
            if (!with.equals(value(base, key))) {
                changes.put(key, with);
            }
        }
        for (String part : ENTRIES) {
            JsonObject without = base.has(part) ? base.getAsJsonObject(part) : new JsonObject();
            JsonObject with = overlay.has(part) ? overlay.getAsJsonObject(part) : new JsonObject();
            TreeSet<String> keys = new TreeSet<>(without.keySet());
            keys.addAll(with.keySet());
            for (String key : keys) {
                if (!Objects.equals(without.get(key), with.get(key))) {
                    changes.put(part + "." + key, value(with, key));
                }
            }
        }
        return changes;
    }

    private static JsonElement value(JsonObject object, String key) {
        return object.has(key) ? object.get(key) : JsonNull.INSTANCE;
    }

    /**
     * The conflicts of the envelope overlays of one window: leaves two toggles set differently ({@code omitted} for one
     * that removes it).
     *
     * @param overlays the leaves of each toggle's overlay, in toggle order
     * @return per pair of toggles that conflict, {@code [first, second, leaf]} of the first such leaf
     */
    static List<String[]> leafConflicts(Map<String, JsonObject> overlays) {
        List<String[]> conflicts = new ArrayList<>();
        List<String> toggles = new ArrayList<>(overlays.keySet());
        for (int i = 0; i < toggles.size(); i++) {
            for (int j = i + 1; j < toggles.size(); j++) {
                JsonObject a = overlays.get(toggles.get(i));
                JsonObject b = overlays.get(toggles.get(j));
                for (String leaf : new TreeSet<>(a.keySet())) {
                    if (b.has(leaf) && !a.get(leaf).equals(b.get(leaf))) {
                        conflicts.add(new String[] {toggles.get(i), toggles.get(j), leaf});
                        break;
                    }
                }
            }
        }
        return conflicts;
    }
}
