package dev.opencollab.paletter;

import dev.opencollab.paletter.block.BlockHashes;
import dev.opencollab.paletter.block.CustomBlock;
import dev.opencollab.paletter.creative.CreativeCategory;
import dev.opencollab.paletter.creative.CreativeOrdering;
import dev.opencollab.paletter.data.DataVersion;
import dev.opencollab.paletter.data.PaletteDataSource;
import dev.opencollab.paletter.internal.data.DataLoader;
import dev.opencollab.paletter.internal.data.ExperimentContent;
import dev.opencollab.paletter.internal.data.VanillaData;
import dev.opencollab.paletter.internal.shape.VoxelShapeStore;
import dev.opencollab.paletter.item.CustomItem;
import dev.opencollab.paletter.item.ItemFallback;
import dev.opencollab.paletter.internal.item.ItemVariant;
import dev.opencollab.paletter.vanilla.BedrockItems;
import org.cloudburstmc.nbt.NbtMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The global policy of {@link Paletter#builder()}.
 */
class PaletterBuilderTest {
    private static final Paletter PALETTER = Paletter.bundled();
    private static final int OLDEST = 2168;

    private static List<String> stacks(Palette palette) {
        List<String> stacks = new ArrayList<>();
        palette.creativeLayout().forEachStack(stack -> stacks.add(stack.type().identifier() + ":" + stack.variant().aux()));
        return stacks;
    }

    @Test
    void theServedVersionsAreComputedOnce() {
        assertSame(PALETTER.versions(), PALETTER.versions());
        assertSame(PALETTER.versions().getLast(), PALETTER.newest());
    }

    @Test
    void defaultsEqualTheBundledPalettes() {
        Paletter built = Paletter.builder().build();
        assertEquals(PALETTER.versions(), built.versions());
        for (DataVersion version : PALETTER.versions()) {
            Palette expected = PALETTER.palette(version.protocolVersion());
            Palette actual = built.palette(version.protocolVersion());
            assertEquals(expected.blocks().size(), actual.blocks().size(), version.toString());
            assertEquals(expected.items().definitions().size(), actual.items().definitions().size(), version.toString());
            assertEquals(stacks(expected), stacks(actual), version.toString());
            assertEquals(expected.blocks().defaultFallback(), actual.blocks().defaultFallback());
            assertEquals(expected.items().defaultFallback(), actual.items().defaultFallback());
        }
    }

    @Test
    void aDirectoryInTheBundledFormatIsADataSource(@TempDir Path directory) throws IOException {
        for (String file : List.of("versions.txt", "properties.nbt", "renames.txt")) {
            copy(file, directory);
        }
        // A source of its own may carry full palettes, its own voxel shapes too; a bundled version file has no block states
        for (DataVersion version : PALETTER.versions()) {
            try (var out = Files.newOutputStream(directory.resolve(version.name() + ".nbt"))) {
                dev.opencollab.paletter.internal.data.PaletteDataCodec.write(PaletteDataSource.loader(PaletteDataSource.bundled()).load(version), out, true);
            }
        }
        try (var out = Files.newOutputStream(directory.resolve("voxel_shapes.nbt"))) {
            PaletteDataSource.loader(PaletteDataSource.bundled()).voxelShapes().write(out, "a test");
        }
        PaletteDataSource source = PaletteDataSource.directory(directory);
        assertEquals(PALETTER.versions(), source.versions().stream().filter(version -> !version.isPreview()).toList());
        Paletter paletter = Paletter.builder().data(source).build();
        Palette expected = PALETTER.palette(PALETTER.newest().protocolVersion());
        Palette actual = paletter.palette(PALETTER.newest().protocolVersion());
        assertEquals(expected.blocks().size(), actual.blocks().size());
        assertEquals(stacks(expected), stacks(actual));
        assertEquals(expected.voxelShapesPacket(), actual.voxelShapesPacket());
        assertEquals(PALETTER.vanillaData(PALETTER.newest()).blockStates(), paletter.vanillaData(PALETTER.newest()).blockStates());
        // Without block states and shapes of its own, the generated ones of its versions
        for (DataVersion version : PALETTER.versions()) {
            Files.delete(directory.resolve(version.name() + ".nbt"));
            copy(version.name() + ".nbt", directory);
        }
        Files.delete(directory.resolve("voxel_shapes.nbt"));
        Paletter slim = Paletter.builder().data(PaletteDataSource.directory(directory)).build();
        assertEquals(expected.voxelShapesPacket(), slim.palette(PALETTER.newest().protocolVersion()).voxelShapesPacket());
        assertEquals(PALETTER.vanillaData(PALETTER.newest()).blockStates(), slim.vanillaData(PALETTER.newest()).blockStates());
        assertThrows(java.io.UncheckedIOException.class,
            () -> Paletter.builder().data(PaletteDataSource.directory(directory.resolve("missing"))).build().versions());
    }

    private static void copy(String file, Path directory) throws IOException {
        try (InputStream stream = PaletterBuilderTest.class.getResourceAsStream("/paletter/" + file)) {
            Files.copy(stream, directory.resolve(file));
        }
    }

    @Test
    void paletteIsCompiledOncePerVersion() {
        Paletter built = Paletter.builder().build();
        int protocol = PALETTER.newest().protocolVersion();
        assertSame(built.palette(protocol), built.palette(protocol));
        assertSame(PALETTER.palette(OLDEST), PALETTER.palette(OLDEST));
    }

    @Test
    void globalLayersApplyToEveryVersionInOrder() {
        PaletteLayer first = PaletteLayer.builder("first")
            .item(CustomItem.builder("test:first").menuCategory(CreativeCategory.ITEMS).build()).build();
        PaletteLayer second = PaletteLayer.builder("second")
            .item(CustomItem.builder("test:second").menuCategory(CreativeCategory.ITEMS).build()).build();
        Paletter paletter = Paletter.builder().layer(first).layer(second).build();
        for (DataVersion version : paletter.versions()) {
            Palette palette = paletter.palette(version.protocolVersion());
            assertEquals(List.of(first, second), palette.layers(), version.toString());
            assertNotNull(palette.items().getDefinition("test:first"));
            assertNotNull(palette.items().getDefinition("test:second"));
            assertTrue(palette.items().getDefinition("test:first").getRuntimeId() < palette.items().getDefinition("test:second").getRuntimeId());
        }
        assertNull(PALETTER.palette(OLDEST).items().getDefinition("test:first"));
    }

    @Test
    void fallbacksApplyPerVersion() {
        DataVersion oldest = PALETTER.version(OLDEST);
        DataVersion newest = PALETTER.newest();
        Fallbacks fallbacks = Fallbacks.builder()
            .itemType(oldest, BedrockItems.POPLAR_BOAT, ItemFallback.of(BedrockItems.STICK.base()).forced())
            .itemType(newest, BedrockItems.POPLAR_BOAT, ItemFallback.of(BedrockItems.APPLE.base()).forced())
            .build();
        assertEquals(Map.of("minecraft:poplar_boat", ItemFallback.of(BedrockItems.STICK.base()).forced()), fallbacks.items(PALETTER.version(OLDEST)));
        assertEquals(Map.of("minecraft:poplar_boat", ItemFallback.of(BedrockItems.APPLE.base()).forced()), fallbacks.items(PALETTER.newest()));
        assertEquals(ItemFallback.UNKNOWN, fallbacks.defaultItem());
        assertNull(Fallbacks.NONE.defaultItem());
        assertNull(Fallbacks.NONE.defaultBlock());

        Paletter paletter = Paletter.builder().fallbacks(fallbacks).build();
        assertEquals("minecraft:stick", paletter.palette(OLDEST).items().resolve(ItemVariant.of("minecraft:poplar_boat")).definition().getIdentifier());
        assertEquals("minecraft:apple", paletter.palette(PALETTER.newest().protocolVersion()).items().resolve(ItemVariant.of("minecraft:poplar_boat")).definition().getIdentifier());
    }

    @Test
    void vanillaContentRemovesItems() {
        Paletter paletter = Paletter.builder().removeItemTypes(BedrockItems.APPLE).build();
        for (DataVersion version : paletter.versions()) {
            Palette palette = paletter.palette(version.protocolVersion());
            assertNull(palette.items().getDefinition("minecraft:apple"), version.toString());
            assertFalse(stacks(palette).stream().anyMatch(stack -> stack.startsWith("minecraft:apple:")), version.toString());
            assertNotNull(palette.items().getDefinition("minecraft:golden_apple"));
            // Resolves through the fallback policy
            var resolved = palette.items().resolve(ItemVariant.of("minecraft:apple"));
            assertNotNull(resolved);
            assertTrue(resolved.fallback());
            assertEquals("minecraft:unknown", resolved.definition().getIdentifier());
        }
        assertNotNull(PALETTER.palette(OLDEST).items().getDefinition("minecraft:apple"));

        Paletter none = Paletter.builder().fallbacks(Fallbacks.NONE).removeItemTypes(BedrockItems.APPLE).build();
        assertNull(none.palette(OLDEST).items().resolve(ItemVariant.of("minecraft:apple")));
    }

    /** The bundled data without experiment marks, plus marks of our own. */
    private static PaletteDataSource experimental() {
        return withMarks(Map.of(
            "test_toggle", new ExperimentContent(List.of("minecraft:apple"), List.of(), List.of()),
            "other_toggle", new ExperimentContent(List.of("minecraft:golden_apple", "minecraft:carrot"), List.of(), List.of()),
            "shared_toggle", new ExperimentContent(List.of("minecraft:carrot"), List.of(), List.of())));
    }

    /** The bundled data with {@code marks} instead of its own. */
    private static PaletteDataSource withMarks(Map<String, ExperimentContent> marks) {
        DataLoader bundled = PaletteDataSource.loader(PaletteDataSource.bundled());
        return PaletteDataSource.of(new DataLoader() {
            @Override
            public List<DataVersion> versions() {
                return bundled.versions();
            }

            @Override
            public VanillaData load(DataVersion version) throws IOException {
                return bundled.load(version).withExperiments(marks);
            }

            @Override
            public dev.opencollab.paletter.internal.data.Renames renames() {
                return bundled.renames();
            }

            @Override
            public VoxelShapeStore voxelShapes() {
                return bundled.voxelShapes();
            }
        });
    }

    /**
     * A toggle that adds one item and changes another: the added item is missing without the toggle, the changed one is
     * there either way, with its own values without the toggle and the toggle's values with it.
     */
    @Test
    void aToggleHidesWhatItAddsAndChangesWhatItChanges() {
        NbtMap changed = NbtMap.builder().putCompound("components", NbtMap.builder()
            .putCompound("item_properties", NbtMap.builder().putByte("allow_off_hand", (byte) 1).build()).build()).build();
        PaletteDataSource data = withMarks(Map.of("change_toggle", new ExperimentContent(List.of("minecraft:apple"), List.of(), List.of(), List.of(),
            Map.of("minecraft:carrot", new ExperimentContent.ItemValues(2, true, changed)))));

        Palette without = Paletter.builder().data(data).build().palette(OLDEST);
        assertNull(without.items().getDefinition("minecraft:apple"));
        NbtMap own = Paletter.builder().build().palette(OLDEST).items().getDefinition("minecraft:carrot").getComponentData();
        assertNotEquals(changed, own);
        assertEquals(own, without.items().getDefinition("minecraft:carrot").getComponentData());
        assertEquals(List.of(), without.experiments());

        Palette with = Paletter.builder().data(data).experiments("change_toggle").build().palette(OLDEST);
        assertNotNull(with.items().getDefinition("minecraft:apple"));
        assertEquals(changed, with.items().getDefinition("minecraft:carrot").getComponentData());
        assertTrue(with.items().getDefinition("minecraft:carrot").isComponentBased());
        assertEquals(List.of("change_toggle"), with.experiments());
    }

    /** The values of changed items survive the bundled format. */
    @Test
    void changedItemsRoundTrip() throws IOException {
        NbtMap components = NbtMap.builder().putCompound("components", NbtMap.builder().putInt("marker", 7).build()).build();
        Map<String, ExperimentContent> marks = Map.of("change_toggle", new ExperimentContent(List.of(), List.of(), List.of(), List.of(),
            Map.of("minecraft:carrot", new ExperimentContent.ItemValues(1, true, components))));
        DataLoader bundled = PaletteDataSource.loader(PaletteDataSource.bundled());
        VanillaData data = bundled.load(bundled.versions().getFirst()).withExperiments(marks);
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        dev.opencollab.paletter.internal.data.PaletteDataCodec.write(data, bytes);
        VanillaData read = dev.opencollab.paletter.internal.data.PaletteDataCodec.read(new java.io.ByteArrayInputStream(bytes.toByteArray()));
        assertEquals(marks, read.experiments());
    }

    @Test
    void experimentsOfOneVersionAreEnabledOnlyThere() {
        // test_toggle gates the apple in every version; it is enabled for the oldest alone
        List<DataVersion> versions = Paletter.builder().build().versions();
        Paletter paletter = Paletter.builder().data(experimental()).experiments(versions.get(0), "test_toggle").build();

        Palette first = paletter.palette(versions.get(0).protocolVersion());
        assertNotNull(first.items().getDefinition("minecraft:apple"));
        assertEquals(List.of("test_toggle"), first.experiments());
        Palette second = paletter.palette(versions.get(1).protocolVersion());
        assertNull(second.items().getDefinition("minecraft:apple"));
        assertEquals(List.of(), second.experiments());
    }

    @Test
    void experimentsRemoveItemsOfToggles() {
        // None enabled by default: the content of every toggle is missing
        Palette byDefault = Paletter.builder().data(experimental()).build().palette(OLDEST);
        assertNull(byDefault.items().getDefinition("minecraft:apple"));
        assertNull(byDefault.items().getDefinition("minecraft:golden_apple"));
        assertEquals(List.of(), byDefault.experiments());

        Palette all = Paletter.builder().data(experimental()).experiments("test_toggle", "other_toggle", "shared_toggle")
            .build().palette(OLDEST);
        assertNotNull(all.items().getDefinition("minecraft:apple"));
        assertNotNull(all.items().getDefinition("minecraft:golden_apple"));
        assertEquals(List.of("other_toggle", "shared_toggle", "test_toggle"), all.experiments());

        Palette some = Paletter.builder().data(experimental()).experiments("test_toggle", "shared_toggle")
            .build().palette(OLDEST);
        assertNotNull(some.items().getDefinition("minecraft:apple"));
        assertNull(some.items().getDefinition("minecraft:golden_apple"));
        // Gated by two toggles, one of them enabled
        assertNotNull(some.items().getDefinition("minecraft:carrot"));

        Palette none = Paletter.builder().data(experimental()).experiments().build().palette(OLDEST);
        assertNull(none.items().getDefinition("minecraft:apple"));
        assertNull(none.items().getDefinition("minecraft:golden_apple"));
        assertNull(none.items().getDefinition("minecraft:carrot"));
        assertNotNull(none.items().getDefinition("minecraft:stick"));
    }

    @Test
    void reportsAreDeliveredOncePerCompiledPalette() {
        AtomicInteger reports = new AtomicInteger();
        Paletter paletter = Paletter.builder().reports(report -> reports.incrementAndGet())
            .layer(PaletteLayer.builder("global").build()).build();
        // build() compiled every version and reported each once
        assertEquals(paletter.versions().size(), reports.get());
        paletter.palette(OLDEST);
        paletter.palette(OLDEST);
        paletter.palette(PALETTER.newest().protocolVersion());
        assertEquals(paletter.versions().size(), reports.get());
    }

    @Test
    void versionsCanBeFiltered() {
        DataVersion newest = PALETTER.newest();
        Paletter paletter = Paletter.builder().versions(version -> version.equals(newest)).build();
        assertEquals(List.of(newest), paletter.versions());
        assertEquals(newest, paletter.newest());
        assertThrows(IllegalArgumentException.class, () -> paletter.palette(OLDEST));
        assertEquals(newest, paletter.palette(newest.protocolVersion()).version());
    }

    @Test
    void creativeOrderingIsGlobal() {
        PaletteLayer layer = PaletteLayer.builder("blocks").block(CustomBlock.builder("test:block_menu_only").menuCategory(
            dev.opencollab.paletter.block.component.BlockMenuCategory.builder()
                .category(CreativeCategory.CONSTRUCTION).build()).build()).build();
        int protocol = PALETTER.newest().protocolVersion();
        Palette bds = Paletter.builder().layer(layer).build().palette(protocol);
        Palette append = Paletter.builder().creativeOrdering(CreativeOrdering.APPEND).layer(layer).build()
            .palette(protocol);
        assertTrue(stacks(bds).contains("test:block_menu_only:0"));
        // The ordering decides the order, never presence
        assertTrue(stacks(append).contains("test:block_menu_only:0"));
    }

    @Test
    void protocolsServeExactlyTheirVersions() {
        List<DataVersion> bundled = Paletter.bundledVersions();
        DataVersion older = bundled.get(bundled.size() - 3);
        DataVersion newest = Paletter.bundledNewest();
        assertEquals(bundled.getLast(), newest);
        // The second protocol of a version and one newer than all data
        Paletter.Builder builder = Paletter.builder().behaviour(false).protocols(older.protocolVersion() + 1, newest.protocolVersion() + 5);
        builder.compileOnBuild = false;
        Paletter paletter = builder.build();
        assertEquals(List.of(older, newest), paletter.versions());
        assertEquals(newest, paletter.newest());
        assertThrows(IllegalArgumentException.class, () -> Paletter.builder().protocols(bundled.getFirst().protocolVersion() - 1).build());
        assertThrows(IllegalArgumentException.class, () -> Paletter.builder().protocols());
    }
}
