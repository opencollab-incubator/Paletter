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
 * The reading {@link Io}: gives a component back from the NBT BDS sent (the item's components compound, the block's
 * property data, a trait's element). What it cannot give back is in {@link #unrecoverable()}; it never guesses. Not API.
 */
public final class WireReader implements Io {
    private final WireContext ctx;
    private final NbtMap in;
    private final List<String> unrecoverable;
    /** The fields read so far, by this reader and the readers of its elements ({@link #mark}). */
    private final int[] reads;

    public WireReader(@NonNull WireContext ctx, @NonNull NbtMap in) {
        this(ctx, in, new ArrayList<>(), new int[1]);
    }

    private WireReader(WireContext ctx, NbtMap in, List<String> unrecoverable, int[] reads) {
        this.ctx = ctx;
        this.in = in;
        this.unrecoverable = unrecoverable;
        this.reads = reads;
    }

    /** @return what the read could not give back, with why */
    public @NonNull List<String> unrecoverable() {
        return unrecoverable;
    }

    @Override
    public @NonNull WireContext ctx() {
        return ctx;
    }

    @Override
    public boolean reading() {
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
    public <T, V> void field(@NonNull String path, @NonNull Leaf<V> leaf, @Nullable T c, @NonNull Function<T, ? extends V> get,
                             @NonNull Consumer<? super V> set) {
        Object nbt = get(path);
        if (nbt == null) {
            return;
        }
        V value = leaf.read(nbt);
        if (value == null) {
            unrecoverable.add(path + " = " + nbt + " reads as no value");
            return;
        }
        set.accept(value);
        reads[0]++;
    }

    @Override
    public <T, V> void own(@NonNull String path, @NonNull Leaf<V> leaf, @Nullable T c, @NonNull Function<T, ? extends V> get,
                           @NonNull Consumer<? super V> set) {
        field(path, leaf, c, get, set);
    }

    @Override
    public int mark() {
        return reads[0];
    }

    @Override
    public <T> void object(int mark, @NonNull Supplier<T> build, @NonNull Consumer<? super T> set) {
        if (reads[0] > mark) {
            T value = result(null, build);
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
                            @NonNull BiFunction<Io, E, E> element) {
        if (!(get(path) instanceof NbtList<?> list)) {
            return;
        }
        List<E> out = new ArrayList<>();
        for (Object e : list) {
            E value = e instanceof NbtMap map ? element.apply(new WireReader(ctx, map, unrecoverable, reads), null) : null;
            if (value == null) {
                unrecoverable.add(path + " has an element that reads as no value");
                return;
            }
            out.add(value);
        }
        set.accept(out);
        reads[0]++;
    }

    @Override
    public void drop(@NonNull String component, @NonNull String message) {
    }

    @Override
    public void derive(@NonNull Writes writes) {
    }

    @Override
    public void oneWay(@NonNull String what, @NonNull Writes writes) {
        unrecoverable.add(what + " is written one way");
    }

    @Override
    public <T> @Nullable T result(@Nullable T c, @NonNull Supplier<T> build) {
        try {
            return build.get();
        } catch (RuntimeException e) {
            unrecoverable.add("the value does not build: " + e.getMessage());
            return null;
        }
    }
}
