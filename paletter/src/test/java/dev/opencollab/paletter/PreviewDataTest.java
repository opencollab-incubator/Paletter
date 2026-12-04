package dev.opencollab.paletter;

import dev.opencollab.paletter.behaviour.BlockBehaviour;
import dev.opencollab.paletter.data.DataVersion;
import dev.opencollab.paletter.vanilla.BedrockBlocks;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A bundled preview ({@code <name> <protocol> preview} in {@code versions.txt}) is served only by a Paletter built with
 * {@code previews(true)}: then its protocol gets the preview's palette, else the newest release's. It is a setting of
 * the instance, so Paletters with different settings coexist. The same holds for the preview's behaviour values.
 */
class PreviewDataTest {
    private final Paletter releases = Paletter.builder().build();
    private final Paletter withPreviews = Paletter.builder().previews(true).build();

    private DataVersion preview() {
        return withPreviews.versions().stream().filter(DataVersion::isPreview).findFirst().orElseThrow();
    }

    @Test
    void previewsAreOffByDefault() {
        DataVersion preview = preview();
        assertFalse(releases.versions().contains(preview));
        assertTrue(releases.versions().stream().noneMatch(DataVersion::isPreview));
        assertFalse(Paletter.bundled().versions().contains(preview));
        assertTrue(releases.palette(preview.protocolVersion()).version().protocolVersion() < preview.protocolVersion());
    }

    @Test
    void previewsAreServedOnRequest() {
        DataVersion preview = preview();
        assertEquals(preview, withPreviews.newest());
        assertEquals(preview, withPreviews.palette(preview.protocolVersion()).version());
        assertEquals(releases.versions(), withPreviews.versions().stream().filter(version -> !version.isPreview()).toList());
    }

    @Test
    void instancesWithDifferentSettingsCoexist() {
        DataVersion preview = preview();
        // Interleaved: neither the other instance nor the order of use changes what an instance serves
        Paletter first = Paletter.builder().previews(true).build();
        Paletter second = Paletter.builder().previews(false).build();
        assertEquals(preview, first.palette(preview.protocolVersion()).version());
        assertNotEquals(preview, second.palette(preview.protocolVersion()).version());
        assertEquals(preview, first.newest());
        assertNotEquals(preview, second.newest());
    }

    @Test
    void previewBehaviourReachesOnlyPalettesThatServePreviews() {
        // BDS 1.26.70.26 (the 26.70 preview) gives the exposed lightning rod another map colour than 1.26.63.1 (26.60)
        DataVersion preview = preview();
        var rod = BedrockBlocks.EXPOSED_LIGHTNING_ROD.defaultState();
        assertEquals(0x876B62FF, withPreviews.palette(preview.protocolVersion()).resolve(rod).behaviour().get(BlockBehaviour.MAP_COLOR));
        assertEquals(0xD87F33FF, releases.palette(preview.protocolVersion()).resolve(rod).behaviour().get(BlockBehaviour.MAP_COLOR),
            "the preview's protocol without previews: the release's palette and values");
        assertEquals(0xD87F33FF, withPreviews.vanilla(releases.newest()).resolve(rod).behaviour().get(BlockBehaviour.MAP_COLOR),
            "the release in a Paletter that serves previews too");
    }

    @Test
    void previewConstantsResolveThroughFallbacks() {
        // BRITTLE_ICE is only in the 26.70 preview, and the constants are linked to the newest release
        assertFalse(BedrockBlocks.BRITTLE_ICE.isAvailable());
        assertNotEquals(BedrockBlocks.BRITTLE_ICE, BedrockBlocks.BRITTLE_ICE.resolved());
    }
}
