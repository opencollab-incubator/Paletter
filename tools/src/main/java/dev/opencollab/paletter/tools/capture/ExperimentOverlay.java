package dev.opencollab.paletter.tools.capture;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.opencollab.paletter.tools.importer.Nbt;
import dev.opencollab.paletter.tools.model.Model;
import dev.opencollab.paletter.tools.model.rule.Leaf;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * One experiment run of a spec capture ({@code data/bds/<build>/spec-experiments/<toggle>/}): the spec add-on of the capture
 * loaded once more, in a world with only that toggle on, kept as what differs from the capture without experiments. A
 * definition (item or block of one identifier) differs when BDS sent it in one run and not the other, sent other wire, or logged
 * other content log lines about it. Generated, never edited:
 * <ul>
 *   <li>{@code changes.json}: per differing identifier the content log lines of the run, which kinds BDS sent, and per wire leaf
 *   that is not the same both values (for a reader; the inference reads the NBT)</li>
 *   <li>{@code custom_item_registry.nbt}, {@code custom_block_properties.nbt}: the run's entries of those identifiers, as the
 *   capture writes them</li>
 * </ul>
 * The inference reads the capture with an experiment as the capture without it where nothing differs, and the run's files
 * for what does ({@code SpecCaptures.experiments}).
 */
public final class ExperimentOverlay {
    /** The directory of a build's experiment runs, beside {@code spec}. */
    public static final String DIRECTORY = "spec-experiments";
    public static final String CHANGES = "changes.json";
    public static final String ITEMS = "custom_item_registry.nbt";
    public static final String BLOCKS = "custom_block_properties.nbt";

    private ExperimentOverlay() {
    }

    /**
     * Writes one run.
     *
     * @param baseline    the wire of the capture without experiments, by {@code item <id>} / {@code block <id>}
     * @param baselineLog its content log lines per identifier
     * @param custom      the run's capture directory (its {@code custom_item_registry.nbt} and {@code custom_block_properties.nbt})
     * @param log         the run's content log lines per identifier
     * @return the number of identifiers that differ
     */
    static int write(Path directory, String toggle, String build, int protocol, List<String> echoed, Map<String, Map<String, Leaf>> baseline,
                     Map<String, List<String>> baselineLog, Path custom, Map<String, List<String>> log) throws IOException {
        Map<String, Map<String, Leaf>> run = SpecCapture.leaves(custom);
        Set<String> names = new TreeSet<>();
        for (Map<String, ?> keyed : List.of(baseline, run)) {
            keyed.keySet().forEach(key -> names.add(key.substring(key.indexOf(' ') + 1)));
        }
        names.addAll(baselineLog.keySet());
        names.addAll(log.keySet());
        JsonObject variants = new JsonObject();
        Set<String> changed = new TreeSet<>();
        for (String name : names) {
            boolean differs = !Objects.equals(baselineLog.getOrDefault(name, List.of()), log.getOrDefault(name, List.of()));
            JsonObject entry = new JsonObject();
            JsonArray sent = new JsonArray();
            JsonObject wire = new JsonObject();
            for (String kind : List.of("item", "block")) {
                Map<String, Leaf> before = baseline.get(kind + " " + name);
                Map<String, Leaf> after = run.get(kind + " " + name);
                if (after != null) {
                    sent.add(kind);
                }
                if (Objects.equals(before, after)) {
                    continue;
                }
                differs = true;
                if (before != null && after != null) {
                    Set<String> paths = new TreeSet<>(before.keySet());
                    paths.addAll(after.keySet());
                    for (String path : paths) {
                        if (!Objects.equals(before.get(path), after.get(path))) {
                            JsonObject values = new JsonObject();
                            values.addProperty("without", before.containsKey(path) ? before.get(path).toString() : "not sent");
                            values.addProperty("with", after.containsKey(path) ? after.get(path).toString() : "not sent");
                            wire.add(kind + " " + path, values);
                        }
                    }
                }
            }
            if (!differs) {
                continue;
            }
            changed.add(name);
            entry.add("sent", sent);
            JsonArray lines = new JsonArray();
            log.getOrDefault(name, List.of()).forEach(lines::add);
            entry.add("log", lines);
            if (!wire.isEmpty()) {
                entry.add("wire", wire);
            }
            variants.add(name, entry);
        }
        Files.createDirectories(directory);
        JsonObject json = new JsonObject();
        json.addProperty(Model.GENERATED_KEY, "Generated by the spec capture (`capture spec`, `update`): what BDS " + build + " sent and logged"
            + " differently for the spec add-on in a world with only " + toggle + " on than in the capture without experiments (../spec)."
            + " The NBT files beside hold the run's entries of these identifiers. Do not edit.");
        json.addProperty("bdsVersion", build);
        json.addProperty("protocol", protocol);
        json.addProperty("toggle", toggle);
        JsonArray experiments = new JsonArray();
        echoed.forEach(experiments::add);
        json.add("experiments", experiments);
        json.add("variants", variants);
        Files.writeString(directory.resolve(CHANGES), Model.GSON.toJson(json) + "\n", StandardCharsets.UTF_8);
        filter(custom.resolve(ITEMS), directory.resolve(ITEMS), "items", changed);
        filter(custom.resolve(BLOCKS), directory.resolve(BLOCKS), "blocks", changed);
        return changed.size();
    }

