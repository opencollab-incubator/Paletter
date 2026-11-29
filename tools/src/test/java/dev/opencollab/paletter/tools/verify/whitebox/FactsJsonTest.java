package dev.opencollab.paletter.tools.verify.whitebox;

import dev.opencollab.paletter.tools.verify.whitebox.ComponentDiscovery.Component;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The JSON a component class becomes in whitebox.json: field order and what is left out. */
class FactsJsonTest {
    private static Component component(String name, String className, boolean network) {
        Component component = new Component();
        component.name = name;
        component.table = new Scan.Table(0, new long[0], className);
        component.network = network;
        component.kind = "block";
        component.writer = new Scan.Facts();
        component.reader = new Scan.Facts();
        return component;
    }

    @Test
    void aSentComponentListsWhatItWritesInOrder() {
        Component sent = component("minecraft:friction", "FrictionDescription", true);
        sent.writer.keys.add("value");
        sent.writer.keys.add("a");
        sent.writer.types.put("value", "float");
        sent.writer.code = "hand";
        sent.overrides.add(3);
        Component unsent = component("minecraft:loot", null, false);
        Component unknown = new Component();
        unknown.name = "minecraft:unknown";
        List<String> notes = new ArrayList<>();
        assertEquals("{\"minecraft:friction\":{\"class\":\"FrictionDescription\",\"network\":true,\"kind\":\"block\",\"writes\":[\"a\",\"value\"],"
                + "\"types\":{\"value\":\"float\"},\"code\":\"hand\",\"hooks\":[3]},"
                + "\"minecraft:loot\":{\"network\":false,\"kind\":\"block\"},"
                + "\"minecraft:unknown\":{\"kind\":\"unknown\"}}",
            new FactsJson(notes).components(List.of(sent, unsent, unknown)).toString());
    }
}
