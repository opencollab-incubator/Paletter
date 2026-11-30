package dev.opencollab.paletter.tools.capture.addon;

import com.google.gson.JsonObject;
import dev.opencollab.paletter.tools.model.Fixtures;
import dev.opencollab.paletter.tools.model.Model;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A component only newer schema formats have is written in the oldest of them; every other file keeps the add-on's format. */
class ComponentFormatTest {
    private static final String MODEL = """
        {"source": "test", "commit": "test", "license": "test", "formatNotes": [], "components": [
          {"id": "block:minecraft:old", "kind": "block", "category": "component", "name": "minecraft:old", "status": "active",
           "doc": "", "page": "", "experiments": [], "notes": [], "forms": [{"type": "object"}],
           "fields": [{"path": "n", "types": [{"type": "integer"}], "required": false, "defaultValue": 1, "enumValues": [], "examples": [], "doc": ""}]}
        ]}""";
    private static final String FIXTURES = """
        {"formatVersion": "1.26.60", "filler": {}, "errata": [], "mapKeys": {"default": "k"}, "context": {}, "skip": {}, "requires": {}, "samples": {}}""";
    /** {@code old} is in 1.26.60 (and the formats after it), {@code stable} from 1.26.70 on, {@code unstable} in beta alone. */
    private static final String SCHEMA = """
        {"bdsVersion": "1.26.99.1", "formats": {"block": ["1.26.60", "1.26.70", "beta"]}, "block": {
         "minecraft:old": [{"formats": ["1.26.60"], "root": {"types": ["object"]}, "fields": {"n": {"types": ["integer"]}}},
                           {"formats": ["1.26.70", "beta"], "root": {"types": ["object"]}, "fields": {"m": {"types": ["integer"], "required": true}}}],
         "minecraft:stable": [{"formats": ["1.26.70", "beta"], "root": {"types": ["object"]}, "fields": {}}],
         "minecraft:unstable": [{"formats": ["beta"], "root": {"types": ["object"], "runtimeConstraint": "This field requires the 'upcoming_creator_features' experimental toggle to be active."}, "fields": {"flag": {"types": ["boolean"], "required": true}}}]}}""";

    private static AddonGenerator generator(Path root, String format) throws IOException {
        Path model = Files.createDirectories(root.resolve("model"));
        Files.writeString(model.resolve("components.json"), MODEL);
        Files.writeString(model.resolve("fixtures.json"), FIXTURES);
        Files.writeString(model.resolve("bds-feedback.json"), "{}");
        Files.createDirectories(root.resolve("bds/1.26.99.1"));
        Files.writeString(root.resolve("bds/1.26.99.1/schema.json"), SCHEMA);
        return new AddonGenerator(Model.read(model.resolve("components.json")), Fixtures.read(model), format);
    }

    private static Set<String> formatsOf(AddonGenerator generator, String component) {
        return generator.variants().stream().filter(v -> v.componentId().equals(component))
            .map(v -> v.definition().get("format_version").getAsString()).collect(java.util.stream.Collectors.toSet());
    }

    @Test
    void aComponentOfANewerFormatIsWrittenInTheOldestOneThatHasIt(@TempDir Path root) throws IOException {
        AddonGenerator generator = generator(root, "1.26.60");
        assertEquals(Set.of("1.26.60"), formatsOf(generator, "block:minecraft:old"), "the rest of the add-on keeps its format");
        assertEquals(Set.of("1.26.70"), formatsOf(generator, "block:minecraft:stable"));
        assertEquals(Set.of("beta"), formatsOf(generator, "block:minecraft:unstable"));
        // Their fields come from that format's definition
        assertNotNull(generator.model().component("block:minecraft:unstable").field("flag"));
        assertTrue(generator.model().component("block:minecraft:unstable").field("flag").required());
        // and the experiment its runtime constraint names
        assertEquals(java.util.List.of("Upcoming Creator Features"), generator.model().component("block:minecraft:unstable").experiments());
    }

    @Test
    void aComponentWithOtherFieldsInANewerFormatIsAlsoWrittenInIt(@TempDir Path root) throws IOException {
        AddonGenerator generator = generator(root, "1.26.60");
        // the variants of the add-on's own format stay as they are, the newer ones are separate and not read as the component's
        assertEquals(Set.of("1.26.60"), formatsOf(generator, "block:minecraft:old"));
        assertEquals(Set.of("1.26.70"), formatsOf(generator, "block:minecraft:old@1.26.70"));
        var newer = generator.variants().stream().filter(v -> v.componentId().equals("block:minecraft:old@1.26.70")).toList();
        assertTrue(newer.stream().allMatch(v -> v.role().startsWith(AddonGenerator.NEWER)), newer.toString());
        assertTrue(newer.stream().anyMatch(v -> v.role().equals("newer-field") && v.path().equals("m")));
        assertTrue(newer.stream().noneMatch(v -> v.path().equals("n")), "only the newer format's fields");
        assertTrue(generator.variants().stream().filter(v -> v.componentId().equals("block:minecraft:old")).noneMatch(v -> v.path().equals("m")));
        // the file's identifiers are valid and distinct
        assertEquals(generator.variants().size(), generator.variants().stream().map(AddonGenerator.Variant::identifier).distinct().count());
        assertTrue(newer.stream().allMatch(v -> v.identifier().matches("paletter:b_[a-z0-9_]+")), newer.toString());
        // stable-only components and the first format have nothing newer
        assertTrue(generator.variants().stream().noneMatch(v -> v.componentId().equals("block:minecraft:stable@1.26.70")));
        assertEquals(java.util.List.of("1.26.70"), Fixtures.read(root.resolve("model")).forFormat("1.26.60").newerFormats("block:minecraft:old"));
    }

    @Test
    void aRebuiltVariantKeepsTheFormatOfItsComponent(@TempDir Path root) throws IOException {
        AddonGenerator generator = generator(root, "1.26.60");
        JsonObject beta = generator.definitionOf("block:minecraft:unstable", "paletter:x", "control", null);
        assertEquals("beta", beta.get("format_version").getAsString());
        assertEquals("1.26.60", generator.definitionOf("block:minecraft:old", "paletter:x", "control", null).get("format_version").getAsString());
        assertEquals("1.26.70", generator.definitionOf("block:minecraft:old@1.26.70", "paletter:x", "newer-control", null).get("format_version").getAsString());
    }

    @Test
    void anAddonOfANewerFormatHasNoSuchComponent(@TempDir Path root) throws IOException {
        AddonGenerator generator = generator(root, "1.26.70");
        assertEquals(Set.of("1.26.70"), formatsOf(generator, "block:minecraft:stable"));
        assertEquals(Set.of("1.26.70"), formatsOf(generator, "block:minecraft:old"));
        assertTrue(generator.variants().stream().noneMatch(v -> v.componentId().contains(AddonGenerator.AT)), "nothing is newer than the add-on");
        // Only a beta-only component still needs beta
        assertEquals(Set.of("beta"), formatsOf(generator, "block:minecraft:unstable"));
        assertNull(Fixtures.read(root.resolve("model")).forFormat("1.26.70").componentFormat("block:minecraft:old"));
    }
}
