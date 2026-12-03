package dev.opencollab.paletter.internal.behaviour;

import dev.opencollab.paletter.Paletter;
import dev.opencollab.paletter.data.DataVersion;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The bundled values a set of served versions keeps ({@link VanillaBehaviour#retain}) are trimmed once and shared by every
 * Paletter that serves those versions, not trimmed again per Paletter.
 */
class SharedVanillaBehaviourTest {
    @Test
    void theSameVersionsShareOneTrimmedInstance() {
        List<DataVersion> bundled = Paletter.bundledVersions();
        List<DataVersion> newest = List.of(bundled.getLast());
        // Held here, so the garbage collector cannot clear them between the calls
        VanillaBehaviour first = VanillaBehaviour.bundled(newest).get();
        VanillaBehaviour second = VanillaBehaviour.bundled(List.copyOf(newest)).get();
        assertSame(first, second, "two Paletters of the same versions");
        assertSame(first.marks, second.marks, "the marks are not rebuilt");

        VanillaBehaviour other = VanillaBehaviour.bundled(bundled.subList(bundled.size() - 2, bundled.size())).get();
        assertNotSame(first, other, "other versions have values of their own");
        assertNotSame(first.marks, other.marks);
    }
}
