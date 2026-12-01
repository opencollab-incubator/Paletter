package dev.opencollab.paletter.internal.component;

import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.nbt.NbtList;
import org.cloudburstmc.nbt.NbtMap;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The decoding {@link Ops}: gives a component back from the NBT BDS sent (the item's components compound, the block's
 * components, a trait's element). What it cannot give back is in {@link #unrecoverable()}; it never guesses. Not API.
 */
public final class DecoderOps implements Ops {
    private final WireContext ctx;
    private final NbtMap in;
    private final List<String> unrecoverable;
    /** The fields decoded so far, by this decoder and the decoders of its elements ({@link #mark}). */
    private final int[] decoded;

    public DecoderOps(@NonNull WireContext ctx, @NonNull NbtMap in) {
        this(ctx, in, new ArrayList<>(), new int[1]);
    }

    private DecoderOps(WireContext ctx, NbtMap in, List<String> unrecoverable, int[] decoded) {
        this.ctx = ctx;
        this.in = in;
        this.unrecoverable = unrecoverable;
        this.decoded = decoded;
    }

    /** @return what decoding could not give back, with why */
    public @NonNull List<String> unrecoverable() {
        return unrecoverable;
    }

    @Override
    public @NonNull WireContext ctx() {
        return ctx;
    }

    @Override
    public boolean decoding() {
        return true;
    }

    /** @return the leaf at a dotted path, or null */
    public @Nullable Object get(@NonNull String path) {
        Object node = in;
        for (String key : path.split("\\.")) {
            if (!(node instanceof NbtMap map)) {
                return null;
            }
            node = map.get(key);
        }
        return node;
    }

    @Override
    public <T, V> void field(@NonNull String path, @NonNull Codec<V> codec, @Nullable T c, @NonNull Function<T, ? extends V> get,
                             @NonNull Consumer<? super V> set) {
        Object nbt = get(path);
        if (nbt == null) {
            return;
        }
        V value = codec.resolve(this).decode(nbt);
        if (value == null) {
            unrecoverable.add(path + " = " + nbt + " decodes to no value");
            return;
        }
        set.accept(value);
        decoded[0]++;
    }

    @Override
    public <T, V> void own(@NonNull String path, @NonNull Codec<V> codec, @Nullable T c, @NonNull Function<T, ? extends V> get,
                           @NonNull Consumer<? super V> set) {
        field(path, codec, c, get, set);
    }

    @Override
    public <V> void decoded(@NonNull String path, @NonNull Codec<V> codec, @NonNull Consumer<? super V> set) {
        field(path, codec, null, x -> null, set);
    }

    @Override
    public <T, V> void encoded(@NonNull Share share, @NonNull String path, @NonNull Codec<V> codec, @Nullable T c,
                               @NonNull Function<T, ? extends V> get) {
    }

    @Override
    public <T> void absent(@NonNull String path, @Nullable Object nbt, @Nullable T c, @NonNull Function<T, ?> get) {
    }

    @Override
    public void notDecoded(@NonNull String what) {
        unrecoverable.add(what + " is not recoverable (encode only)");
    }

    @Override
    public int mark() {
        return decoded[0];
    }

    @Override
    public <T> void object(int mark, @NonNull Supplier<T> build, @NonNull Consumer<? super T> set) {
        if (decoded[0] > mark) {
            T value = build(null, build);
            if (value != null) {
                set.accept(value);
            }
        }
    }

    @Override
    public void constant(@NonNull String path, @NonNull Object nbt) {
    }

    @Override
    public <T, E> void list(@NonNull String path, @Nullable T c, @NonNull Function<T, List<E>> get, @NonNull Consumer<List<E>> set,
                            @NonNull BiFunction<Ops, E, E> element) {
        if (!(get(path) instanceof NbtList<?> list)) {
            return;
        }
        List<E> out = new ArrayList<>();
        for (Object e : list) {
            E value = e instanceof NbtMap map ? element.apply(new DecoderOps(ctx, map, unrecoverable, decoded), null) : null;
            if (value == null) {
                unrecoverable.add(path + " has an element that decodes to no value");
                return;
            }
            out.add(value);
        }
        set.accept(out);
        decoded[0]++;
    }

    @Override
    public void drop(@NonNull String component, @NonNull String message) {
    }

    @Override
    public void derived(@NonNull Encode encode) {
    }

    @Override
    public void encodeOnly(@NonNull String what, @NonNull Encode encode) {
        unrecoverable.add(what + " is not recoverable (encode only)");
    }

    @Override
    public <T> @Nullable T build(@Nullable T c, @NonNull Supplier<T> build) {
        try {
            return build.get();
        } catch (RuntimeException e) {
            unrecoverable.add("the value does not build: " + e.getMessage());
            return null;
        }
    }
}
