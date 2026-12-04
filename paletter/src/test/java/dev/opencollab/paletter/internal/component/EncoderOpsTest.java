package dev.opencollab.paletter.internal.component;

import dev.opencollab.paletter.Paletter;
import dev.opencollab.paletter.internal.PaletteReportBuilder;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The reports {@link EncoderOps} writes for the component it encodes. */
class EncoderOpsTest {
    private static List<String> reports(java.util.function.Consumer<Ops> describe) {
        Paletter paletter = Paletter.bundled();
        PaletteReportBuilder report = new PaletteReportBuilder();
        WireContext ctx = WireContext.of(paletter.vanillaData(paletter.newest()), report, "pack").subject("test:thing");
        describe.accept(new EncoderOps(ctx, new WireNode(), "minecraft:wearable"));
        return report.warnings().stream().map(e -> e.message().replace(" in " + ctx.version(), "")).toList();
    }

    @Test
    void anUnknownValueIsDroppedWhereNoOtherLeafSendsIt() {
        assertEquals(List.of("test:thing: minecraft:wearable slot = slot.tail has no known wire value; left out"),
            reports(ops -> ops.unknown("slot", "slot.tail", x -> x, Set.of("slot.armor.head"), List.of(), List.of("item_properties.max_stack_size"))));
    }

    @Test
    void anUnknownValueSentThroughAnotherLeafNamesTheLeavesThatKeepTheirDefault() {
        assertEquals(List.of("test:thing: minecraft:wearable slot = slot.tail is sent as minecraft:wearable.slot, but "
                + "item_properties.max_stack_size has no known wire value for it and keeps its default"),
            reports(ops -> ops.unknown("slot", "slot.tail", x -> x, Set.of("slot.armor.head"), List.of("minecraft:wearable.slot"),
                List.of("item_properties.max_stack_size"))));
        assertEquals(List.of("test:thing: minecraft:wearable slot = slot.tail is sent as minecraft:wearable.slot, but "
                + "item_properties.allow_off_hand, item_properties.max_stack_size have no known wire value for it and keep their default"),
            reports(ops -> ops.unknown("slot", "slot.tail", x -> x, Set.of("slot.armor.head"), List.of("minecraft:wearable.slot"),
                List.of("item_properties.allow_off_hand", "item_properties.max_stack_size"))));
    }

    @Test
    void aKnownValueAndEachUnknownValueOfAList() {
        assertEquals(List.of("test:thing: minecraft:wearable tags = c has no known wire value; left out"),
            reports(ops -> ops.unknown("tags", List.of("a", "c"), x -> x, Set.of("a", "b"), List.of(), List.of("tags"))));
    }

    @Test
    void aDropIsTheComponentOfTheOps() {
        assertEquals(List.of("test:thing: minecraft:wearable is not sent to clients (BDS: rejected); left out"),
            reports(ops -> ops.drop("is not sent to clients (BDS: rejected)")));
    }
}
