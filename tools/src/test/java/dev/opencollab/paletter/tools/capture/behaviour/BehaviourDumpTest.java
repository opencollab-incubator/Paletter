package dev.opencollab.paletter.tools.capture.behaviour;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class BehaviourDumpTest {
    private static final String DUMP = "{\"unread\":[],\"states\":[],\"items\":{},\"errors\":[],\"world\":{\"dependent\":{}}}";

    private static Path write(Path root, String reported) throws Exception {
        Path console = root.resolve("console.log");
        Files.write(console, List.of("[2026-11-09 20:30:06:870 INFO] Version: " + reported, "[2026-11-09 20:30:07:000 INFO] BEHAVIOUR 0/1 " + DUMP));
        return BehaviourDump.write(root, console);
    }

    /** A preview reports itself as 1.26.70-beta26, but its captures are kept in the directory of its build, 1.26.70.26. */
    @Test
    void previewIsKeptInTheDirectoryOfItsBuild(@TempDir Path root) throws Exception {
        Path file = write(root, "1.26.70-beta26");
        assertTrue(file.endsWith(Path.of("data", "bds", "1.26.70.26", BehaviourDump.FILE)), file.toString());
        assertTrue(Files.exists(file));
    }

    @Test
    void releaseIsKeptInTheDirectoryOfItsVersion(@TempDir Path root) throws Exception {
        assertTrue(write(root, "1.26.63.1").endsWith(Path.of("data", "bds", "1.26.63.1", BehaviourDump.FILE)));
    }
}
