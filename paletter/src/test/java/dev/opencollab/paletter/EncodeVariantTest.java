package dev.opencollab.paletter;

import dev.opencollab.paletter.block.BlockProperty;
import dev.opencollab.paletter.block.CustomBlock;
import dev.opencollab.paletter.block.component.Geometry;
import dev.opencollab.paletter.item.BedrockItemStack;
import dev.opencollab.paletter.item.CustomItem;
import dev.opencollab.paletter.item.component.Icon;
import dev.opencollab.paletter.vanilla.BedrockBlockState;
import dev.opencollab.paletter.vanilla.BedrockBlockType;
import dev.opencollab.paletter.vanilla.BedrockItemVariant;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link Palette#encode(BedrockItemVariant, int, BedrockBlockState)} gives exactly what encoding the same stack gives. */
class EncodeVariantTest {
    private static final Paletter PALETTER = Paletter.bundled();
    private static final int OLDEST = 2168;
    private static final BedrockBlockState STONE = BedrockBlockType.fromIdentifier("minecraft:stone").states().getFirst();

    private static void assertSameAsStack(Palette palette, BedrockItemVariant variant, @Nullable BedrockBlockState state) {
        ItemData expected = palette.encode(BedrockItemStack.builder(variant).count(7).blockState(state).build());
        ItemData actual = palette.encode(variant, 7, state);
        String where = variant + " " + state;
        assertTrue(palette.sameStack(expected, actual), where);
        // sameStack maps definitions; the block must be the very same one
        assertEquals(runtimeId(expected.getBlockDefinition()), runtimeId(actual.getBlockDefinition()), where);
    }

    private static int runtimeId(@Nullable BlockDefinition block) {
        return block == null ? Integer.MIN_VALUE : block.getRuntimeId();
    }

    /** Every variant without a state, the item's own last state, and a state of another block. */
    private static int assertAllVariants(Palette palette) {
        int withBlock = 0;
        for (BedrockItemVariant variant : palette.itemVariants()) {
            assertSameAsStack(palette, variant, null);
            assertSameAsStack(palette, variant, STONE);
            BedrockBlockType block = BedrockBlockType.vanillaType(variant.type().identifier());
            if (block != null) {
                assertSameAsStack(palette, variant, block.states().getLast());
                withBlock++;
            }
        }
        return withBlock;
    }

    @Test
    void vanillaAndBlockItemsEncodeLikeTheirStacks() {
        assertTrue(assertAllVariants(PALETTER.palette(PALETTER.newest().protocolVersion())) > 500);
        // Fallbacks and states the oldest version only resolves
        assertTrue(assertAllVariants(PALETTER.palette(OLDEST)) > 500);
        // 26.30 lacks the blocks 26.40 added: their states are sent as the default fallback
        assertTrue(assertAllVariants(PALETTER.palette(1001)) > 500);
    }

    @Test
    void customItemsAndBlocksEncodeLikeTheirStacks() {
        CustomBlock lamp = CustomBlock.builder("encode:lamp")
            .property(BlockProperty.bool("encode:lit"))
            .component(Geometry.of("minecraft:geometry.full_block"))
            .build();
        CustomItem ruby = CustomItem.builder("encode:ruby").component(Icon.of("ruby")).build();
        PaletteLayer layer = PaletteLayer.builder("session").block(lamp).item(ruby).build();
        Palette base = PALETTER.palette(PALETTER.newest().protocolVersion());
        Palette session = base.extend(layer);

        List<BedrockItemVariant> variants = new ArrayList<>(List.of(ruby.type().base(), BedrockItemVariant.fromIdentifier(lamp.identifier(), 0)));
        for (BedrockItemVariant variant : variants) {
            for (Palette palette : List.of(session, base)) {
                assertSameAsStack(palette, variant, null);
                assertSameAsStack(palette, variant, STONE);
                for (BedrockBlockState state : lamp.type().states()) {
                    assertSameAsStack(palette, variant, state);
                }
            }
        }
        // The lamp item places the lamp state it is given
        BedrockBlockState lit = lamp.type().states().getLast();
        assertEquals(session.runtimeId(lit), session.encode(variants.getLast(), 1, lit).getBlockDefinition().getRuntimeId());
    }
}
