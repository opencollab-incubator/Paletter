package dev.opencollab.paletter.internal.data;

import org.checkerframework.checker.nullness.qual.NonNull;
import org.cloudburstmc.nbt.NbtMap;

import java.util.List;
import java.util.Map;

/**
 * What one experiment toggle adds to a version's vanilla content, as BDS showed it: the bundled data of a version is
 * captured without experiments, so this content is either missing from it (new items) or present but not usable
 * without the toggle (blocks in the palette, items in the registry that only the toggle turns on). A Paletter treats it
 * as missing unless it enables the toggle ({@code Paletter.Builder#experiments}), so ordinary fallbacks apply to it; a block
 * is gated with its item (the block to item relation). The one exception is the item registry: the items of the data stay
 * in it, as BDS registers them in a world without the toggle too (the captures without experiments have them).
 * <p>
 * Items the toggle only changes are not part of it: they stay usable without the toggle, with the values of the data;
 * {@code changedItems} holds the values BDS sends with the toggle, which a Paletter that enables it uses instead.
 * <p>
 * Recorded by the generator's {@code update} (one capture per toggle against one without any, see
 * docs/data-pipeline.md, "Experiments").
 *
 * @param items item identifiers the toggle adds to the item registry or the Script API item types, or first puts into
 *              the creative inventory
 * @param blocks block identifiers the toggle adds to the Script API block types or to the start game block properties
 * @param creative creative stacks the toggle adds, as {@code identifier} or {@code identifier:damage}
 * @param creativeWithoutBlock the items of those stacks none of whose stacks carries a block in the capture with the toggle:
 *                             one that places a block (doors, signs, beds) is sent without it
 * @param changedItems the items of the data whose version, component based flag or components the toggle changes, with the
 *                     values of the capture with the toggle
 *
 * @since 1.0.0
 */
public record ExperimentContent(@NonNull List<String> items, @NonNull List<String> blocks, @NonNull List<String> creative,
                                @NonNull List<String> creativeWithoutBlock, @NonNull Map<String, ItemValues> changedItems) {
    public static final ExperimentContent EMPTY = new ExperimentContent(List.of(), List.of(), List.of());

    public ExperimentContent {
        items = List.copyOf(items);
        blocks = List.copyOf(blocks);
        creative = List.copyOf(creative);
        creativeWithoutBlock = List.copyOf(creativeWithoutBlock);
        changedItems = Map.copyOf(changedItems);
    }

    /** Content that changes no item of the data. */
    public ExperimentContent(@NonNull List<String> items, @NonNull List<String> blocks, @NonNull List<String> creative,
                             @NonNull List<String> creativeWithoutBlock) {
        this(items, blocks, creative, creativeWithoutBlock, Map.of());
    }

    /** Content whose creative stacks carry a block wherever their item places one. */
    public ExperimentContent(@NonNull List<String> items, @NonNull List<String> blocks, @NonNull List<String> creative) {
        this(items, blocks, creative, List.of());
    }

    public boolean isEmpty() {
        return items.isEmpty() && blocks.isEmpty() && creative.isEmpty() && creativeWithoutBlock.isEmpty() && changedItems.isEmpty();
    }

    /** The values of an item with the toggle, as BDS sends them (the runtime id stays the one of the data). */
    public record ItemValues(int version, boolean componentBased, @NonNull NbtMap componentData) {
    }
}
