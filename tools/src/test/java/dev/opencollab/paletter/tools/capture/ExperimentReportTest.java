package dev.opencollab.paletter.tools.capture;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The update report's table per experiment run, on the committed runs of BDS 1.26.70.26. */
class ExperimentReportTest {
    private static final Path SPEC = Path.of(System.getProperty("paletter.root", "..")).resolve("data/bds/1.26.70.26/spec");

    @Test
    void eachToggleSaysWhatItGatesAndWhichValuesItChanges() throws Exception {
        Map<String, List<String>> tables = ExperimentReport.tables(SPEC);
        assertTrue(tables.get("offhand_parity").stream().anyMatch(row -> row.startsWith("| value |")
            && row.endsWith("| `item item_properties.allow_off_hand` | `0 (byte)` | `1 (byte)` | 1419 |")), tables.get("offhand_parity").toString());
        assertTrue(tables.get("upcoming_creator_features").stream().anyMatch(row -> row.startsWith("| gates | `block:minecraft:climbable`")),
            tables.get("upcoming_creator_features").toString());
        assertTrue(tables.get("voxel_shapes").stream().anyMatch(row -> row.startsWith("| gates | `block:minecraft:collision_box@1.26.70`")),
            tables.get("voxel_shapes").toString());
        assertEquals(1, tables.get("nether_spawning_balance").size(), "a toggle that changes nothing is one line");
    }
}