    /** Copies the entries of a capture's NBT file whose {@code name} is one of {@code names}. */
    private static void filter(Path source, Path target, String list, Set<String> names) throws IOException {
        NbtMap root = Nbt.read(source);
        List<NbtMap> kept = new ArrayList<>();
        for (NbtMap entry : root.getList(list, NbtType.COMPOUND)) {
            if (names.contains(entry.getString("name"))) {
                kept.add(entry);
            }
        }
        Nbt.writeGzip(target, root.toBuilder().putList(list, NbtType.COMPOUND, kept).build());
    }

    /**
     * The wire and content log of the spec add-on with one toggle on: the capture without experiments, with the identifiers
     * the run changed replaced by the run's.
     *
     * @param leaves the capture's wire by {@code item <id>} / {@code block <id>}, replaced in place
     * @param log    its content log lines per identifier, replaced in place
     */
    static void apply(Path run, Map<String, Map<String, Leaf>> leaves, Map<String, List<String>> log) throws IOException {
        Map<String, List<String>> changes = changes(run);
        Map<String, Map<String, Leaf>> sent = SpecCapture.leaves(run);
        changes.forEach((name, lines) -> {
            for (String kind : List.of("item", "block")) {
                leaves.remove(kind + " " + name);
                if (sent.containsKey(kind + " " + name)) {
                    leaves.put(kind + " " + name, sent.get(kind + " " + name));
                }
            }
            log.put(name, lines);
        });
    }

    /** @return the experiment runs of a spec capture by toggle, sorted; none without the directory */
    public static Map<String, Path> runs(Path spec) throws IOException {
        Map<String, Path> runs = new TreeMap<>();
        Path directory = spec.resolveSibling(DIRECTORY);
        if (Files.isDirectory(directory)) {
            try (java.util.stream.Stream<Path> toggles = Files.list(directory)) {
                toggles.filter(run -> Files.isRegularFile(run.resolve(CHANGES))).forEach(run -> runs.put(run.getFileName().toString(), run));
            }
        }
        return runs;
    }

    /** @return the identifiers a run's {@code changes.json} lists, with its content log lines for each */
    public static Map<String, List<String>> changes(Path directory) throws IOException {
        JsonObject json = dev.opencollab.paletter.tools.Json.object(directory.resolve(CHANGES));
        Map<String, List<String>> changes = new TreeMap<>();
        json.getAsJsonObject("variants").entrySet().forEach(e -> changes.put(e.getKey(),
            e.getValue().getAsJsonObject().getAsJsonArray("log").asList().stream().map(com.google.gson.JsonElement::getAsString).toList()));
        return changes;
    }
}
