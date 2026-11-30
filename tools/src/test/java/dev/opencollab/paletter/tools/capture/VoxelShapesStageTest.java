package dev.opencollab.paletter.tools.capture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VoxelShapesStageTest {
    private static Path vanilla(Path dir, String name, String shape) throws IOException {
        Path build = Files.createDirectories(dir);
        Files.writeString(build.resolve("vanilla.json"), "{\"names\": {\"" + name + "\": 0}, \"shapes\": [" + shape + "]}");
        return build;
    }

    @Test
    void sameVanillaShapesAreUnchangedWhateverElseDiffers(@TempDir Path tmp) throws IOException {
        Path committed = vanilla(tmp.resolve("committed"), "minecraft:a", "[1]");
        Path captured = vanilla(tmp.resolve("captured"), "minecraft:a", "[1]");
        // the add-on's own capture differs, the vanilla shapes do not
        Files.writeString(committed.resolve("addon.json"), "{\"x\": 1}");
        Files.writeString(captured.resolve("addon.json"), "{\"x\": 2}");
        assertTrue(VoxelShapesStage.vanillaUnchanged(captured, committed));
    }

    @Test
    void aChangedAddedOrMissingVanillaShapeIsAChange(@TempDir Path tmp) throws IOException {
        Path committed = vanilla(tmp.resolve("committed"), "minecraft:a", "[1]");
        assertFalse(VoxelShapesStage.vanillaUnchanged(vanilla(tmp.resolve("shape"), "minecraft:a", "[2]"), committed));
        assertFalse(VoxelShapesStage.vanillaUnchanged(vanilla(tmp.resolve("name"), "minecraft:b", "[1]"), committed));
        assertFalse(VoxelShapesStage.vanillaUnchanged(Files.createDirectories(tmp.resolve("none")), committed));
        assertFalse(VoxelShapesStage.vanillaUnchanged(committed, tmp.resolve("nothing-committed")));
    }
}
