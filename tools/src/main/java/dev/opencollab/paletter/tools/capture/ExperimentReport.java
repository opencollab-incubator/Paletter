package dev.opencollab.paletter.tools.capture;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.opencollab.paletter.tools.Json;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * What each experiment run of a spec capture changed ({@link ExperimentOverlay}), as a short table per toggle for the update
 * report: the components it gates (BDS takes a variant only with the toggle on, or no longer with it) and the wire values it
 * changes.
 */
final class ExperimentReport {
    private ExperimentReport() {
    }

    /**
     * @param spec the spec capture, with {@code variants.json} and {@code content-log.txt}
     * @return per toggle (sorted) its table, or a line saying it changed nothing
     */
    static Map<String, List<String>> tables(Path spec) throws IOException {
        Map<String, String> components = new LinkedHashMap<>();
        for (JsonElement v : Json.element(spec.resolve("variants.json")).getAsJsonArray()) {
            components.put(v.getAsJsonObject().get("identifier").getAsString(), v.getAsJsonObject().get("component").getAsString());
        }
        Set<String> rejected = new TreeSet<>(SpecCapture.logByVariant(java.nio.file.Files.readAllLines(spec.resolve("content-log.txt"))
            .stream().filter(line -> line.startsWith("ERROR")).toList(), components.keySet(), new ArrayList<>()).keySet());
        Set<String> sent = new TreeSet<>();
        SpecCapture.leaves(spec).keySet().forEach(key -> sent.add(key.substring(key.indexOf(' ') + 1)));
        Map<String, List<String>> tables = new TreeMap<>();
        for (Map.Entry<String, Path> run : ExperimentOverlay.runs(spec).entrySet()) {
            JsonObject variants = Json.object(run.getValue().resolve(ExperimentOverlay.CHANGES)).getAsJsonObject("variants");
            // component -> variants it gates (taken only with the toggle) and loses (taken only without)
            Map<String, int[]> gated = new TreeMap<>();
            // [leaf, without, with] -> components and variants
            Map<List<String>, Set<String>> valueComponents = new TreeMap<>((a, b) -> String.join("\u0000", a).compareTo(String.join("\u0000", b)));
            Map<List<String>, Integer> valueVariants = new TreeMap<>((a, b) -> String.join("\u0000", a).compareTo(String.join("\u0000", b)));
            for (Map.Entry<String, JsonElement> e : variants.entrySet()) {
                String component = components.getOrDefault(e.getKey(), e.getKey());
                JsonObject change = e.getValue().getAsJsonObject();
                boolean takenWithout = sent.contains(e.getKey()) && !rejected.contains(e.getKey());
                boolean takenWith = !change.getAsJsonArray("sent").isEmpty()
                    && change.getAsJsonArray("log").asList().stream().noneMatch(line -> line.getAsString().startsWith("ERROR"));
                if (takenWith != takenWithout) {
                    gated.computeIfAbsent(component, k -> new int[2])[takenWith ? 0 : 1]++;
                }
                if (change.has("wire")) {
                    change.getAsJsonObject("wire").entrySet().forEach(leaf -> {
                        JsonObject values = leaf.getValue().getAsJsonObject();
                        List<String> key = List.of(leaf.getKey(), values.get("without").getAsString(), values.get("with").getAsString());
                        valueComponents.computeIfAbsent(key, k -> new TreeSet<>()).add(component);
                        valueVariants.merge(key, 1, Integer::sum);
                    });
                }
            }
            List<String> table = new ArrayList<>();
            if (gated.isEmpty() && valueComponents.isEmpty()) {
                table.add("Changes nothing of the spec add-on (" + variants.size() + " variants logged differently).");
                tables.put(run.getKey(), table);
                continue;
            }
            table.add("| Change | Component | Wire leaf | Without | With | Variants |");
            table.add("|---|---|---|---|---|---|");
            gated.forEach((component, counts) -> {
                if (counts[0] > 0) {
                    table.add("| gates | `" + component + "` | | rejected | taken | " + counts[0] + " |");
                }
                if (counts[1] > 0) {
                    table.add("| loses | `" + component + "` | | taken | rejected | " + counts[1] + " |");
                }
            });
            valueComponents.forEach((key, names) -> table.add("| value | " + (names.size() == 1 ? "`" + names.iterator().next() + "`" : names.size() + " components")
                + " | `" + key.get(0) + "` | `" + key.get(1) + "` | `" + key.get(2) + "` | " + valueVariants.get(key) + " |"));
            tables.put(run.getKey(), table);
        }
        return tables;
    }
}
