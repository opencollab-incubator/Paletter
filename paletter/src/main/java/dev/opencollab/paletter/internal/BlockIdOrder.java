package dev.opencollab.paletter.internal;

import java.util.Comparator;
import java.util.Locale;

/**
 * The order in which BDS numbers custom blocks: descending by the name of the block's file, and the file listing of Windows
 * BDS sorts names in upper case, so {@code _} comes after every letter ({@code b_x} before {@code block_x} when listed, and
 * after it when descending); digits compare as text ({@code _80} before {@code _8} when descending). Captured: in
 * {@code data/bds/1.26.63.1/creative-probe-file-order} the files {@code b14.json} to {@code b01.json} got ids 10000 to 10013;
 * every committed spec capture follows the rule (1190 blocks and more, no exception; BDS 1.26.36.1 with the schema in the
 * add-on: 1338 blocks; {@code CreativeOrderCheckTest.blockMapOrderMatchesTheSpecCaptures}). For add-ons whose file names do
 * not sort like their identifiers, block items order differently than on BDS; item order is unaffected.
 * Paletter has no files and uses the identifier, which has the same order for the usual layout of one file per block
 * named after it.
 * <p>
 * The order is per behavior pack: BDS numbers the blocks of a pack after those of the packs before it in the world's pack
 * list (BDS 1.26.36.1: two packs listed after the main pack got the last ids, although by name they come first). Paletter has
 * no packs: its blocks are one pack.
 */
public final class BlockIdOrder {
    /** Custom block identifiers from the lowest block id (10000) up. */
    public static final Comparator<String> DESCENDING = Comparator.comparing((String identifier) -> identifier.toUpperCase(Locale.ROOT))
        .thenComparing(Comparator.<String>naturalOrder()).reversed();

    private BlockIdOrder() {
    }
}
