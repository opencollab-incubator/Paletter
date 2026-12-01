package dev.opencollab.paletter.internal.component;

import dev.opencollab.paletter.block.component.PlacementFilter;
import dev.opencollab.paletter.block.component.SelectionBox;
import dev.opencollab.paletter.item.component.BlockPlacer;
import dev.opencollab.paletter.item.component.ColorValue;
import dev.opencollab.paletter.item.component.Dyeable;
import dev.opencollab.paletter.item.component.Food;
import dev.opencollab.paletter.item.component.HoverTextColor;
import dev.opencollab.paletter.item.component.Icon;
import dev.opencollab.paletter.item.component.Shooter;
import dev.opencollab.paletter.item.component.UseAnimation;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtMapBuilder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The small hand codecs: a lookup or a default per field that no rule inferred from the captures explains, both ways.
 * {@link Transforms} keeps the Javadoc with the evidence of each; this class says what decoding gives back. Not API.
 */
public final class LookupCodecs {
    private LookupCodecs() {
    }

    /**
     * {@code minecraft:use_animation} ({@link Transforms#useAnimationId}): the name, and its number in {@code item_properties},
     * which the name gives back.
     */
    public static void useAnimationId(@NonNull Ops ops, @Nullable UseAnimation c, UseAnimation.@NonNull Builder b) {
        ops.field("minecraft:use_animation.value", Codec.STRING, c, x -> java.util.Objects.toString(x.value(), "none"),
            v -> b.value(UseAnimation.Value.of(v)));
        ops.field("item_properties.use_animation", Codec.<String>of(v -> Transforms.USE_ANIMATIONS.getOrDefault(v, 0), n -> null), c,
            x -> java.util.Objects.toString(x.value(), "none"));
    }

    /** {@code minecraft:hover_text_color} ({@link Transforms#formattingCode}): the name, and its code, which the name gives back. */
    public static void formattingCode(@NonNull Ops ops, @Nullable HoverTextColor c, HoverTextColor.@NonNull Builder b) {
        ops.field("minecraft:hover_text_color.value", Codec.STRING, c, x -> x.value() == null ? "" : x.value(), v -> b.value(v.isEmpty() ? null : v));
        ops.field("item_properties.hover_text_color", FORMATTING_CODE, c, HoverTextColor::value);
    }

    /** A color's formatting code ({@code §} and its character); a color without one has no leaf. Encode only. */
    private static final Codec<String> FORMATTING_CODE = Codec.of(value -> {
        Character code = Transforms.FORMATTING.get(value.toLowerCase(java.util.Locale.ROOT));
        return code == null ? null : "§" + code;
    }, n -> null);

    /** {@code minecraft:icon} ({@link Transforms#iconTextures}): decoding gives the textures map, the string form included as {@code default}. */
    public static void iconTextures(@NonNull Ops ops, @Nullable Icon c, Icon.@NonNull Builder b) {
        ops.field("item_properties.minecraft:icon.textures", TEXTURES, c, x -> {
            Map<String, String> textures = new LinkedHashMap<>(x.textures() == null ? Map.of() : x.textures());
            if (x.texture() != null) {
                textures.put("default", x.texture());
            }
            return textures;
        }, b::textures);
    }

    private static final Codec<Map<String, String>> TEXTURES = Codec.of(textures -> {
        NbtMapBuilder map = NbtMap.builder();
        textures.forEach(map::putString);
        return map.build();
    }, nbt -> {
        if (!(nbt instanceof NbtMap map) || !map.values().stream().allMatch(String.class::isInstance)) {
            return null;
        }
        Map<String, String> textures = new LinkedHashMap<>();
        map.forEach((k, v) -> textures.put(k, (String) v));
        return textures;
    });

    /**
     * {@code minecraft:dyeable} default_color ({@link Transforms#rgbColor}): three channels; decoding gives the channels (a hex
     * color encodes as the same channels). A form BDS rejects is left out with a report.
     */
    public static void rgbColor(@NonNull Ops ops, @Nullable Dyeable c, Dyeable.@NonNull Builder b) {
        ops.field("minecraft:dyeable.default_color", Codec.INTS, c, x -> channels(ops.ctx(), x.defaultColor()), v -> b.defaultColor(new ColorValue.Channels(v)));
    }

    private static @Nullable List<Integer> channels(WireContext ctx, @Nullable ColorValue color) {
        return switch (color) {
            case null -> List.of(255, 255, 255);
            case ColorValue.Hex hex -> {
                String digits = hex.value().startsWith("#") ? hex.value().substring(1) : hex.value();
                if (!digits.matches("[0-9a-fA-F]{6}")) {
                    ctx.drop(Dyeable.NAME, "default_color " + hex.value() + " is not a hex color of 6 digits");
                    yield null;
                }
                int value = Integer.parseInt(digits, 16);
                yield List.of((value >> 16) & 0xff, (value >> 8) & 0xff, value & 0xff);
            }
            case ColorValue.Channels channels -> {
                if (channels.value().size() != 3) {
                    ctx.drop(Dyeable.NAME, "default_color " + channels.value() + " does not have exactly 3 channels");
                    yield null;
                }
                yield channels.value().stream().map(v -> Math.max(0, Math.min(255, v))).toList();
            }
            default -> throw new IllegalArgumentException(color.toString());
        };
    }

    /** {@code food.using_converts_to} ({@link Transforms#usingConvertsTo}): {@code {name}}, or {@code {}} for none. */
    public static void usingConvertsTo(@NonNull Ops ops, @Nullable Food c, Food.@NonNull Builder b) {
        ops.field("minecraft:food.using_converts_to", NAME_OR_EMPTY, c, x -> x.usingConvertsTo() == null ? "" : x.usingConvertsTo(),
            v -> b.usingConvertsTo(v.isEmpty() ? null : v));
    }

