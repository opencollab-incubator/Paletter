package dev.opencollab.paletter.internal.component;

import dev.opencollab.paletter.Paletter;
import dev.opencollab.paletter.internal.PaletteReportBuilder;
import org.cloudburstmc.nbt.NbtMap;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** {@link Ops#object} and {@link Codec#unset}, both ways. */
class OpsObjectTest {
    private static WireContext context() {
        Paletter paletter = Paletter.bundled();
        return WireContext.of(paletter.vanillaData(paletter.latest()), new PaletteReportBuilder(), "pack").subject("test:thing");
    }

    @Test
    void anUnsetLeafIsWrittenWhereTheFieldOrAnObjectItIsInIsNotSet() {
        WireNode out = new WireNode();
        out.put("inner", 1);
        Ops ops = new EncoderOps(context(), out, "minecraft:test");
        ops.field("set", Codec.STRING.unset("none"), "value", x -> x, v -> { });
        ops.field("unset", Codec.STRING.unset("none"), "value", x -> null, v -> { });
        ops.field("plain", Codec.STRING, "value", x -> null, v -> { });
        // the object is not set: its leaf's unset applies (REMOVE leaves the leaf out)
        ops.object("holder", x -> (String) null, v -> { }, (o, x) -> {
            o.field("inner", Codec.INT.unset(Codec.REMOVE), x, String::length, v -> { });
            return o.build(x, () -> x);
        });
        assertEquals(NbtMap.builder().putString("set", "value").putString("unset", "none").build(), out.build());
    }

    @Test
    void anObjectDecodesOnlyIfAFieldBelowItDid() {
        List<String> set = new ArrayList<>();
        DecoderOps with = new DecoderOps(context(), NbtMap.builder().putInt("inner", 5).build());
        describe(with, set);
        assertEquals(List.of("built 5"), set);
        // nothing below it decoded: not built (a builder that would fail is not asked) and not set
        set.clear();
        DecoderOps without = new DecoderOps(context(), NbtMap.EMPTY);
        describe(without, set);
        assertEquals(List.of(), set);
        assertEquals(List.of(), without.unrecoverable());
    }

    private static void describe(Ops ops, List<String> set) {
        ops.object((String) null, x -> x, set::add, (o, x) -> {
            int[] inner = {-1};
            o.field("inner", Codec.INT, x, String::length, v -> inner[0] = v);
            return o.build(x, () -> {
                if (inner[0] < 0) {
                    throw new IllegalStateException("inner is required");
                }
                return "built " + inner[0];
            });
        });
    }
}
