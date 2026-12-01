package dev.opencollab.paletter.internal.component;

import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;

import org.cloudburstmc.math.vector.Vector3f;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * How one value is one wire leaf, both ways: {@link #write} gives the NBT value, {@link #read} the value back. A leaf that
 * cannot give a value back from what it reads returns null there; the codecs then report the field as not recoverable.
 *
 * @param <V> the API value
 */
public interface Leaf<V> {
    /** @return the NBT value of the leaf, or null if the value has none (the codec reports it) */
    @Nullable Object write(@NonNull V value);

    /** @return the value of an NBT leaf, or null if the leaf does not give one */
    @Nullable V read(@NonNull Object nbt);

    Leaf<Boolean> BOOL = new Leaf<>() {
        @Override
        public Object write(@NonNull Boolean value) {
            return Wire.bool(value);
        }

        @Override
        public Boolean read(@NonNull Object nbt) {
            return nbt instanceof Number n ? n.byteValue() != 0 : null;
        }
    };

    Leaf<String> STRING = new Leaf<>() {
        @Override
        public Object write(@NonNull String value) {
            return value;
        }

        @Override
        public String read(@NonNull Object nbt) {
            return nbt instanceof String s ? s : null;
        }
    };

    Leaf<Vector3f> VEC3 = new Leaf<>() {
        @Override
        public Object write(@NonNull Vector3f v) {
            return Wire.floats(List.of(v.getX(), v.getY(), v.getZ()));
        }

        @Override
        public Vector3f read(@NonNull Object nbt) {
            return nbt instanceof List<?> l && l.size() == 3 && l.stream().allMatch(Float.class::isInstance)
                ? Vector3f.from((Float) l.get(0), (Float) l.get(1), (Float) l.get(2)) : null;
        }
    };

    Leaf<List<String>> STRINGS = list(Wire::strings, String.class);
    Leaf<List<Integer>> INTS = list(Wire::ints, Integer.class);
    Leaf<List<Float>> FLOATS = list(Wire::floats, Float.class);

    /** A list of scalars as a list leaf ({@link Wire#strings}: an empty list has no element type). */
    private static <E> Leaf<List<E>> list(Function<List<E>, Object> write, Class<E> type) {
        return new Leaf<>() {
            @Override
            public Object write(@NonNull List<E> value) {
                return write.apply(value);
            }

            @Override
            public List<E> read(@NonNull Object nbt) {
                return nbt instanceof List<?> l && l.stream().allMatch(type::isInstance) ? l.stream().map(type::cast).toList() : null;
            }
        };
    }

    /** An int as a numeric leaf of the NBT type ({@code byte}, {@code short}, {@code int}, {@code float}). */
    static @NonNull Leaf<Integer> integer(@NonNull String nbt) {
        return number(nbt, Number::intValue);
    }

    /** A float as a numeric leaf of the NBT type. */
    static @NonNull Leaf<Float> decimal(@NonNull String nbt) {
        return number(nbt, Number::floatValue);
    }

    private static <N extends Number> Leaf<N> number(String nbt, Function<Number, N> from) {
        return new Leaf<>() {
            @Override
            public Object write(@NonNull N value) {
                double v = value.doubleValue();
                return switch (nbt) {
                    case "byte" -> Wire.toByte(v);
                    case "short" -> Wire.toShort(v);
                    case "int" -> Wire.toInt(v);
                    case "long" -> (long) v;
                    case "float" -> Wire.toFloat(v);
                    case "double" -> v;
                    default -> throw new IllegalArgumentException("a number as " + nbt);
                };
            }

            @Override
            public N read(@NonNull Object value) {
                return value instanceof Number n ? from.apply(n) : null;
            }
        };
    }

    /**
     * A value through another leaf: an enum of the API as its add-on string ({@code Slot::value}, {@code Slot::of}).
     */
    default <W> @NonNull Leaf<W> map(@NonNull Function<W, V> to, @NonNull Function<V, W> from) {
        Leaf<V> leaf = this;
        return new Leaf<>() {
            @Override
            public Object write(@NonNull W value) {
                return leaf.write(to.apply(value));
            }

            @Override
            public W read(@NonNull Object nbt) {
                V v = leaf.read(nbt);
                return v == null ? null : from.apply(v);
            }
        };
    }

    /**
     * A value table ({@code enum-table} and {@code table} rules of {@code mappings.json}): the leaf of each key. It reads
     * back only where no two keys share a leaf; the generator gives a table that is not one-to-one as a derived leaf.
     *
     * @param key   the key of a value (its add-on string)
     * @param value the value of a key
     */
    static <V> @NonNull Leaf<V> table(@NonNull Function<V, String> key, @NonNull Function<String, V> value, @NonNull Map<String, Object> table) {
        Map<Object, String> back = new HashMap<>();
        table.forEach((k, v) -> back.put(v, k));
        return new Leaf<>() {
            @Override
            public Object write(@NonNull V v) {
                return table.get(key.apply(v));
            }

            @Override
            public V read(@NonNull Object nbt) {
                String k = back.get(nbt);
                return k == null ? null : value.apply(k);
            }
        };
    }
}
