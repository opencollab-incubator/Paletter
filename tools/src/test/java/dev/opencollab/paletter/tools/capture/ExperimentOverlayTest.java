package dev.opencollab.paletter.tools.capture;

import com.google.gson.JsonObject;
import dev.opencollab.paletter.tools.Json;
import dev.opencollab.paletter.tools.importer.Nbt;
import dev.opencollab.paletter.tools.model.rule.Leaf;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An experiment run is kept as what differs from the capture without experiments, and read back over it. */
class ExperimentOverlayTest {
    private static NbtMap item(String name, int offHand) {
        return NbtMap.builder().putString("name", name).putBoolean("componentBased", true).putCompound("data", NbtMap.builder()
            .putCompound("components", NbtMap.builder().putCompound("item_properties", NbtMap.builder()
                .putByte("allow_off_hand", (byte) offHand).build()).build()).build()).build();
    }

    private static NbtMap block(String name) {
        return NbtMap.builder().putString("name", name).putCompound("properties", NbtMap.builder()
            .putCompound("components", NbtMap.builder().putCompound("minecraft:climbable", NbtMap.EMPTY).build()).build()).build();
    }

    private static void capture(Path dir, List<NbtMap> items, List<NbtMap> blocks) throws Exception {
        Files.createDirectories(dir);
        Nbt.writeGzip(dir.resolve(ExperimentOverlay.ITEMS), NbtMap.builder().putList("items", NbtType.COMPOUND, items).build());
        Nbt.writeGzip(dir.resolve(ExperimentOverlay.BLOCKS), NbtMap.builder().putList("blocks", NbtType.COMPOUND, blocks).build());
    }

    @Test
    void aRunKeepsTheChangedDefinitionsOnlyAndReadsBackOverTheCapture(@TempDir Path tmp) throws Exception {
        Path spec = tmp.resolve("spec");
        capture(spec, List.of(item("paletter:a", 0), item("paletter:b", 0)), List.of());
        Map<String, List<String>> log = Map.of("paletter:gated", List.of("ERROR [Blocks] blocks/gated.json | needs the experiment"));
        Path custom = tmp.resolve("custom");
        // the toggle sets allow_off_hand on a, leaves b alone and makes BDS take the gated block
        capture(custom, List.of(item("paletter:a", 1), item("paletter:b", 0)), List.of(block("paletter:gated")));
        Path run = tmp.resolve(ExperimentOverlay.DIRECTORY).resolve("some_toggle");

        int changed = ExperimentOverlay.write(run, "some_toggle", "1.0.0.1", 1, List.of("some_toggle=true"), SpecCapture.leaves(spec), log, custom, Map.of());

        assertEquals(2, changed);
        JsonObject variants = Json.object(run.resolve(ExperimentOverlay.CHANGES)).getAsJsonObject("variants");
        assertEquals(List.of("paletter:a", "paletter:gated"), List.copyOf(variants.keySet()));
        assertEquals("{\"without\":\"0 (byte)\",\"with\":\"1 (byte)\"}", variants.getAsJsonObject("paletter:a").getAsJsonObject("wire")
            .get("item item_properties.allow_off_hand").toString());
        assertEquals(List.of("paletter:a"), Nbt.read(run.resolve(ExperimentOverlay.ITEMS)).getList("items", NbtType.COMPOUND).stream()
            .map(entry -> entry.getString("name")).toList(), "only the changed items are kept");

        Map<String, Map<String, Leaf>> leaves = new LinkedHashMap<>(SpecCapture.leaves(spec));
        Map<String, List<String>> runLog = new LinkedHashMap<>(log);
        ExperimentOverlay.apply(run, leaves, runLog);
        assertEquals(new Leaf("byte", (byte) 1), leaves.get("item paletter:a").get("item_properties.allow_off_hand"));
        assertEquals(new Leaf("byte", (byte) 0), leaves.get("item paletter:b").get("item_properties.allow_off_hand"));
        assertTrue(leaves.containsKey("block paletter:gated"));
        assertFalse(runLog.containsKey("paletter:gated") && !runLog.get("paletter:gated").isEmpty(), "taken with the toggle: no error");
        assertEquals(Map.of("some_toggle", run), ExperimentOverlay.runs(spec));
    }
}
