package dev.opencollab.paletter.block;

import dev.opencollab.paletter.annotation.Internal;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition;

/**
 * A block state definition in a compiled palette: the runtime id of a state. Instances are unique per palette and
 * compared by identity, so {@code ==} between definitions from the same palette is safe.
 * <p>
 * Vanilla states are additionally shared between all palettes of a
 * {@link dev.opencollab.paletter.Paletter}, across versions: equal state, same instance. That is why a state does not
 * know its key: ask the palette you have the state from,
 * {@link dev.opencollab.paletter.Palette#blockState(BlockDefinition)}.
 *
 * @since 1.0.0
 */
public final class RegisteredBlockState implements BlockDefinition {
    private final int runtimeId;
    private final NbtMap state;
    private final boolean custom;

    /**
     * Creates the definition of a state, done by the palette compiler.
     *
     * @param runtimeId the runtime id, the hash of the state or the next free id after it
     * @param state the state as {@code {name, states}}
     * @param custom whether the state belongs to a custom block added by a layer
     * @hidden
     */
    @Internal
    public RegisteredBlockState(int runtimeId, NbtMap state, boolean custom) {
        this.runtimeId = runtimeId;
        this.state = state;
        this.custom = custom;
    }

    /**
     * The runtime id of this state.
     *
     * @return the runtime id: the hash of the state, see {@link BlockHashes#hash}, or for a custom state whose hash a state of
     * another block has, the next free id after it
     */
    @Override
    public int getRuntimeId() {
        return runtimeId;
    }

    /**
     * The state as sent to the client.
     *
     * @return the state as {@code {name, states}}
     * @since 1.0.0
     */
    public @NonNull NbtMap getState() {
        return state;
    }

    /**
     * The block identifier of this state.
     *
     * @return the {@code name} of the state, e.g. {@code minecraft:stone}
     * @since 1.0.0
     */
    public @NonNull String identifier() {
        return state.getString("name");
    }

    /**
     * The state values of this state.
     *
     * @return the {@code states} compound of the state
     * @since 1.0.0
     */
    public @NonNull NbtMap states() {
        return state.getCompound("states");
    }

    /**
     * Whether this is a custom state.
     *
     * @return true if this state belongs to a custom block added by a layer
     * @since 1.0.0
     */
    public boolean isCustom() {
        return custom;
    }

    @Override
    public String toString() {
        return "RegisteredBlockState{" + runtimeId + " " + state.getString("name") + state.getCompound("states") + "}";
    }
}
