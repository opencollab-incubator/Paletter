package dev.opencollab.paletter.tools.importer;

import dev.opencollab.paletter.tools.generate.constants.ConstantsGenerator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A version file is compared with the {@code properties.nbt} next to it, or not at all (verify data-diff). */
class BundledFilesTest {
    private static final Path RESOURCES = Path.of(System.getProperty("paletter.root", "..")).resolve(ConstantsGenerator.DATA);

    @Test
    void aVersionFileWithoutItsPropertiesIsNotRead(@TempDir Path directory) throws IOException {
        Path version = Files.copy(RESOURCES.resolve("26.60.nbt"), directory.resolve("26.60.nbt"));
        IOException e = assertThrows(IOException.class, () -> BundledFiles.readWithProperties(version));
        assertTrue(e.getMessage().contains(BundledFiles.STORE), e.getMessage());

        Files.copy(RESOURCES.resolve(BundledFiles.STORE), directory.resolve(BundledFiles.STORE));
        assertFalse(BundledFiles.readWithProperties(version).dataDrivenBlocks().isEmpty());
        assertTrue(BundledFiles.readWithProperties(version).items().stream().anyMatch(item -> item.componentData() != null && !item.componentData().isEmpty()));
    }
}
