package dev.opencollab.paletter.tools.importer;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.opencollab.paletter.data.ExperimentStatuses;
import dev.opencollab.paletter.internal.data.ExperimentContent;
import dev.opencollab.paletter.internal.data.ExperimentStatusFile;
import dev.opencollab.paletter.internal.data.PaletteDataCodec;
import dev.opencollab.paletter.internal.data.VanillaData;
import dev.opencollab.paletter.tools.Json;
import dev.opencollab.paletter.tools.Layout;
import dev.opencollab.paletter.tools.generate.constants.ConstantsGenerator;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtMapBuilder;
import org.cloudburstmc.protocol.bedrock.data.BlockPropertyData;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * {@code experiment-marks}: the experiment marks of the bundled versions ({@code VanillaData#experiments()}, what content
 * is only there behind a toggle) from the experiment records of the BDS captures,
 * {@code data/bds/<bds version>/experiments.json}, and the values of the items a toggle changes, captured next to it
 * ({@value #CHANGED_ITEMS}); and the experiment statuses of every bundled version, {@code experiments.txt}
 * ({@link ExperimentStatusFile}). A record belongs to the bundled version of its protocol; of several records of one version the
 * last (by directory name) counts. The {@code update} pipeline writes the same for a version it captured itself.
 */
public final class ExperimentMarks {
    /**
     * The values of the items each toggle changes ({@code itemsChanged} of the record), from the capture with the toggle:
     * gzipped NBT {@code {toggle: {item: {version, componentBased, data}}}}, next to {@code experiments.json}.
     */
    public static final String CHANGED_ITEMS = "experiment-items.nbt";

    private ExperimentMarks() {
    }

    /**
     * The marks of the current toggles of a record. A mark hides what the toggle adds unless the toggle is enabled: items it
     * adds to the item registry or the Script API or first puts into the creative inventory, blocks it adds to the Script
     * API or the data driven blocks, and the creative stacks it adds. Items it only changes are not hidden: the mark carries
     * their values with the toggle, which a palette that enables it uses.
     *
     * @param record a parsed {@code experiments.json}
     * @param creativeBefore the identifiers of the creative inventory of the version without any experiment
     * @param dataDrivenBefore the data driven blocks of the version without any experiment
     * @param changedItems the record's {@value #CHANGED_ITEMS}, empty if it has none
     * @return toggle to content, only toggles that add or change something
     * @throws IllegalStateException when a toggle changes an item whose values were not captured, or a data driven block
     *                               of the version (no values with the toggle are kept for blocks)
     */
    public static Map<String, ExperimentContent> marks(JsonObject record, Set<String> creativeBefore, Set<String> dataDrivenBefore,
                                                       NbtMap changedItems) {
        String build = record.has("bdsVersion") ? record.get("bdsVersion").getAsString() : "?";
        Map<String, ExperimentContent> marks = new TreeMap<>();
        for (Map.Entry<String, JsonElement> toggle : record.getAsJsonObject("toggles").entrySet()) {
            JsonObject value = toggle.getValue().getAsJsonObject();
            if (!value.get("status").getAsString().equals("current") || !value.has("content")) {
                continue;
            }
            JsonObject content = value.getAsJsonObject("content");
            TreeSet<String> items = new TreeSet<>();
            items.addAll(strings(content, "itemsAdded"));
            items.addAll(strings(content, "scriptItemsAdded"));
            List<String> creative = strings(content, "creativeAdded");
            for (String stack : creative) {
                String id = stack.contains(":") && stack.lastIndexOf(':') > stack.indexOf(':') ? stack.substring(0, stack.lastIndexOf(':')) : stack;
                if (!creativeBefore.contains(id)) {
                    items.add(id);
                }
            }
            TreeSet<String> blocks = new TreeSet<>();
            blocks.addAll(strings(content, "blocksAdded"));
            for (String block : strings(content, "dataDrivenBlocks")) {
                if (dataDrivenBefore.contains(block)) {
                    throw new IllegalStateException(build + ": `" + toggle.getKey() + "` changes the data driven block " + block
                        + ", which the version has without it; the values of a changed block are not kept");
                }
                blocks.add(block);
            }
            ExperimentContent mark = new ExperimentContent(List.copyOf(items), List.copyOf(blocks), creative, strings(content, "creativeWithoutBlock"),
                changed(build, toggle.getKey(), strings(content, "itemsChanged"), changedItems.getCompound(toggle.getKey(), NbtMap.EMPTY)));
            if (!mark.isEmpty()) {
                marks.put(toggle.getKey(), mark);
            }
        }
        return marks;
    }

    /**
     * The statuses of a record's toggles, as the record states them.
     *
     * @throws IllegalStateException for a toggle without a status or with another one than always-on, current and retired
     */
    public static ExperimentStatuses statuses(JsonObject record) {
        String build = record.has("bdsVersion") ? record.get("bdsVersion").getAsString() : "?";
        List<String> alwaysOn = new ArrayList<>();
        List<String> current = new ArrayList<>();
        List<String> retired = new ArrayList<>();
        for (Map.Entry<String, JsonElement> toggle : record.getAsJsonObject("toggles").entrySet()) {
            JsonObject value = toggle.getValue().getAsJsonObject();
            String status = value.has("status") ? value.get("status").getAsString() : null;
            if (ExperimentStatusFile.ALWAYS_ON.equals(status)) {
                alwaysOn.add(toggle.getKey());
            } else if (ExperimentStatusFile.CURRENT.equals(status)) {
                current.add(toggle.getKey());
            } else if (ExperimentStatusFile.RETIRED.equals(status)) {
                retired.add(toggle.getKey());
            } else {
                throw new IllegalStateException(build + ": the record gives `" + toggle.getKey() + "` " + (status == null ? "no status"
                    : "the status " + status) + "; capture the build's experiments again (update)");
            }
        }
        return ExperimentStatuses.of(alwaysOn, current, retired);
    }

    /**
     * Sets the statuses of one version in an {@code experiments.txt}, keeping those of the others.
     *
     * @param file the file; created if missing
     * @param data the directory with {@code versions.txt}, which orders the versions
     */
    public static void writeStatuses(Path file, Path data, String version, ExperimentStatuses statuses) throws IOException {
        Map<String, ExperimentStatuses> all = new TreeMap<>();
        if (Files.exists(file)) {
            try (InputStream stream = Files.newInputStream(file)) {
                all.putAll(ExperimentStatusFile.read(stream));
            }
        }
        all.put(version, statuses);
        Files.writeString(file, ExperimentStatusFile.write(all, ConstantsGenerator.readIndex(data).stream().map(ConstantsGenerator.Bundle::name).toList()),
            StandardCharsets.UTF_8);
    }

    /** The captured values of the items a toggle changes; they must be exactly the ones of the record. */
    private static Map<String, ExperimentContent.ItemValues> changed(String build, String toggle, List<String> names, NbtMap captured) {
        if (!new TreeSet<>(names).equals(new TreeSet<>(captured.keySet()))) {
            throw new IllegalStateException(build + ": the record lists " + names.size() + " items `" + toggle + "` changes, " + CHANGED_ITEMS
                + " has values of " + captured.keySet() + "; capture the build again (update) to record them");
        }
        Map<String, ExperimentContent.ItemValues> changed = new TreeMap<>();
        captured.forEach((name, item) -> {
            NbtMap values = (NbtMap) item;
            changed.put(name, new ExperimentContent.ItemValues(values.getInt("version"), values.getBoolean("componentBased"),
                values.getCompound("data")));
        });
        return changed;
    }

    /** {@code ExperimentRun#changedItems} as the content of {@value #CHANGED_ITEMS}; empty when no toggle changes an item. */
    public static NbtMap changedItems(Map<String, Map<String, NbtMap>> perToggle) {
        NbtMapBuilder root = NbtMap.builder();
        new TreeMap<>(perToggle).forEach((toggle, items) -> {
            if (!items.isEmpty()) {
                NbtMapBuilder entry = NbtMap.builder();
                new TreeMap<>(items).forEach(entry::putCompound);
                root.putCompound(toggle, entry.build());
            }
        });
        return root.build();
    }

    /** The names of the data driven blocks of a version. */
    public static Set<String> dataDriven(VanillaData data) {
        Set<String> names = new TreeSet<>();
        for (BlockPropertyData block : data.dataDrivenBlocks()) {
            names.add(block.getName());
        }
        return names;
    }

    /** The identifiers of the creative inventory of a version. */
    public static Set<String> creative(VanillaData data) {
        Set<String> identifiers = new TreeSet<>();
        data.creative().forEachStack(stack -> identifiers.add(stack.identifier()));
        return identifiers;
    }

    private static List<String> strings(JsonObject object, String key) {
        List<String> values = new ArrayList<>();
        if (object.has(key)) {
            JsonArray array = object.getAsJsonArray(key);
            array.forEach(element -> values.add(element.getAsString()));
        }
        return values;
    }

    /**
     * Writes the marks of the records into the bundled version files that differ, and the statuses into {@code experiments.txt}.
     *
     * @return the names of the versions that changed, and {@code experiments.txt} if it did
     */
    public static List<String> apply(Path root) throws IOException {
        return collect(root, true);
    }

    /**
     * @return the names of the versions whose marks differ from what the records give, and {@code experiments.txt} if
     *         the statuses do, without writing anything
     */
    public static List<String> differing(Path root) throws IOException {
        return collect(root, false);
    }

    private static List<String> collect(Path root, boolean write) throws IOException {
        Path data = root.resolve(ConstantsGenerator.DATA);
        // A preview's record marks the preview, not the release before it
        List<ConstantsGenerator.Bundle> bundles = ConstantsGenerator.readIndex(data);
        Map<String, Path> records = new TreeMap<>();
        try (Stream<Path> captures = Files.list(root.resolve(Layout.BDS))) {
            for (Path capture : captures.filter(Files::isDirectory).sorted().toList()) {
                Path file = capture.resolve("experiments.json");
                if (Files.exists(file)) {
                    JsonObject record = Json.objectOrEmpty(file);
                    String release = ConstantsGenerator.Sources.releaseOf(bundles, record.get("protocol").getAsInt());
                    if (release != null) {
                        records.put(release, capture);
                    }
                }
            }
        }
        List<String> changed = new ArrayList<>();
        List<String> missing = bundles.stream().map(ConstantsGenerator.Bundle::name).filter(name -> !records.containsKey(name)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException("No experiment record (data/bds/<build>/experiments.json) for the bundled versions " + missing
                + ": capture their builds (update)");
        }
        Map<String, ExperimentStatuses> statuses = new TreeMap<>();
        for (Map.Entry<String, Path> entry : records.entrySet()) {
            statuses.put(entry.getKey(), statuses(Json.objectOrEmpty(entry.getValue().resolve("experiments.json"))));
        }
        String table = ExperimentStatusFile.write(statuses, bundles.stream().map(ConstantsGenerator.Bundle::name).toList());
        Path tableFile = data.resolve(ExperimentStatusFile.FILE);
        if (!Files.exists(tableFile) || !Files.readString(tableFile, StandardCharsets.UTF_8).equals(table)) {
            if (write) {
                Files.writeString(tableFile, table, StandardCharsets.UTF_8);
                System.out.println("Experiment statuses: " + ExperimentStatusFile.FILE);
            }
            changed.add(ExperimentStatusFile.FILE);
        }
        for (Map.Entry<String, Path> entry : records.entrySet()) {
            Path file = data.resolve(entry.getKey() + ".nbt");
            byte[] before = Files.readAllBytes(file);
            VanillaData version;
            try (InputStream stream = Files.newInputStream(file)) {
                version = PaletteDataCodec.read(stream);
            }
            Path changedFile = entry.getValue().resolve(CHANGED_ITEMS);
            NbtMap changedItems = Files.exists(changedFile) ? Nbt.readGzip(changedFile) : NbtMap.EMPTY;
            // The data driven blocks are in the property store, which the plain read leaves out
            Map<String, ExperimentContent> marks = marks(Json.objectOrEmpty(entry.getValue().resolve("experiments.json")), creative(version),
                dataDriven(BundledFiles.read(file)), changedItems);
            if (new TreeMap<>(version.experiments()).equals(marks)) {
                continue;
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            PaletteDataCodec.write(version.withExperiments(marks), bytes);
            if (!Arrays.equals(before, bytes.toByteArray())) {
                if (write) {
                    Files.write(file, bytes.toByteArray());
                    System.out.println("Marks of " + entry.getKey() + ": " + marks.keySet());
                }
                changed.add(entry.getKey());
            }
        }
        return changed;
    }
}
