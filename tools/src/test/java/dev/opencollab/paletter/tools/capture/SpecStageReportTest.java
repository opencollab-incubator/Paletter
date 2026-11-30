package dev.opencollab.paletter.tools.capture;

import dev.opencollab.paletter.tools.model.infer.SpecDiff.Change;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SpecStageReportTest {
    private static Change change(String component, String variant, String path) {
        return new Change(component, variant, "label", path, "0 (byte)", "1 (byte)");
    }

    @Test
    void aFieldChangedInSeveralComponentsNamesTheirNumberInTheComponentCell() {
        List<String> table = SpecStage.fieldTable(List.of(
            change("item:minecraft:a", "a1", "item_properties.allow_off_hand"), change("item:minecraft:a", "a2", "item_properties.allow_off_hand"),
            change("item:minecraft:b", "b1", "item_properties.allow_off_hand"),
            change("item:minecraft:c", "c1", "minecraft:c.value")), List.of("offhand_parity"));
        assertEquals("| 2 components | `item_properties.allow_off_hand` | `0 (byte)` | `1 (byte)` | 3 variants | offhand_parity |", table.get(2));
        assertEquals("| `item:minecraft:c` | `minecraft:c.value` | `0 (byte)` | `1 (byte)` | 1 variants |  |", table.get(3));
    }
}
