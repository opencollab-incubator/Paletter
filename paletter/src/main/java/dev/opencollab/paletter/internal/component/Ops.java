package dev.opencollab.paletter.internal.component;

import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Both directions of a component codec: one {@code describe(Ops ops, C c)} per component names each leaf once; the
 * {@link EncoderOps} writes it from the value, the {@link DecoderOps} reads the value from it (gophertunnel's
 * {@code protocol.IO} over an NBT compound by dotted path, in DataFixerUpper's words). A field is a getter of the value
 * and a setter of its builder: encoding calls the getter, decoding the setter.
 * <p>
 * What only one direction has: {@link #derived} encodes leaves another leaf already decodes (a fan-out into
 * {@code item_properties}), {@link #encodeOnly} encodes leaves nothing decodes; decoding reports those as not recoverable.
 * Versions and experiments are {@link Condition}s: {@link #when}, the {@code when} of {@link #field}, {@link Codec#versioned}.
 */
public interface Ops {
    /** The palette's version, experiments, registry and report. */
    @NonNull WireContext ctx();

    default int protocol() {
        return ctx().protocol();
    }

    default boolean experiment(@NonNull String toggle) {
        return ctx().experiment(toggle);
    }

    /** @return whether the condition holds for these ops */
    default boolean holds(@NonNull Condition condition) {
        return condition.test(this);
    }

    boolean decoding();

    default boolean encoding() {
        return !decoding();
    }

    /**
     * A field on one leaf.
     *
     * @param c   the value being encoded, null when decoding (or when an enclosing object is not set)
     * @param get the field of the value; a null field encodes nothing (its absent leaves are {@link #derived})
     * @param set the field of the builder, given what the leaf decodes to
     */
    <T, V> void field(@NonNull String path, @NonNull Codec<V> codec, @Nullable T c, @NonNull Function<T, ? extends V> get,
                      @NonNull Consumer<? super V> set);

    /** {@link #field} only where {@code when} holds. */
    default <T, V> void field(@NonNull String path, @NonNull Codec<V> codec, @Nullable T c, @NonNull Function<T, ? extends V> get,
                              @NonNull Consumer<? super V> set, @NonNull Condition when) {
        if (when.test(this)) {
            field(path, codec, c, get, set);
        }
    }

    /**
     * A leaf encoded from a field that another leaf decodes (a fan-out, a second leaf of the value): decoding skips it.
     * {@code share} is how the leaf is put: {@link Share#SET}, or for a leaf several components write {@link Share#OWN} or
     * {@link Share#UNOWNED} ({@link WireNode#own}).
     */
    <T, V> void encoded(@NonNull Share share, @NonNull String path, @NonNull Codec<V> codec, @Nullable T c, @NonNull Function<T, ? extends V> get);

    /** {@link #encoded} with {@link Share#SET}. */
    default <T, V> void encoded(@NonNull String path, @NonNull Codec<V> codec, @Nullable T c, @NonNull Function<T, ? extends V> get) {
        encoded(Share.SET, path, codec, c, get);
    }

    /** How a leaf is put into the node. */
    enum Share {
        SET, OWN, UNOWNED
    }

    /** What BDS sends for a field that is not set: {@code nbt}, or the leaf left out for null. Decoding skips it. */
    <T> void absent(@NonNull String path, @Nullable Object nbt, @Nullable T c, @NonNull Function<T, ?> get);

    /**
     * The report of a value no table of a field has a leaf for, once for all the field's tables of the same values: dropped
     * ({@link WireContext#drop}) or sent through another leaf ({@link WireContext#changed}); the message is
     * {@code field + " = " + key + tail}.
     */
    default <T> void unknown(@NonNull String component, @Nullable T c, @NonNull Function<T, ?> key, java.util.@NonNull Set<String> known,
                             boolean dropped, @NonNull String field, @NonNull String tail) {
        Object value = encoding() && c != null ? key.apply(c) : null;
        // a list's values each
        java.util.Collection<?> values = value instanceof java.util.Collection<?> list ? list : value == null ? List.of() : List.of(value);
        for (Object each : values) {
            if (!known.contains(String.valueOf(each))) {
                if (dropped) {
                    ctx().drop(component, field + " = " + each + tail);
                } else {
                    ctx().changed(component, field + " = " + each + tail);
                }
            }
        }
    }

    /** A field that leaves encoded nothing decodes: decoding reports {@code what} as not recoverable when it is set. */
    void notDecoded(@NonNull String what);

    /** {@link #drop} where the value is set and {@code when} holds for it (a value this version cannot send). */
    default <T> void drop(@NonNull String component, @NonNull String message, @Nullable T c, java.util.function.@NonNull Predicate<T> when) {
        if (encoding() && c != null && when.test(c)) {
            drop(component, message);
        }
    }

    /** {@link #field} on a leaf several components write, owned by this one ({@link WireNode#own}). */
    <T, V> void own(@NonNull String path, @NonNull Codec<V> codec, @Nullable T c, @NonNull Function<T, ? extends V> get,
                    @NonNull Consumer<? super V> set);

    /** {@link #own} only where {@code when} holds. */
    default <T, V> void own(@NonNull String path, @NonNull Codec<V> codec, @Nullable T c, @NonNull Function<T, ? extends V> get,
                            @NonNull Consumer<? super V> set, @NonNull Condition when) {
        if (when.test(this)) {
            own(path, codec, c, get, set);
        }
    }

    /** @return a mark before the fields of an object ({@link #object}) */
    int mark();

    /** The end of an object's fields: decoding sets the object if a field since the mark was decoded. */
    <T> void object(int mark, @NonNull Supplier<T> build, @NonNull Consumer<? super T> set);

    /** A leaf BDS sends whatever the value ({@link Codec#REMOVE} to leave it out): encoded, not decoded. */
    void constant(@NonNull String path, @NonNull Object nbt);

    /** A list of objects: one compound per entry, each described by {@code element} (with a null entry when decoding). */
    <T, E> void list(@NonNull String path, @Nullable T c, @NonNull Function<T, List<E>> get, @NonNull Consumer<List<E>> set,
                     @NonNull BiFunction<Ops, E, E> element);

    /** Reports a value left out of this version ({@link WireContext#drop}); decoding has nothing to report. */
    void drop(@NonNull String component, @NonNull String message);

    /** Leaves encoded from the value that another leaf decodes: decoding skips them. */
    void derived(@NonNull Encode encode);

    /** Leaves encoded from the value that nothing decodes: decoding reports {@code what} as not recoverable. */
    void encodeOnly(@NonNull String what, @NonNull Encode encode);

    /** @return the value: encoding the one given, decoding the builder's, or null if it does not build */
    <T> @Nullable T build(@Nullable T c, @NonNull Supplier<T> build);

    /** Runs {@code body} where {@code condition} holds; chain {@link Branch#orWhen} and {@link Branch#otherwise}. */
    default @NonNull Branch when(@NonNull Condition condition, @NonNull Runnable body) {
        return new Branch(this, false).orWhen(condition, body);
    }

    /** Encodes into the node of the codec: write-only code, for {@link #derived} and {@link #encodeOnly}. */
    @FunctionalInterface
    interface Encode {
        void encode(@NonNull WireContext ctx, @NonNull WireNode out);
    }

    /** A chain of {@link #when}: the first that holds runs. */
    final class Branch {
        private final Ops ops;
        private boolean taken;

        private Branch(Ops ops, boolean taken) {
            this.ops = ops;
            this.taken = taken;
        }

        public @NonNull Branch orWhen(@NonNull Condition condition, @NonNull Runnable body) {
            if (!taken && condition.test(ops)) {
                taken = true;
                body.run();
            }
            return this;
        }

        public void otherwise(@NonNull Runnable body) {
            if (!taken) {
                taken = true;
                body.run();
            }
        }
    }
}
