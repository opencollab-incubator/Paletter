package dev.opencollab.paletter.tools.generate.component;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Several experiment overlays of one window merged: what each changes, and what two change differently. */
class OverlayMergeTest {
    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    @Test
    void theWordingOfADropComesFromTheOverlayThatChangesIt() {
        JsonObject base = json("{\"protocols\": [1], \"status\": \"inferred\", \"wire\": \"a\", \"fields\": {}}");
        Map<String, JsonObject> overlays = new LinkedHashMap<>();
        overlays.put("one", json("{\"status\": \"rejected\", \"wire\": \"a\", \"fields\": {}, \"unknownToBds\": true, \"note\": \"unknown member\","
            + " \"baseRejected\": \"not present in the Schema\"}"));
        overlays.put("two", json("{\"status\": \"inferred\", \"wire\": \"a\", \"fields\": {}}"));
        OverlayMerge.Result result = OverlayMerge.merge(base, overlays);
        assertNull(result.conflict());
        assertEquals("rejected", result.mapping().get("status").getAsString());
        assertTrue(result.mapping().get("unknownToBds").getAsBoolean());
        assertEquals("unknown member", result.mapping().get("note").getAsString());
        assertEquals("not present in the Schema", result.mapping().get("baseRejected").getAsString());
    }

    @Test
    void twoOverlaysWithDifferentNotesConflict() {
        JsonObject base = json("{\"protocols\": [1], \"status\": \"rejected\", \"note\": \"base\"}");
        Map<String, JsonObject> overlays = new LinkedHashMap<>();
        overlays.put("one", json("{\"status\": \"rejected\", \"note\": \"first\"}"));
        overlays.put("two", json("{\"status\": \"rejected\", \"note\": \"second\"}"));
        assertEquals("one and two change note differently", OverlayMerge.merge(base, overlays).conflict());
    }
}
