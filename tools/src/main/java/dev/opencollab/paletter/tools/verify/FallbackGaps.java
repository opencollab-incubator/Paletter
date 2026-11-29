package dev.opencollab.paletter.tools.verify;

import dev.opencollab.paletter.tools.importer.Importer;
import dev.opencollab.paletter.internal.block.BlockStates;
import dev.opencollab.paletter.data.DataVersion;
import dev.opencollab.paletter.internal.data.PaletteDataCodec;
import dev.opencollab.paletter.internal.data.VanillaData;
import dev.opencollab.paletter.internal.data.VanillaItem;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Reports what the bundled versions do not cover for each other: every block and item of the newest version that an
 * older version lacks. Paletter bundles no fallbacks, so these fall back to {@code minecraft:unknown} unless a consumer
 * defines a fallback ({@code Fallbacks.builder()} of {@code Paletter.builder()}). Nothing here is an error; the
 * list is what a consumer has to decide about.
 */
public final class FallbackGaps {
    private final Path output;
    /**
     * Per older version, the content of the newest version it lacks. Filled by {@link #collect}.
     */
    final Map<String, List<String>> defaulted = new LinkedHashMap<>();
    /**
     * Per older version, content it only has behind an experiment toggle that the newest version has without one. The
     * older palette would send it to clients that never enabled the toggle, unless a consumer defines a fallback with
     * {@code force}. Filled by {@link #collect}.
     */
    final Map<String, List<String>> gated = new LinkedHashMap<>();

    public FallbackGaps(Path output) {
        this.output = output;
    }

    /** Prints, per older version, what it lacks and what it only has behind a toggle. A report: it never fails. */
    public void print() throws IOException {
        collect(false);
        defaulted.forEach((version, list) -> System.out.println("  " + version + ": " + list.size()
            + " falls back to unknown unless a consumer defines a fallback: " + list));
        gated.forEach((version, list) -> System.out.println("  " + version + ": " + list.size()
            + " only exist behind an experiment toggle there; they are sent to every client unless a consumer defines a force fallback: " + list));
    }

    /**
     * Fills {@link #defaulted} and {@link #gated}.
     *
     * @param includePreviews also treat preview versions of {@code versions.txt} as bundled (the newest one then
     *                        defines the content older versions are compared with); by default they are ignored
     */
    void collect(boolean includePreviews) throws IOException {
        List<VanillaData> versions = new ArrayList<>();
        for (Importer.IndexEntry entry : Importer.readIndex(output)) {
            if (entry.preview() && !includePreviews) {
                continue;
            }
            try (InputStream stream = Files.newInputStream(output.resolve(entry.name() + ".nbt"))) {
                versions.add(PaletteDataCodec.read(stream));
            }
        }
        defaulted.clear();
        gated.clear();
        VanillaData latest = versions.getLast();
        for (VanillaData data : versions.subList(0, versions.size() - 1)) {
            DataVersion version = data.version();
            List<String> missing = missing(data, latest);
            if (!missing.isEmpty()) {
                defaulted.put(version.name(), missing);
            }
            List<String> experimental = gatedContent(data, latest);
            if (!experimental.isEmpty()) {
                gated.put(version.name(), experimental);
            }
            System.out.println(version + ": " + missing.size() + " blocks and items of " + latest.version()
                + " are missing and fall back to unknown unless a consumer defines a fallback; " + experimental.size()
                + " only exist behind an experiment there");
        }
    }

    /**
     * @return the blocks and items of {@code latest} that {@code data} lacks, as {@code block <id>} / {@code item <id>}
     */
    public static List<String> missing(VanillaData data, VanillaData latest) {
        List<String> missing = new ArrayList<>();
        Set<String> blocks = blockNames(data);
        for (String block : new TreeSet<>(blockNames(latest))) {
            if (!blocks.contains(block)) {
                missing.add("block " + block);
            }
        }
        Set<String> items = itemNames(data);
        for (String item : new TreeSet<>(itemNames(latest))) {
            if (!items.contains(item)) {
                missing.add("item " + item);
            }
        }
        return missing;
    }

    /**
     * With experiment marks (versions captured with experiments): content an older version only has behind a toggle,
     * but the newest version has without one.
     *
     * @return as {@code block <id> (<toggles>)} / {@code item <id> (<toggles>)}
     */
    public static List<String> gatedContent(VanillaData data, VanillaData latest) {
        List<String> gated = new ArrayList<>();
        if (data.experiments().isEmpty()) {
            return gated;
        }
        Set<String> blocks = blockNames(data);
        for (String block : blockNames(latest)) {
            List<String> toggles = data.experimentsOfBlock(block);
            if (blocks.contains(block) && !toggles.isEmpty() && latest.experimentsOfBlock(block).isEmpty()) {
                gated.add("block " + block + " (" + String.join(", ", toggles) + ")");
            }
        }
        Set<String> items = itemNames(data);
        for (String item : itemNames(latest)) {
            List<String> toggles = data.experimentsOfItem(item);
            if (items.contains(item) && !toggles.isEmpty() && latest.experimentsOfItem(item).isEmpty()) {
                gated.add("item " + item + " (" + String.join(", ", toggles) + ")");
            }
        }
        return gated;
    }

    private static Set<String> blockNames(VanillaData data) {
        Set<String> names = new LinkedHashSet<>();
        data.blockStates().forEach(state -> names.add(BlockStates.name(state)));
        return names;
    }

    private static Set<String> itemNames(VanillaData data) {
        Set<String> names = new LinkedHashSet<>();
        for (VanillaItem item : data.items()) {
            names.add(item.identifier());
        }
        return names;
    }
}
