package dev.opencollab.paletter;

import dev.opencollab.paletter.block.BlockHashes;
import dev.opencollab.paletter.block.CustomBlock;
import dev.opencollab.paletter.data.DataVersion;
import dev.opencollab.paletter.internal.block.BlockStates;
import dev.opencollab.paletter.item.CustomItem;
import dev.opencollab.paletter.item.component.BlockPlacer;
import dev.opencollab.paletter.item.component.MaxStackSize;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link Paletter.Builder#onInvalidContent}: custom items and blocks that cannot be compiled are dropped from every version,
 * all of them in one build, with the items that place a dropped block; the rest compiles. Without it the build throws.
 */
class InvalidContentTest {
    private static final List<DataVersion> VERSIONS = Paletter.bundledVersions().subList(Paletter.bundledVersions().size() - 2,
        Paletter.bundledVersions().size());

    private static CustomItem item(String identifier) {
        return CustomItem.builder(identifier).component(MaxStackSize.of(4)).build();
    }

    private static CustomItem placer(String identifier, String block, boolean replace) {
        return CustomItem.builder(identifier).component(BlockPlacer.builder().block(block).replaceBlockItem(replace).build()).build();
    }

    /** Two block identifiers with the same network id hash, in the order BDS numbers them. */
    private static List<String> collidingBlocks() {
        Map<Integer, String> seen = new HashMap<>();
        for (int i = 0; ; i++) {
            String name = "invalid:block_" + i;
            String previous = seen.put(BlockHashes.hash(BlockStates.of(name)), name);
            if (previous != null) {
                return Stream.of(previous, name).sorted(dev.opencollab.paletter.internal.BlockIdOrder.DESCENDING).toList();
            }
        }
    }

    private static Paletter.Builder builder(List<PaletteException> dropped) {
        return Paletter.builder().versions(VERSIONS::contains).onInvalidContent(dropped::add);
    }

    @Test
    void everyInvalidEntryIsDroppedAndReportedInOneBuild() {
        CustomItem twin = item("invalid:twin");
        PaletteLayer layer = PaletteLayer.builder("content")
            .item(item("invalid:good"))
            .item(twin)
            .item(twin.toBuilder().build())
            .item(item("invalid:other_twin"))
            .item(item("invalid:other_twin"))
            .block(CustomBlock.builder("invalid:good_block").build())
            .block(CustomBlock.builder("minecraft:stone").build())
            .tag("invalid:things", "invalid:good", "invalid:twin")
            .build();
        assertThrows(PaletteException.class, () -> Paletter.builder().versions(VERSIONS::contains).layer(layer).build(), "strict by default");

        List<PaletteException> dropped = new ArrayList<>();
        Paletter paletter = builder(dropped).layer(layer).build();
        assertEquals(List.of("invalid:twin", "invalid:other_twin", "minecraft:stone"),
            dropped.stream().map(PaletteException::identifier).sorted((a, b) -> order(a) - order(b)).toList(), dropped.toString());
        for (PaletteException each : dropped) {
            assertEquals("content", each.layer());
            assertTrue(VERSIONS.contains(each.version()), String.valueOf(each.version()));
        }
        for (DataVersion version : VERSIONS) {
            Palette palette = paletter.palette(version);
            assertNotNull(palette.items().getDefinition("invalid:good"), version.toString());
            // The first of two with one identifier stays
            assertNotNull(palette.items().getDefinition("invalid:twin"));
            assertNotNull(palette.items().getDefinition("invalid:other_twin"));
            assertNotNull(palette.blocks().block("invalid:good_block"));
            assertEquals(1, palette.layers().getFirst().blocks().size());
            assertEquals(3, palette.layers().getFirst().items().size());
            // Every version has the same layers
            assertSame(paletter.palette(VERSIONS.getFirst()).layers().getFirst(), palette.layers().getFirst());
        }
    }

    private static int order(String identifier) {
        return List.of("invalid:twin", "invalid:other_twin", "minecraft:stone").indexOf(identifier);
    }

    @Test
    void anItemPlacingADroppedBlockIsDroppedWithIt() {
        List<String> colliding = collidingBlocks();
        String kept = colliding.get(1);
        String collides = colliding.get(0);
        // The earlier layer's block takes the hash, the later one's fails; its replacing item and an item of a later layer
        // that places it go with it
        PaletteLayer earlier = PaletteLayer.builder("earlier").block(CustomBlock.builder(kept).build()).build();
        PaletteLayer colliding2 = PaletteLayer.builder("colliding")
            .block(CustomBlock.builder(collides).build())
            .item(placer(collides, collides, true))
            .build();
        PaletteLayer later = PaletteLayer.builder("later")
            .item(placer("invalid:placer", collides, false))
            .item(placer("invalid:kept_placer", kept, false))
            .build();
        List<PaletteException> dropped = new ArrayList<>();
        Paletter paletter = builder(dropped).layer(earlier).layer(colliding2).layer(later).build();

        assertEquals(3, dropped.size(), dropped.toString());
        PaletteException block = dropped.getFirst();
        assertEquals(collides, block.identifier());
        assertEquals("colliding", block.layer());
        assertTrue(block.getMessage().contains("collision"), block.getMessage());
        assertEquals(Map.of(collides, "colliding", "invalid:placer", "later"),
            Map.of(dropped.get(1).identifier(), dropped.get(1).layer(), dropped.get(2).identifier(), dropped.get(2).layer()));
        assertSame(block, dropped.get(1).getCause());
        assertSame(block, dropped.get(2).getCause());
        for (DataVersion version : VERSIONS) {
            Palette palette = paletter.palette(version);
            assertNull(palette.blocks().block(collides));
            assertNull(palette.items().getDefinition(collides));
            assertNull(palette.items().getDefinition("invalid:placer"));
            assertNotNull(palette.blocks().block(kept));
            assertNotNull(palette.items().getDefinition("invalid:kept_placer"));
        }
    }

    @Test
    void aProblemThatIsNoEntrysStillFails() {
        PaletteLayer throwing = PaletteLayer.builder("throwing").creative(editor -> {
            throw new IllegalStateException("edit broke");
        }).build();
        List<PaletteException> dropped = new ArrayList<>();
        PaletteException e = assertThrows(PaletteException.class, () -> builder(dropped).layer(throwing).build());
        assertEquals("throwing", e.layer());
        assertTrue(dropped.isEmpty());
    }
}
