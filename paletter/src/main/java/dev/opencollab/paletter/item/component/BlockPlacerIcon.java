package dev.opencollab.paletter.item.component;

import dev.opencollab.paletter.annotation.Experimental;
import org.checkerframework.checker.nullness.qual.NonNull;

/**
 * {@code minecraft:block_placer.canUseBlockAsIcon}: a wire-only byte of {@link BlockPlacer} that add-on JSON cannot set.
 * Bedrock Dedicated Server always sends 1 (every block placer of the spec captures, 1.26.36.1 to 1.26.70.26), which
 * {@link BlockPlacer} writes; this component replaces it. Needs a {@link BlockPlacer} on the item, else nothing is sent.
 * What the client does with 0 is unverified.
 *
 * @since 1.0.0
 */
@Experimental
public final class BlockPlacerIcon implements WireOnlyItemComponent {
    /**
     * The wire path (there is no add-on JSON name).
     *
     * @since 1.0.0
     */
    public static final String NAME = "minecraft:block_placer.canUseBlockAsIcon";

    private final boolean canUseBlockAsIcon;

    private BlockPlacerIcon(boolean canUseBlockAsIcon) {
        this.canUseBlockAsIcon = canUseBlockAsIcon;
    }

    /**
     * Returns whether the client may show the placed block as the item's icon.
     *
     * @return the {@code canUseBlockAsIcon} byte sent to the client
     * @since 1.0.0
     */
    public boolean canUseBlockAsIcon() {
        return canUseBlockAsIcon;
    }

    /**
     * Creates the component.
     *
     * @param canUseBlockAsIcon the {@code canUseBlockAsIcon} byte sent to the client
     * @return the component
     * @since 1.0.0
     */
    public static @NonNull BlockPlacerIcon of(boolean canUseBlockAsIcon) {
        return new BlockPlacerIcon(canUseBlockAsIcon);
    }

    @Override
    public @NonNull String name() {
        return NAME;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || o instanceof BlockPlacerIcon other && canUseBlockAsIcon == other.canUseBlockAsIcon;
    }

    @Override
    public int hashCode() {
        return Boolean.hashCode(canUseBlockAsIcon);
    }

    @Override
    public String toString() {
        return "BlockPlacerIcon[canUseBlockAsIcon=" + canUseBlockAsIcon + "]";
    }
}
