package dev.opencollab.paletter.internal.component;

import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Both directions of a component codec: one {@code describe(Io io, T c)} per component names each leaf once, and the
 * {@link WireWriter} writes it from the value while the {@link WireReader} reads the value from it (gophertunnel's
 * {@code protocol.IO}, over an NBT compound by dotted path instead of a byte stream). A field is a getter of the value
 * and a setter of its builder, Java's stand-in for a pointer: writing calls the getter, reading the setter.
 * <p>
 * What only one direction has: {@link #derive} writes leaves another leaf already gives back (a fan-out into
 * {@code item_properties}), {@link #oneWay} writes leaves nothing gives back, which reading reports as not recoverable.
 */
public interface Io {
    /** The palette's version, experiments, registry and report. */
    @NonNull WireContext ctx();

    default int protocol() {
        return ctx().protocol();
    }

    default boolean experiment(@NonNull String toggle) {
        return ctx().experiment(toggle);
    }

    boolean reading();

    default boolean writing() {
        return !reading();
    }

    /**
     * A field on one leaf.
     *
     * @param c   the value being written, null when reading
     * @param get the field of the value; a null field writes nothing (its absent leaves are a {@link #derive})
     * @param set the field of the builder, given what the leaf reads as
     */
    <T, V> void field(@NonNull String path, @NonNull Leaf<V> leaf, @Nullable T c, @NonNull Function<T, ? extends V> get,
                      @NonNull Consumer<? super V> set);

    /** {@link #field} on a leaf several components write, owned by this one ({@link WireNode#own}). */
    <T, V> void own(@NonNull String path, @NonNull Leaf<V> leaf, @Nullable T c, @NonNull Function<T, ? extends V> get,
                    @NonNull Consumer<? super V> set);

    /** @return a mark before the fields of an object ({@link #object}) */
    int mark();

    /**
     * The end of an object's fields: reading sets the object if a field since the mark was read. The fields take the
     * object's value ({@code null} when reading or when it is not set) and its builder.
     */
    <T> void object(int mark, @NonNull Supplier<T> build, @NonNull Consumer<? super T> set);

    /** A leaf BDS sends whatever the value: written, not read. */
    void constant(@NonNull String path, @NonNull Object nbt);

    /**
     * A list of objects: one element per entry, each described by {@code element} against its compound (with a null
     * entry when reading).
     */
    <T, E> void list(@NonNull String path, @Nullable T c, @NonNull Function<T, List<E>> get, @NonNull Consumer<List<E>> set,
                     @NonNull BiFunction<Io, E, E> element);

    /** Reports a value left out of this version ({@link WireContext#drop}); reading has nothing to report. */
    void drop(@NonNull String component, @NonNull String message);

    /** Leaves written from the value that another leaf gives back: reading skips them. */
    void derive(@NonNull Writes writes);

    /** Leaves written from the value that nothing gives back: reading reports {@code what} as not recoverable. */
    void oneWay(@NonNull String what, @NonNull Writes writes);

    /** @return the value: when writing the one given, when reading the builder's, or null if it does not build */
    <T> @Nullable T result(@Nullable T c, @NonNull Supplier<T> build);

    /** Writes into the node of the codec: the old write-only code, for {@link #derive} and {@link #oneWay}. */
    @FunctionalInterface
    interface Writes {
        void write(@NonNull WireContext ctx, @NonNull WireNode out);
    }
}
