package dev.opencollab.paletter.tools.generate.component;

import dev.opencollab.paletter.tools.generate.component.ApiModel.Comp;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Kind;
import dev.opencollab.paletter.tools.generate.component.ApiModel.Window;
import dev.opencollab.paletter.tools.generate.component.ComponentGenerator.GenerationException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

import static dev.opencollab.paletter.tools.generate.component.ComponentGeneratorTest.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link SharedLeaves}: the owner of a leaf several components write, and the encoders that keep its value. */
class SharedLeavesTest {
    private static Comp item(String name, String rules) {
        Comp c = new Comp();
        c.id = "item:" + name;
        c.name = name;
        c.kind = Kind.ITEM;
        c.windows.add(new Window(Integer.MIN_VALUE, Integer.MAX_VALUE,
            json("{\"status\": \"sent\", \"fields\": {\"value\": {\"status\": \"inferred\", \"rules\": " + rules + "}}}")));
        return c;
    }

    private static final String IDENTITY = "[{\"kind\": \"identity\", \"nbt\": \"int\", \"wire\": \"item_properties.max\"}]";
    private static final String TABLE = "[{\"kind\": \"table\", \"table\": {\"a\": \"1\", \"b\": \"64\"}, \"nbt\": \"int\", \"wire\": \"item_properties.max\"}]";

    @Test
    void theComponentThatCarriesTheValueOwnsTheLeaf() {
        ApiModel model = new ApiModel();
        model.components.add(item("test:max", IDENTITY));
        model.components.add(item("test:wear", TABLE));
        assertEquals(Map.of("item_properties.max", "item:test:max"), SharedLeaves.owners(model, Kind.ITEM));
    }

    @Test
    void aLeafOfOneComponentIsNotShared() {
        ApiModel model = new ApiModel();
        model.components.add(item("test:wear", TABLE));
        assertEquals(Map.of(), SharedLeaves.owners(model, Kind.ITEM));
    }

    @Test
    void aLeafWithoutASingleOwnerFails() {
        ApiModel two = new ApiModel();
        two.components.add(item("test:max", IDENTITY));
        two.components.add(item("test:other", IDENTITY));
        assertTrue(assertThrows(GenerationException.class, () -> SharedLeaves.owners(two, Kind.ITEM)).getMessage().contains("item_properties.max"));
        ApiModel none = new ApiModel();
        none.components.add(item("test:wear", TABLE));
        none.components.add(item("test:other", TABLE));
        assertThrows(GenerationException.class, () -> SharedLeaves.owners(none, Kind.ITEM));
    }

    /** The committed model: max_stack_size and allow_off_hand own their item_properties leaves, wearable's table defers. */
    @Test
    void theCommittedEncodersKeepTheOwnersValue() throws IOException {
        Path root = Path.of(System.getProperty("paletter.root", ".."));
        Map<String, String> files = ComponentGenerator.generate(ComponentGenerator.read(root.resolve("data/model"), Main.version(root),
            Main.context(root)));
        String wire = Encoders.item(files);
        // one field verb: EncoderOps puts an owned leaf by ComponentIndex.OWNERS
        assertTrue(wire.contains("ops.field(\"item_properties.max_stack_size\", Codec.INT, c, MaxStackSize::value, b::value);"), wire);
        assertTrue(wire.contains("ops.field(\"item_properties.allow_off_hand\", Codec.BOOL, c, AllowOffHand::value, b::value);"), wire);
        assertTrue(wire.contains("ops.field(\"item_properties.max_stack_size\", Codec.table(MAX_STACK_SIZE).xmap("), wire);
        assertTrue(wire.contains("ops.field(\"item_properties.allow_off_hand\", Codec.table(ALLOW_OFF_HAND).xmap("), wire);
        String index = files.get("dev/opencollab/paletter/internal/component/ComponentIndex.java");
        assertTrue(index.contains("OWNERS = Map.ofEntries(Map.entry(\"item_properties.allow_off_hand\", \"minecraft:allow_off_hand\"), "
            + "Map.entry(\"item_properties.max_stack_size\", \"minecraft:max_stack_size\"));"), index);
    }
}
