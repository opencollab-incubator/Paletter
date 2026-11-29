package dev.opencollab.paletter.tools.verify.whitebox;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;
import dev.opencollab.paletter.tools.Json;
import dev.opencollab.paletter.tools.verify.whitebox.ComponentDiscovery.Component;
import dev.opencollab.paletter.tools.verify.whitebox.ComponentDiscovery.Layout;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** The JSON of the facts: components, classes without a name, and the layout they were read with. */
final class FactsJson {
    private final List<String> notes;

    FactsJson(List<String> notes) {
        this.notes = notes;
    }

    static JsonObject layout(Layout layout) {
        JsonObject json = new JsonObject();
        if (layout.nameSlot() >= 0) {
            json.addProperty("nameSlot", layout.nameSlot());
        }
        json.addProperty("networkSlot", layout.networkSlot());
        json.addProperty("writerSlot", layout.writerSlot());
        json.addProperty("readerSlot", layout.readerSlot());
        return json;
    }

    JsonObject components(List<Component> components) {
        Map<String, JsonObject> sorted = new TreeMap<>();
        for (Component component : components) {
            if (component.name != null && sorted.putIfAbsent(component.name, json(component)) != null) {
                notes.add("more than one class is named " + component.name + ": only the first is listed");
            }
        }
        JsonObject json = new JsonObject();
        sorted.forEach(json::add);
        return json;
    }

    /**
     * The classes of the family that have no component name: the ones that are sent in full (sorted by what they
     * write, as a build without type names has nothing else to tell them apart), the others by class name or count.
     */
    JsonObject withoutName(List<Component> components) {
        Map<String, JsonObject> sent = new TreeMap<>();
        Map<String, Integer> alike = new HashMap<>();
        Set<String> notSent = new TreeSet<>();
        int notSentCount = 0;
        for (Component component : components) {
            if (component.name != null) {
                continue;
            }
            if (Boolean.TRUE.equals(component.network)) {
                JsonObject json = json(component);
                sent.put(json.toString(), json);
                alike.merge(json.toString(), 1, Integer::sum);
            } else {
                notSentCount++;
                if (component.table.className() != null) {
                    notSent.add(component.table.className());
                }
            }
        }
        JsonObject json = new JsonObject();
        JsonArray array = new JsonArray();
        sent.forEach((text, entry) -> {
            if (alike.get(text) > 1) {
                entry.addProperty("count", alike.get(text));
            }
            array.add(entry);
        });
        json.add("sent", array);
        json.addProperty("notSent", notSentCount);
        if (!notSent.isEmpty()) {
            json.add("notSentClasses", array(notSent));
        }
        return json;
    }

    /** One class as the facts list it; Gson leaves out what is null. */
    private record ClassFacts(@SerializedName("class") String className, Boolean network, String kind, Set<String> writes,
                              Set<String> writesExtra, Set<String> writesNested, Map<String, String> types, Set<String> reads,
                              List<String> schema, String code, List<Integer> hooks) {
    }

    private JsonObject json(Component component) {
        if (component.table == null) {
            return Json.COMPACT.toJsonTree(new ClassFacts(null, null, "unknown", null, null, null, null, null, null, null, null)).getAsJsonObject();
        }
        boolean sent = Boolean.TRUE.equals(component.network);
        ClassFacts facts = new ClassFacts(component.table.className(), sent, component.kind,
            sent ? new TreeSet<>(component.writer.keys) : null,
            sent ? orNull(component.extraKeys) : null,
            sent ? orNull(new TreeSet<>(component.writer.nestedKeys)) : null,
            sent && !component.writer.types.isEmpty() ? new TreeMap<>(component.writer.types) : null,
            sent ? orNull(new TreeSet<>(component.reader.keys)) : null,
            sent ? component.schema : null,
            sent ? component.writer.code : null,
            component.overrides.isEmpty() ? null : component.overrides);
        return Json.COMPACT.toJsonTree(facts).getAsJsonObject();
    }

    private static Set<String> orNull(Set<String> values) {
        return values.isEmpty() ? null : values;
    }

    static JsonArray array(Collection<String> values) {
        JsonArray array = new JsonArray();
        values.forEach(array::add);
        return array;
    }

    static JsonObject object(Map<String, String> values) {
        JsonObject object = new JsonObject();
        values.forEach(object::addProperty);
        return object;
    }
}
