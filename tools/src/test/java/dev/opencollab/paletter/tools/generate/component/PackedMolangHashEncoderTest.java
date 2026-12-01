package dev.opencollab.paletter.tools.generate.component;

import com.google.gson.JsonObject;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.GenerationException;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.Inputs;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The packed bits, Molang and hash ordered set rules have no generic codec (every field of today's data with one has a hand
 * codec): a field with only such a rule fails the generation, naming the rule.
 */
class PackedMolangHashEncoderTest {
    private static JsonObject json(String text) {
        return ComponentGeneratorTest.json(text);
    }

    /** A synthetic block component of one field and its rule; the generation fails with the message. */
    private static String fails(String type, String rule) {
        Inputs in = ComponentGeneratorTest.inputs();
        in.components().getAsJsonArray("components").add(json("""
            {"id": "block:test:cube", "kind": "block", "category": "component", "name": "test:cube", "status": "active",
             "doc": "A cube.", "page": "", "experiments": [], "forms": [{"type": "object"}], "notes": [],
             "fields": [
               {"path": "value", "types": [%s], "required": false, "enumValues": [], "examples": [], "doc": "A value."}
             ]}""".formatted(type)));
        in.mappings().getAsJsonObject("components").add("block:test:cube", json("""
            {"windows": [{"status": "sent", "wire": ["test:cube"], "protocols": [100, 200],
             "fields": {"value": {"status": "inferred", "rules": [%s]}}}]}""".formatted(rule)));
        return assertThrows(GenerationException.class, () -> ComponentGenerator.generate(in)).getMessage();
    }

    @Test
    void aPackedBitNamesAHandCodec() {
        String message = fails("{\"type\": \"boolean\"}",
            "{\"kind\": \"packed-bits\", \"mask\": 1, \"base\": 5, \"nbt\": \"byte\", \"tags\": [], \"wire\": \"test:cube.packed\"}");
        assertTrue(message.contains("packed-bits") && message.contains("name a hand codec"), message);
    }

    @Test
    void molangNamesAHandCodec() {
        String message = fails("{\"type\": \"string\"}", "{\"kind\": \"molang\", \"nbt\": \"string\", \"tags\": [], \"wire\": \"test:cube.visible\"}");
        assertTrue(message.contains("molang") && message.contains("name a hand codec"), message);
    }

    @Test
    void aHashOrderedSetNamesAHandCodec() {
        String message = fails("{\"type\": \"array\", \"items\": {\"type\": \"string\"}}",
            "{\"kind\": \"hash-ordered-set\", \"nbt\": \"string\", \"tags\": [], \"wire\": \"test:cube.locked[]\"}");
        assertTrue(message.contains("hash-ordered-set") && message.contains("name a hand codec"), message);
    }
}
