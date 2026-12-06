package dev.opencollab.paletter.tools.capture.bds;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScriptApiDumpTest {
    @Test
    void everyPotionEffectGetsAnArrowLootTable() {
        Map<String, String> tables = ScriptApiDump.lootTables(List.of("minecraft:water", "minecraft:long_nightvision"));
        assertEquals(List.of("loot_tables/paletter/arrow_water.json", "loot_tables/paletter/arrow_long_nightvision.json"), List.copyOf(tables.keySet()));

        // The table is the one the add-on loots: one arrow with set_potion of the effect's path (the add-on names the file by it)
        JsonObject entry = JsonParser.parseString(tables.get("loot_tables/paletter/arrow_long_nightvision.json")).getAsJsonObject()
            .getAsJsonArray("pools").get(0).getAsJsonObject().getAsJsonArray("entries").get(0).getAsJsonObject();
        assertEquals("minecraft:arrow", entry.get("name").getAsString());
        JsonObject function = entry.getAsJsonArray("functions").get(0).getAsJsonObject();
        assertEquals("set_potion", function.get("function").getAsString());
        assertEquals("long_nightvision", function.get("id").getAsString());
    }

    @Test
    void noEffectsGiveNoTables() {
        assertEquals(Map.of(), ScriptApiDump.lootTables(List.of()));
    }

    @Test
    void theEducationDumpAddsOnlyItsOwnItems() {
        String dump = "{\"items\":{\"minecraft:stick\":{\"max_stack\":64}},\"errors\":[]}";
        String education = "{\"items\":{\"minecraft:stick\":{\"max_stack\":1},\"minecraft:element_1\":{\"max_stack\":64}},\"errors\":[]}";
        assertEquals("{\"items\":{\"minecraft:stick\":{\"max_stack\":64},\"minecraft:element_1\":{\"max_stack\":64}},\"errors\":[]}",
            ScriptApiDump.withItemsOf(dump, education));
    }

    @Test
    void theItemsOnlyTheEducationDumpListsAreKnownAndADumpBeforeItIsComparedWithoutThem() {
        JsonObject base = JsonParser.parseString("{\"minecraft:stick\":{},\"minecraft:apple\":{}}").getAsJsonObject();
        JsonObject education = JsonParser.parseString("{\"minecraft:stick\":{},\"minecraft:element_1\":{},\"minecraft:balloon\":{}}").getAsJsonObject();
        java.util.Set<String> only = ScriptApiDump.educationOnly(base, education);
        assertEquals(java.util.Set.of("minecraft:element_1", "minecraft:balloon"), only);

        // A dump that lists none of them was captured before the Education Edition dump ran
        assertTrue(ScriptApiDump.predatesEducation(List.of("minecraft:stick", "minecraft:apple"), only));
        // One that lists any of them was not, and nothing is left out: a removed item is a change
        assertFalse(ScriptApiDump.predatesEducation(List.of("minecraft:stick", "minecraft:balloon"), only));
        // Without an Education Edition dump there is nothing to leave out
        assertFalse(ScriptApiDump.predatesEducation(List.of("minecraft:stick"), java.util.Set.of()));
    }
}
