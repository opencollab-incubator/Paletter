package dev.opencollab.paletter;

import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import dev.opencollab.paletter.block.BlockFallback;
import dev.opencollab.paletter.block.BlockProperty;
import dev.opencollab.paletter.internal.block.BlockRegistry;
import dev.opencollab.paletter.block.CustomBlock;
import dev.opencollab.paletter.block.RegisteredBlockState;
import dev.opencollab.paletter.block.component.Geometry;
import dev.opencollab.paletter.internal.block.BlockStates;
import dev.opencollab.paletter.item.BedrockItemStack;
import dev.opencollab.paletter.vanilla.BedrockBlockState;
import dev.opencollab.paletter.vanilla.BedrockBlocks;
import dev.opencollab.paletter.vanilla.BedrockItemVariant;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * Encoding a stack with a block state sends what {@link Palette#blockDefinition(BedrockBlockState)} sends for the state:
 * the same block adapted, else the configured {@link Fallbacks}, else the default fallback. Paletter picks no block of its
 * own, such as the item's default block, for a state the version lacks.
 */
class EncodeBlockStateTest {
    private static final Paletter PALETTER = Paletter.bundled();
    private static final int OLDEST = 2168;
    /** 26.30, the oldest bundled version: it lacks the poplar blocks 26.40 added */
    private static final int V26_30 = 1001;
    private static final CustomBlock LAMP = CustomBlock.builder("encode:lamp")
        .property(BlockProperty.bool("encode:lit"))
        .component(Geometry.of("minecraft:geometry.full_block"))
        .build();

    /** The stack encoded without its block state, with the block the palette sends for its state. */
    private static ItemData viaBlockDefinition(Palette palette, BedrockItemStack stack) {
        ItemData plain = palette.encode(stack.withBlockState(null));
        RegisteredBlockState sent = palette.blockDefinition(stack.blockState(), null);
        return sent == null || plain.getBlockDefinition() == null ? plain : plain.toBuilder().blockDefinition(sent).build();
    }

    private static BedrockBlockState state(String identifier, Map<String, Object> states) {
        BedrockBlockState state = PALETTER.vanilla(PALETTER.newest()).blockState(BlockStates.of(identifier, states), Lookup.RENAMED);
        assertNotNull(state, identifier);
        return state;
    }

    private static void assertSameAsBlockDefinition(Palette palette, String item, BedrockBlockState state) {
        BedrockItemStack stack = BedrockItemStack.builder(BedrockItemVariant.fromIdentifier(item, 0)).count(3).blockState(state).build();
        assertEquals(viaBlockDefinition(palette, stack), palette.encode(stack), item + " " + state);
    }

    /** The block an oak log stack with the state is sent with, by both encode methods. */
    private static RegisteredBlockState encoded(Palette palette, BedrockBlockState state) {
        BedrockItemVariant oakLog = BedrockItemVariant.fromIdentifier("minecraft:oak_log", 0);
        BlockDefinition block = palette.encode(BedrockItemStack.builder(oakLog).blockState(state).build()).getBlockDefinition();
        assertSame(block, palette.encode(oakLog, 1, state).getBlockDefinition());
        assertSame(palette.blockDefinition(state), block, "what blockDefinition sends");
        return (RegisteredBlockState) block;
    }

    @Test
    void vanillaBlockStatesEncodeLikeTheirResolvedNbt() {
        Palette palette = PALETTER.palette(PALETTER.newest().protocolVersion());
        assertSameAsBlockDefinition(palette, "minecraft:oak_planks", state("minecraft:oak_planks", Map.of()));
        assertSameAsBlockDefinition(palette, "minecraft:oak_log", state("minecraft:oak_log", Map.of("pillar_axis", "x")));
        assertSameAsBlockDefinition(palette, "minecraft:oak_log", state("minecraft:oak_log", Map.of("pillar_axis", "z")));
        // A state of another block than the item's: the stack's state wins, as it always did
        assertSameAsBlockDefinition(palette, "minecraft:oak_log", state("minecraft:stone", Map.of()));
    }

    @Test
    void theBlockOfTheStateIsSent() {
        Palette palette = PALETTER.palette(PALETTER.newest().protocolVersion());
        BedrockBlockState sideways = state("minecraft:oak_log", Map.of("pillar_axis", "x"));
        BedrockItemStack stack = BedrockItemStack.builder(BedrockItemVariant.fromIdentifier("minecraft:oak_log", 0)).blockState(sideways).build();
        assertEquals(palette.runtimeId(sideways), palette.encode(stack).getBlockDefinition().getRuntimeId());
    }

    @Test
    void anOlderVersionEncodesLikeItsResolvedNbtToo() {
        Palette palette = PALETTER.palette(OLDEST);
        BlockRegistry blocks = palette.blocks();
        assertSameAsBlockDefinition(palette, "minecraft:oak_planks", state("minecraft:oak_planks", Map.of()));
        assertSameAsBlockDefinition(palette, "minecraft:oak_log", state("minecraft:oak_log", Map.of("pillar_axis", "x")));

        // A canonical state this version has no block for: the default fallback, as blockDefinition
        NbtMap missing = blocks.missingCanonical().getFirst();
        BedrockBlockState missingState = PALETTER.vanilla(PALETTER.newest()).blockState(missing, Lookup.RENAMED);
        assertNotNull(missingState);
        assertTrue(blocks.isMissing(missingState.canonicalIn(blocks.canonical())));
        assertSameAsBlockDefinition(palette, "minecraft:oak_planks", missingState);

        // A canonical state this version only has by resolving it: it is not an exact state, and not missing
        NbtMap adapted = null;
        for (int id = 0; id < blocks.canonical().size() && adapted == null; id++) {
            NbtMap state = blocks.canonical().state(id);
            adapted = !blocks.isMissing(id) && blocks.exact(state) == null ? state : null;
        }
        assertNotNull(adapted, "the oldest version resolves some states of the newest");
        assertSameAsBlockDefinition(palette, "minecraft:oak_planks", PALETTER.vanilla(PALETTER.newest()).blockState(adapted, Lookup.RENAMED));
    }

    @Test
    void aVersionWithTheStateSendsItUnchanged() {
        Palette palette = PALETTER.palette(PALETTER.newest().protocolVersion());
        BedrockBlockState poplar = state("minecraft:poplar_log", Map.of("pillar_axis", "x"));
        assertEquals(palette.runtimeId(poplar), encoded(palette, poplar).getRuntimeId());
        assertEquals(ResolutionKind.EXACT, palette.resolve(poplar).kind());
    }

    @Test
    void aVersionWithoutTheBlockSendsTheConfiguredFallbackAdapted() {
        BedrockBlockState poplar = state("minecraft:poplar_log", Map.of("pillar_axis", "x"));
        Fallbacks fallbacks = Fallbacks.builder()
            .block(Paletter.bundledVersion(V26_30), BedrockBlocks.POPLAR_LOG, BlockFallback.of(BedrockBlocks.BIRCH_LOG))
            .build();
        Palette palette = Paletter.builder().fallbacks(fallbacks).build().palette(V26_30);
        assertEquals(BlockStates.of("minecraft:birch_log", Map.of("pillar_axis", "x")),
            encoded(palette, poplar).getState());
        assertEquals(ResolutionKind.FALLBACK, palette.resolve(poplar).kind());
    }

    @Test
    void aVersionWithoutTheBlockOrAFallbackSendsTheDefaultFallback() {
        BedrockBlockState poplar = state("minecraft:poplar_log", Map.of("pillar_axis", "x"));
        Palette palette = PALETTER.palette(V26_30);
        // Not the oak log the item places by default: that would be a fallback Paletter chose
        assertEquals(BlockStates.of("minecraft:unknown"), encoded(palette, poplar).getState());
        assertEquals(ResolutionKind.DEFAULT, palette.resolve(poplar).kind());

        Palette none = Paletter.builder().fallbacks(Fallbacks.NONE).build().palette(V26_30);
        assertEquals(BlockStates.of("minecraft:air"), encoded(none, poplar).getState());
        assertEquals(ResolutionKind.MISSING, none.resolve(poplar).kind());
        // No block state: the item's default block, whatever the fallbacks
        BedrockItemVariant oakLog = BedrockItemVariant.fromIdentifier("minecraft:oak_log", 0);
        assertNotNull(palette.resolve(oakLog).block());
        assertSame(palette.resolve(oakLog).block(), palette.encode(oakLog, 1, null).getBlockDefinition());
    }

    @Test
    void customBlockStatesEncodeLikeTheirResolvedNbt() {
        PaletteLayer layer = PaletteLayer.builder("session").block(LAMP).build();
        Palette base = PALETTER.palette(PALETTER.newest().protocolVersion());
        Palette session = base.extend(layer);
        BedrockBlockState lit = LAMP.type().states().getLast();
        BedrockItemVariant lamp = BedrockItemVariant.fromIdentifier(LAMP.identifier(), 0);
        BedrockItemStack stack = BedrockItemStack.builder(lamp).count(2).blockState(lit).build();

        ItemData data = session.encode(stack);
        assertEquals(viaBlockDefinition(session, stack), data);
        assertEquals(session.runtimeId(lit), data.getBlockDefinition().getRuntimeId());
        assertNotEquals(session.runtimeId(LAMP.type().defaultState()), data.getBlockDefinition().getRuntimeId());

        // Not in the palette: no canonical id, so the fallbacks decide, as before
        assertEquals(viaBlockDefinition(base, stack), base.encode(stack));
        assertEquals(base.encode(stack.withBlockState(null)), base.encode(stack));
    }
}
