package dev.opencollab.paletter.internal.component;

import org.checkerframework.checker.nullness.qual.NonNull;

/**
 * When a part of a codec holds: a protocol window, an experiment toggle, or a combination. The codecs say
 * {@code since(V26_40)}, {@code until(V26_60)}, {@code experiment("voxel_shapes")}, {@code since(V26_70).and(...)};
 * {@link Ops#when}, the {@code when} argument of {@link Ops#field} and {@link Codec#versioned} take one. Not API.
 */
@FunctionalInterface
public interface Condition {
    boolean test(@NonNull Ops ops);

    /** From a protocol on (a {@link ComponentIndex} version constant). */
    static @NonNull Condition since(int protocol) {
        return ops -> ops.protocol() >= protocol;
    }

    /** Before a protocol. */
    static @NonNull Condition until(int protocol) {
        return ops -> ops.protocol() < protocol;
    }

    /** From {@code since} on, before {@code until}. */
    static @NonNull Condition between(int since, int until) {
        return since(since).and(until(until));
    }

    /** With an experiment toggle the palette enables. */
    static @NonNull Condition experiment(@NonNull String toggle) {
        return ops -> ops.experiment(toggle);
    }

    /** Without an experiment toggle. */
    static @NonNull Condition without(@NonNull String toggle) {
        return experiment(toggle).negate();
    }

    default @NonNull Condition and(@NonNull Condition other) {
        return ops -> test(ops) && other.test(ops);
    }

    default @NonNull Condition or(@NonNull Condition other) {
        return ops -> test(ops) || other.test(ops);
    }

    default @NonNull Condition negate() {
        return ops -> !test(ops);
    }
}
