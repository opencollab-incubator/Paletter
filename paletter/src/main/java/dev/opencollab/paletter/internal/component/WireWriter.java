package dev.opencollab.paletter.internal.component;

import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** The writing {@link Io}: puts each leaf of a component into its node. Not API. */
public final class WireWriter implements Io {
    private final WireContext ctx;
    private final WireNode out;
    /** The component, for reports. */
    private final String component;

    public WireWriter(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull String component) {
        this.ctx = ctx;
        this.out = out;
        this.component = component;
    }

    @Override
    public @NonNull WireContext ctx() {
        return ctx;
    }

    @Override
    public boolean reading() {
        return false;
    }

    @Override
    public <T, V> void field(@NonNull String path, @NonNull Leaf<V> leaf, @Nullable T c, @NonNull Function<T, ? extends V> get,
                             @NonNull Consumer<? super V> set) {
        Object nbt = nbt(path, leaf, c, get);
        if (nbt != null) {
            out.put(path, nbt);
        }
    }

    @Override
    public <T, V> void own(@NonNull String path, @NonNull Leaf<V> leaf, @Nullable T c, @NonNull Function<T, ? extends V> get,
                           @NonNull Consumer<? super V> set) {
        Object nbt = nbt(path, leaf, c, get);
        if (nbt != null) {
            out.own(path, nbt);
        }
    }

    private <T, V> @Nullable Object nbt(String path, Leaf<V> leaf, @Nullable T c, Function<T, ? extends V> get) {
        V value = c == null ? null : get.apply(c);
        if (value == null) {
            return null;
        }
        Object nbt = leaf.write(value);
        if (nbt == null) {
            ctx.drop(component, path + " has no known wire value for " + value);
        }
        return nbt;
    }

    @Override
    public int mark() {
        return 0;
    }

    @Override
    public <T> void object(int mark, @NonNull Supplier<T> build, @NonNull Consumer<? super T> set) {
    }

    @Override
    public void constant(@NonNull String path, @NonNull Object nbt) {
        out.put(path, nbt);
    }

    @Override
    public <T, E> void list(@NonNull String path, @Nullable T c, @NonNull Function<T, List<E>> get, @NonNull Consumer<List<E>> set,
                            @NonNull BiFunction<Io, E, E> element) {
        out.list(path);
        for (E e : get.apply(c)) {
            element.apply(new WireWriter(ctx, out.element(path), component), e);
        }
    }

    @Override
    public void drop(@NonNull String component, @NonNull String message) {
        ctx.drop(component, message);
    }

    @Override
    public void derive(@NonNull Writes writes) {
        writes.write(ctx, out);
    }

    @Override
    public void oneWay(@NonNull String what, @NonNull Writes writes) {
        writes.write(ctx, out);
    }

    @Override
    public <T> T result(@Nullable T c, @NonNull Supplier<T> build) {
        return c;
    }
}
