package dev.opencollab.paletter.tools.importer;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.opencollab.paletter.internal.data.ExperimentContent;
import org.cloudburstmc.nbt.NbtMap;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The experiment marks of the bundled versions, from the experiment records of the BDS captures. */
class ExperimentMarksTest {

    @Test
    void marksAreWhatCurrentTogglesAdd() {
        JsonObject record = JsonParser.parseString("""
            {
              "bdsVersion": "1.0.0", "protocol": 100,
              "toggles": {
                "drop": {"status": "current", "content": {
                  "itemsAdded": ["test:b"], "itemsChanged": ["test:changed"], "scriptItemsAdded": ["test:a", "test:b"],
                  "blocksAdded": ["test:block"], "dataDrivenBlocks": ["test:driven", "test:block"],
                  "creativeAdded": ["test:old", "test:first", "test:potion:5", "test:fresh_potion:5"]}},
                "empty": {"status": "current", "content": {"itemsAdded": [], "blocksAdded": [], "creativeAdded": []}},
                "retired": {"status": "retired"},
                "gone": {"status": "retired", "content": {"itemsAdded": ["test:ignored"]}}
              }
            }
            """).getAsJsonObject();
        Map<String, ExperimentContent> marks = ExperimentMarks.marks(record, Set.of("test:old", "test:potion"), Set.of(), CHANGED);
        assertEquals(List.of("drop"), List.copyOf(marks.keySet()));
        ExperimentContent drop = marks.get("drop");
        // Added and Script API items, and the items the toggle puts into the creative inventory first (not the potion
        // variants of an item that was there); not the item it only changes
        assertEquals(List.of("test:a", "test:b", "test:first", "test:fresh_potion"), drop.items());
        assertEquals(List.of("test:block", "test:driven"), drop.blocks());
        assertEquals(List.of("test:old", "test:first", "test:potion:5", "test:fresh_potion:5"), drop.creative());
        // The changed item carries its captured values with the toggle
        assertEquals(Map.of("test:changed", new ExperimentContent.ItemValues(2, true, VALUES)), drop.changedItems());
    }

    /** The captured values with the toggle, as {@code update} writes them next to the record. */
    private static final NbtMap VALUES = NbtMap.builder().putCompound("components", NbtMap.builder().putByte("flag", (byte) 1).build()).build();
    private static final NbtMap CHANGED = NbtMap.builder().putCompound("drop", NbtMap.builder().putCompound("test:changed",
        NbtMap.builder().putInt("version", 2).putBoolean("componentBased", true).putCompound("data", VALUES).build()).build()).build();

    private static JsonObject changing(String items, String dataDriven) {
        return JsonParser.parseString("""
            {"bdsVersion": "1.0.0", "protocol": 100, "toggles": {"drop": {"status": "current", "content": {
              "itemsAdded": [], "itemsChanged": [%s], "dataDrivenBlocks": [%s], "creativeAdded": []}}}}
            """.formatted(items, dataDriven)).getAsJsonObject();
    }

    /** A changed item needs its captured values: without them the mark would serve the values without the toggle. */
    @Test
    void aChangedItemWithoutCapturedValuesFails() {
        JsonObject record = changing("\"test:changed\", \"test:other\"", "");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> ExperimentMarks.marks(record, Set.of(), Set.of(), CHANGED));
        assertTrue(e.getMessage().contains("test:changed"), e.getMessage());
        assertThrows(IllegalStateException.class, () -> ExperimentMarks.marks(changing("\"test:changed\"", ""), Set.of(), Set.of(), NbtMap.EMPTY));
    }

    /** A data driven block the version has without the toggle is changed, not added; its values with the toggle are not kept. */
    @Test
    void aChangedDataDrivenBlockFails() {
        JsonObject record = changing("", "\"test:driven\"");
        assertEquals(List.of("test:driven"), ExperimentMarks.marks(record, Set.of(), Set.of(), NbtMap.EMPTY).get("drop").blocks());
        assertThrows(IllegalStateException.class, () -> ExperimentMarks.marks(record, Set.of(), Set.of("test:driven"), NbtMap.EMPTY));
    }

    /** The statuses are the record's; a toggle without one fails instead of being guessed. */
    @Test
    void statusesAreTheRecordsAndNeverGuessed() {
        JsonObject record = JsonParser.parseString("""
            {"bdsVersion": "1.0.0", "protocol": 100, "toggles": {"on": {"status": "always-on"}, "drop": {"status": "current"},
              "gone": {"status": "retired"}}}
            """).getAsJsonObject();
        assertEquals(dev.opencollab.paletter.data.ExperimentStatuses.of(List.of("on"), List.of("drop"), List.of("gone")), ExperimentMarks.statuses(record));
        assertThrows(IllegalStateException.class, () -> ExperimentMarks.statuses(JsonParser.parseString(
            "{\"bdsVersion\": \"1.0.0\", \"protocol\": 100, \"toggles\": {\"drop\": {}}}").getAsJsonObject()));
    }

    /** The committed marks of every bundled version are what its captures give (run {@code experiment-marks} to refresh). */
    @Test
    void committedMarksAreWhatTheCapturesGive() throws IOException {
        Path root = Path.of(System.getProperty("paletter.root", ".."));
        assertEquals(List.of(), ExperimentMarks.differing(root));
    }
}
