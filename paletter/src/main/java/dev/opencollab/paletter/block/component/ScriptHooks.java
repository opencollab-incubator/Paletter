package dev.opencollab.paletter.block.component;

import org.checkerframework.checker.nullness.qual.NonNull;

/**
 * {@code minecraft:custom_components}: which script callbacks the block's custom components register. The client is only
 * told whether any component handles the interaction and the placement; component names and parameters never reach it.
 * Always sent in the form of block format 1.21.90 and later (not as the old list of component names).
 * <p>
 * BDS (read from a probe add-on on 1.26.63.1, matching the white-box; the spec add-on's {@code script} variants capture it
 * since): three bytes, {@code hasPlayerInteract}, {@code hasPlayerPlacing}, {@code isV1Component}. The old form
 * ({@code "minecraft:custom_components": ["ns:name"]}, formats up to 1.21.80) sends 1, 1, 1 whatever the script registers;
 * from format 1.21.90 BDS drops it with a content log error, from 1.26.20 it rejects the block. The new form ({@code "ns:name":
 * {parameters}} as a component key) sends {@code isV1Component} 0 and each flag 1 only if a component of the block has
 * {@code onPlayerInteract} or {@code beforeOnPlayerPlace}; other callbacks change nothing. The event components it replaces
 * ({@code on_fall_on}, {@code on_interact}, {@code on_placed}, {@code on_player_destroyed}, {@code on_player_placing},
 * {@code on_step_off}, {@code on_step_on}) are rejected by BDS 1.26.63 at every format version tried. Open: whether the
 * compound is sent with neither callback, in permutations, and with a name the script did not register.
 *
 * @since 1.0.0
 */
public final class ScriptHooks implements WireOnlyBlockComponent {
    /**
     * The component name.
     *
     * @since 1.0.0
     */
    public static final String NAME = "minecraft:custom_components";

    private final boolean playerInteract;
    private final boolean playerPlacing;

    private ScriptHooks(boolean playerInteract, boolean playerPlacing) {
        this.playerInteract = playerInteract;
        this.playerPlacing = playerPlacing;
    }

    /**
     * Returns whether a custom component handles the interaction.
     *
     * @return whether any component registers {@code onPlayerInteract}
     * @since 1.0.0
     */
    public boolean playerInteract() {
        return playerInteract;
    }

    /**
     * Returns whether a custom component handles the placement.
     *
     * @return whether any component registers {@code beforeOnPlayerPlace}
     * @since 1.0.0
     */
    public boolean playerPlacing() {
        return playerPlacing;
    }

    /**
     * Creates the component.
     *
     * @param playerInteract whether any component registers {@code onPlayerInteract}
     * @param playerPlacing  whether any component registers {@code beforeOnPlayerPlace}
     * @return the component
     * @since 1.0.0
     */
    public static @NonNull ScriptHooks of(boolean playerInteract, boolean playerPlacing) {
        return new ScriptHooks(playerInteract, playerPlacing);
    }

    @Override
    public @NonNull String name() {
        return NAME;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || o instanceof ScriptHooks other && playerInteract == other.playerInteract && playerPlacing == other.playerPlacing;
    }

    @Override
    public int hashCode() {
        return 31 * Boolean.hashCode(playerInteract) + Boolean.hashCode(playerPlacing);
    }

    @Override
    public String toString() {
        return "ScriptHooks[playerInteract=" + playerInteract + ", playerPlacing=" + playerPlacing + "]";
    }
}
