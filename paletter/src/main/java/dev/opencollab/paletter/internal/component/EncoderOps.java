package dev.opencollab.paletter.internal.component;

import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** The encoding {@link Ops}: puts each leaf of a component into its node. Not API. */
public final class EncoderOps implements Ops {
    private final WireContext ctx;
    private final WireNode out;
    /** The component, for reports. */
    private final String component;

    public EncoderOps(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull String component) {
        this.ctx = ctx;
        this.out = out;
        this.component = component;
    }

    @Override
    public @NonNull WireContext ctx() {
        return ctx;
    }

    @Override
    public boolean decoding() {
        return false;
    }

    @Override
    public <T, V> void field(@NonNull String path, @NonNull Codec<V> codec, @Nullable T c, @NonNull Function<T, ? extends V> get,
                             @NonNull Consumer<? super V> set) {
        Object nbt = encode(path, codec, c, get);
        if (nbt != null) {
            out.put(path, nbt);
        }
    }

    @Override
    public <T, V> void own(@NonNull String path, @NonNull Codec<V> codec, @Nullable T c, @NonNull Function<T, ? extends V> get,
                           @NonNull Consumer<? super V> set) {
        Object nbt = encode(path, codec, c, get);
        if (nbt != null) {
            out.own(path, nbt);
        }
    }

    @Override
    public <T, V> void encoded(@NonNull Share share, @NonNull String path, @NonNull Codec<V> codec, @Nullable T c,
                               @NonNull Function<T, ? extends V> get) {
        V value = c == null ? null : get.apply(c);
        if (value == null) {
            return;
        }
        // a value without a leaf keeps the leaf's default; Ops#unknown reports it
        Object nbt = codec.resolve(this).encode(value);
        if (nbt == null) {
            return;
        } else if (nbt == Codec.REMOVE) {
            out.remove(path);
        } else {
            switch (share) {
                case SET -> out.put(path, nbt);
                case OWN -> out.own(path, nbt);
                case UNOWNED -> out.putUnowned(path, nbt);
            }
        }
    }

    @Override
    public <T> void absent(@NonNull String path, @Nullable Object nbt, @Nullable T c, @NonNull Function<T, ?> get) {
        if (c != null && get.apply(c) == null) {
            if (nbt == null) {
                out.remove(path);
            } else {
                out.put(path, nbt);
            }
        }
    }

    @Override
    public void notDecoded(@NonNull String what) {
    }

    private <T, V> @Nullable Object encode(String path, Codec<V> codec, @Nullable T c, Function<T, ? extends V> get) {
        V value = c == null ? null : get.apply(c);
        if (value == null) {
            return null;
        }
        Object nbt = codec.resolve(this).encode(value);
        if (nbt == null) {
            ctx.drop(component, path + " has no known wire value for " + value);
        }
        return nbt;
    }

    @Override
    public <V> void decoded(@NonNull String path, @NonNull Codec<V> codec, @NonNull Consumer<? super V> set) {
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
                            @NonNull BiFunction<Ops, E, E> element) {
        List<E> list = c == null ? null : get.apply(c);
        if (list == null) {
            return;
        }
        out.list(path);
        for (E e : list) {
            element.apply(new EncoderOps(ctx, out.element(path), component), e);
        }
    }

    @Override
    public void drop(@NonNull String component, @NonNull String message) {
        ctx.drop(component, message);
    }

    @Override
    public void derived(@NonNull Encode encode) {
        encode.encode(ctx, out);
    }

    @Override
    public void encodeOnly(@NonNull String what, @NonNull Encode encode) {
        encode.encode(ctx, out);
    }

    @Override
    public <T> T build(@Nullable T c, @NonNull Supplier<T> build) {
        return c;
    }
}