    /** {@code {name}}, or {@code {}} for an empty name. */
    private static final Codec<String> NAME_OR_EMPTY = Codec.of(
        name -> name.isEmpty() ? NbtMap.EMPTY : NbtMap.builder().putString("name", name).build(),
        nbt -> nbt instanceof NbtMap m ? m.getString("name", "") : null);

    /**
     * {@code shooter.ammunition[].item} ({@link Transforms#ammunitionItemDescriptor}): {@code {name}} for an item the registry
     * knows; {@code {}} for any other, which does not decode (the item is gone).
     */
    public static void ammunitionItemDescriptor(@NonNull Ops ops, Shooter.@Nullable Ammunition c, Shooter.Ammunition.@NonNull Builder b) {
        ops.field("item", NAME_OR_EMPTY, c, x -> {
            if (!ops.ctx().registry().itemExists(x.item())) {
                ops.ctx().drop(Shooter.NAME, "ammunition[].item " + x.item() + " is not an item");
                return "";
            }
            return Wire.namespaced(x.item());
        }, v -> {
            if (!v.isEmpty()) {
                b.item(v);
            }
        });
    }

    /**
     * {@code block_placer.block} ({@link Transforms#blockName}): the name; "" for a vanilla block this version lacks, which
     * does not decode.
     */
    public static void blockName(@NonNull Ops ops, @Nullable BlockPlacer c, BlockPlacer.@NonNull Builder b) {
        ops.field("minecraft:block_placer.block", Codec.STRING, c, x -> {
            String block = x.block();
            boolean vanilla = block.indexOf(':') < 0 || block.startsWith("minecraft:");
            if (vanilla && ops.ctx().registry().blockStates(block) == null) {
                ops.ctx().changed(BlockPlacer.NAME, "block " + block + " is not a block of this version; sent as an empty name, like BDS");
                return "";
            }
            return vanilla ? Wire.namespaced(block) : block;
        }, v -> {
            if (!v.isEmpty()) {
                b.block(v);
            }
        });
    }

    /**
     * {@code block_placer.replace_block_item} ({@link Transforms#replaceBlockItem}): true only for the block of the item's own
     * identifier; decoding gives what was sent.
     */
    public static void replaceBlockItem(@NonNull Ops ops, @Nullable BlockPlacer c, BlockPlacer.@NonNull Builder b) {
        ops.field("minecraft:block_placer.replaceBlockItem", Codec.BOOL, c, x -> {
            boolean ownBlock = x.block() != null && Wire.namespaced(x.block()).equals(ops.ctx().subject());
            if (x.replaceBlockItem() && !ownBlock) {
                ops.ctx().changed(BlockPlacer.NAME, "replace_block_item needs the block to have the item's identifier, not " + x.block()
                    + "; sent as false, like BDS");
            }
            return x.replaceBlockItem() && ownBlock;
        }, b::replaceBlockItem);
    }

    /**
     * {@code minecraft:selection_box} ({@link Transforms#selectionBox}): enabled, origin and size, always; decoding gives the
     * false form for enabled 0 (it sends the full cube), else the box.
     */
    public static void selectionBox(@NonNull Ops ops, @Nullable SelectionBox c, SelectionBox.@NonNull Builder b) {
        Boolean[] enabled = {null};
        ops.field("minecraft:selection_box.enabled", Codec.BOOL, c, x -> x.enabled() == null || x.enabled(), v -> enabled[0] = v);
        Vector3f[] box = {null, null};
        ops.field("minecraft:selection_box.origin", Codec.VEC3, c, x -> x.origin() == null ? Vector3f.from(-8, 0, -8) : x.origin(), v -> box[0] = v);
        ops.field("minecraft:selection_box.size", Codec.VEC3, c, x -> x.size() == null ? Vector3f.from(16, 16, 16) : x.size(), v -> box[1] = v);
        if (ops.decoding()) {
            if (Boolean.FALSE.equals(enabled[0])) {
                b.enabled(false);
            } else if (box[0] != null && box[1] != null) {
                b.origin(box[0]).size(box[1]);
            }
        }
    }

    /**
     * Placement filter states ({@link Transforms#blockDescriptorStates}): {@code [{state, type, value}]}, type 1 a string and 2
     * an int; decoding gives a boolean back as its int (1 or 0), which encodes alike.
     */
    public static void blockDescriptorStates(@NonNull Ops ops, PlacementFilter.@Nullable BlockFilter c, PlacementFilter.BlockFilter.@NonNull Builder b) {
        Map<String, Object> states = new LinkedHashMap<>();
        if (ops.decoding() || !c.states().isEmpty()) {
            ops.list("states", c, x -> x.states().entrySet().stream().toList(), entries -> b.states(states), (e, entry) -> {
                String[] state = {null};
                Object[] value = {null};
                e.field("state", Codec.STRING, entry, Map.Entry::getKey, v -> state[0] = v);
                e.field("type", Codec.INT, entry, x -> x.getValue() instanceof String ? 1 : 2, v -> { });
                e.field("value", STATE_VALUE, entry, Map.Entry::getValue, v -> value[0] = v);
                if (e.decoding() && state[0] != null && value[0] != null) {
                    states.put(state[0], value[0]);
                }
                return e.build(entry, () -> Map.entry(state[0], value[0]));
            });
        }
    }

    /** A state value: a string as itself, an int as itself, a boolean as 1 or 0. */
    private static final Codec<Object> STATE_VALUE = Codec.of(
        v -> v instanceof String s ? s : v instanceof Boolean flag ? (flag ? 1 : 0) : v,
        nbt -> nbt instanceof String || nbt instanceof Integer ? nbt : null);
}
