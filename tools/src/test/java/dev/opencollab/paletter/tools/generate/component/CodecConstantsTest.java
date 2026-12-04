package dev.opencollab.paletter.tools.generate.component;

import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link CodecConstants}: the tables of a codec class, named after their leaf and written once. */
class CodecConstantsTest {
    private static Map<String, CodeBlock> entries(int n) {
        Map<String, CodeBlock> entries = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            entries.put("k" + i, CodeBlock.of("$L", i));
        }
        return entries;
    }

    @Test
    void aTableIsNamedAfterItsLeafAndWrittenOnce() {
        CodecConstants constants = new CodecConstants();
        assertEquals("ALLOW_OFF_HAND", constants.map("item_properties.allow_off_hand", CodecConstants.TABLE, entries(2)));
        // the same table again: the same name
        assertEquals("ALLOW_OFF_HAND", constants.map("item_properties.allow_off_hand", CodecConstants.TABLE, entries(2)));
        // another table of a leaf of that name: a longer name, then a number
        assertEquals("OTHER_ALLOW_OFF_HAND", constants.map("other.allow_off_hand", CodecConstants.TABLE, entries(3)));
        assertEquals("OTHER_ALLOW_OFF_HAND_2", constants.map("other.allow_off_hand", CodecConstants.TABLE, entries(4)));
        assertEquals(List.of("MINECRAFT_WEARABLE", "SLOT"), CodecConstants.segments("minecraft:wearable.slot[]"));
        assertEquals(List.of("DETECTION_RULES", "STOPS_LIQUID_FROM"), CodecConstants.segments("detectionRules[].stopsLiquidFrom"));
    }

    @Test
    void mapOfUpToTenEntriesAndOnlyTheConstantsTheCodeUses() {
        CodecConstants constants = new CodecConstants();
        constants.map("a.small", CodecConstants.TABLE, entries(10));
        constants.map("a.large", CodecConstants.TABLE, entries(11));
        constants.map("a.unused", CodecConstants.TABLE, entries(1));
        List<FieldSpec> fields = constants.fields("Codec.table(SMALL) Codec.table(LARGE)");
        assertEquals(List.of("SMALL", "LARGE"), fields.stream().map(FieldSpec::name).toList());
        assertTrue(fields.get(0).initializer().toString().startsWith("java.util.Map.of(\"k0\", 0"), fields.get(0).toString());
        assertTrue(fields.get(1).initializer().toString().startsWith("java.util.Map.ofEntries(java.util.Map.entry(\"k0\", 0)"), fields.get(1).toString());
    }

    @Test
    void knownValuesAreATablesKeysOrASetOfTheirOwn() {
        CodecConstants constants = new CodecConstants();
        constants.map("x.slot", CodecConstants.TABLE, entries(2));
        assertEquals("SLOT.keySet()", constants.values("slot", Set.of("k0", "k1")).toString());
        assertEquals("SLOT_VALUES", constants.values("slot", Set.of("k0", "k1", "k2")).toString());
    }
}
