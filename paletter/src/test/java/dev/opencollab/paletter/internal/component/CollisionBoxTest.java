package dev.opencollab.paletter.internal.component;

import dev.opencollab.paletter.Paletter;
import dev.opencollab.paletter.block.component.CollisionBox;
import dev.opencollab.paletter.internal.PaletteReportBuilder;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code minecraft:collision_box} in both forms ({@link Transforms#collisionBox}): the boxes of origin and size, and from
 * Bedrock 26.70 the boxes of min and max and a voxel shape name, which take the form of the experiment {@code voxel_shapes}.
 * The values are those BDS 1.26.70.26 sent for the spec add-on without experiments and with {@code voxel_shapes}
 * ({@code data/bds/1.26.70.26/spec}, {@code spec-experiments/voxel_shapes}).
 */
class CollisionBoxTest {
    private static final Paletter PREVIEWS = Paletter.builder().previews(true).build();

    private final PaletteReportBuilder report = new PaletteReportBuilder();

    private NbtMap encode(CollisionBox box, int protocol, String... toggles) {
        WireContext ctx = WireContext.of(PREVIEWS.vanillaData(PREVIEWS.version(protocol)), report, "test").subject("test:block")
            .experiments(Set.of(toggles));
        WireNode out = new WireNode();
        BlockWire.write(box, ctx, out);
        return out.build().getCompound("minecraft:collision_box");
    }

    private static List<Float> box(NbtMap collision) {
        NbtMap b = collision.getList("boxes", NbtType.COMPOUND).getFirst();
        return List.of(b.getFloat("minX"), b.getFloat("minY"), b.getFloat("minZ"), b.getFloat("maxX"), b.getFloat("maxY"), b.getFloat("maxZ"));
    }

    @Test
    void originAndSizeAreTheOldFormAndTheNewFormWithTheToggle() {
        // origin (-8, 0, -8) and size (1, 2, 3): from 26.60 BDS mirrors x, minX = 8 - (-8) - 1 = 15
        CollisionBox old = CollisionBox.of(CollisionBox.Entry.builder().size(1, 2, 3).build());
        NbtMap without = encode(old, ComponentIndex.V26_70);
        assertEquals(List.of(15f, 0f, 0f, 16f, 2f, 3f), box(without));
        assertEquals("", without.getString("shape"));
        assertEquals((byte) 0, without.getByte("useVoxelShapes"));
        NbtMap with = encode(old, ComponentIndex.V26_70, "voxel_shapes");
        assertEquals(box(without), box(with));
        assertEquals((byte) 1, with.getByte("useVoxelShapes"));
        // before 26.70 neither leaf exists, and the toggle changes nothing
        NbtMap before = encode(old, ComponentIndex.V26_60, "voxel_shapes");
        assertEquals(box(without), box(before));
        assertFalse(before.containsKey("useVoxelShapes"));
    }

    @Test
    void minAndMaxAreSentAsTheyAreFrom26_70() {
        CollisionBox minMax = CollisionBox.of(CollisionBox.Entry.builder().min(1, 2, 3).build());
        assertEquals(List.of(1f, 2f, 3f, 16f, 16f, 16f), box(encode(minMax, ComponentIndex.V26_70)));
        assertEquals((byte) 0, encode(minMax, ComponentIndex.V26_70).getByte("useVoxelShapes"));
        assertEquals((byte) 1, encode(minMax, ComponentIndex.V26_70, "voxel_shapes").getByte("useVoxelShapes"));
        assertEquals(List.of(0f, 0f, 0f, 1f, 2f, 3f), box(encode(CollisionBox.of(CollisionBox.Entry.builder().max(1, 2, 3).build()), ComponentIndex.V26_70)));

        assertTrue(encode(minMax, ComponentIndex.V26_60).isEmpty(), "BDS before 1.26.70 has no min and max");
        assertTrue(report.warnings().stream().anyMatch(w -> w.message().contains("min and max")), report.warnings().toString());
    }

    @Test
    void aVoxelShapeNameNeedsTheToggle() {
        CollisionBox shape = CollisionBox.of("minecraft:unit_cube");
        NbtMap with = encode(shape, ComponentIndex.V26_70, "voxel_shapes");
        assertEquals("minecraft:unit_cube", with.getString("shape"));
        assertEquals((byte) 1, with.getByte("useVoxelShapes"));
        assertEquals((byte) 1, with.getByte("enabled"));
        assertTrue(with.getList("boxes", NbtType.COMPOUND).isEmpty());

        assertTrue(encode(shape, ComponentIndex.V26_70).isEmpty(), "BDS rejects a voxel shape name without the toggle");
        assertTrue(encode(CollisionBox.of("minecraft:paletter_unknown"), ComponentIndex.V26_70, "voxel_shapes").isEmpty(),
            "BDS takes no other minecraft: name than empty and unit_cube");
        assertEquals("paletter_b", encode(CollisionBox.of("paletter_b"), ComponentIndex.V26_70, "voxel_shapes").getString("shape"));
    }

    @Test
    void theBooleanFormTakesTheToggleToo() {
        assertEquals((byte) 0, encode(CollisionBox.of(false), ComponentIndex.V26_70).getByte("useVoxelShapes"));
        NbtMap with = encode(CollisionBox.of(false), ComponentIndex.V26_70, "voxel_shapes");
        assertEquals((byte) 0, with.getByte("enabled"));
        assertEquals((byte) 1, with.getByte("useVoxelShapes"));
    }
}
