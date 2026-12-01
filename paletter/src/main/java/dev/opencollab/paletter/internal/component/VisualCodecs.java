package dev.opencollab.paletter.internal.component;

import dev.opencollab.paletter.Molang;
import dev.opencollab.paletter.block.component.EmbeddedVisual;
import dev.opencollab.paletter.block.component.Geometry;
import dev.opencollab.paletter.block.component.ItemVisual;
import dev.opencollab.paletter.block.component.MaterialInstances;
import dev.opencollab.paletter.block.component.UvLock;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtMapBuilder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dev.opencollab.paletter.internal.component.ComponentIndex.V26_40;
import static dev.opencollab.paletter.internal.component.ComponentIndex.V26_60;
import static dev.opencollab.paletter.internal.component.Condition.since;

/**
 * The hand codecs of geometry and material instances ({@code minecraft:geometry}, {@code material_instances},
 * {@code embedded_visual}, {@code item_visual}), both ways. {@link Transforms} keeps the Javadoc with the evidence of each
 * shape; this class says what decoding gives back. Not API.
 */
public final class VisualCodecs {
    private VisualCodecs() {
    }

    private static final String DEFAULT_CULLING_LAYER = "minecraft:culling_layer.undefined";
    private static final String DEFAULT_CULLING_SHAPE = "minecraft:empty";
    /** BDS sends {@code n_way_visual_rotation} from 1.26.63.1 on. */
    private static final Condition ROTATION = since(V26_60);
    /** The four flags {@code minecraft:geometry} sends as 0 for the current format. */
    private static final List<String> GEOMETRY_FLAGS = List.of("ignoreGeometryForIsSolid", "isV1Fullblock", "needsLegacyTopRotation",
        "useBlockTypeLightAbsorption");

    // ---- geometry ----------------------------------------------------------------------------------------------------

    /** {@code minecraft:geometry} ({@link Transforms#geometry}). */
    public static void geometry(@NonNull Ops ops, @Nullable Geometry c, Geometry.@NonNull Builder b) {
        String g = "minecraft:geometry.";
        ops.field(g + "identifier", Codec.STRING, c, Geometry::identifier, b::identifier);
        ops.field(g + "bone_visibility", boneVisibility(Geometry.NAME), c, x -> orEmpty(x.boneVisibility()), v -> b.boneVisibility(v.isEmpty() ? null : v));
        ops.field(g + "culling", Codec.STRING, c, x -> x.culling() == null ? "" : x.culling(), v -> b.culling(v.isEmpty() ? null : v));
        ops.field(g + "culling_layer", Codec.STRING, c, Geometry::cullingLayer, b::cullingLayer);
        ops.field(g + "culling_shape", Codec.STRING, c, x -> cullingShape(x.cullingShape()), v -> b.cullingShape(v.isEmpty() ? DEFAULT_CULLING_SHAPE : v));
        GEOMETRY_FLAGS.forEach(flag -> ops.constant(g + flag, (byte) 0));
        ops.field(g + "uv_lock", uvLock(Geometry.NAME), c, x -> x.uvLock() == null ? new UvLock.Flag(false) : x.uvLock(), b::uvLock);
        ops.field(g + "n_way_visual_rotation", ROTATION_CODEC, c,
            x -> x.nWayVisualRotation() == null ? null : new String[] {x.nWayVisualRotation().x(), x.nWayVisualRotation().y(), x.nWayVisualRotation().z()},
            v -> b.nWayVisualRotation(Geometry.NWayVisualRotation.builder().x(v[0]).y(v[1]).z(v[2]).build()), ROTATION);
    }

    /** The geometry of {@code minecraft:embedded_visual} ({@link Transforms#embeddedGeometry}): {@link #geometry} without its flags. */
    public static void embeddedGeometry(@NonNull Ops ops, @Nullable EmbeddedVisual c, EmbeddedVisual.@NonNull Builder b) {
        String g = "minecraft:embedded_visual.geometry.";
        EmbeddedVisual.VisualGeometry geometry = c == null ? null : c.geometry();
        EmbeddedVisual.VisualGeometry.Builder gb = EmbeddedVisual.VisualGeometry.builder();
        int mark = ops.mark();
        ops.field(g + "identifier", Codec.STRING, geometry, EmbeddedVisual.VisualGeometry::identifier, gb::identifier);
        ops.field(g + "bone_visibility", boneVisibility(EmbeddedVisual.NAME), geometry, x -> orEmpty(x.boneVisibility()), gb::boneVisibility);
        ops.field(g + "culling", Codec.STRING, geometry, x -> x.culling() == null ? "" : x.culling(), v -> gb.culling(v.isEmpty() ? null : v));
        ops.field(g + "culling_layer", Codec.STRING, geometry, x -> x.cullingLayer() == null ? DEFAULT_CULLING_LAYER : x.cullingLayer(), gb::cullingLayer);
        ops.field(g + "culling_shape", Codec.STRING, geometry, x -> cullingShape(x.cullingShape()), v -> gb.cullingShape(v.isEmpty() ? null : v));
        ops.field(g + "uv_lock", uvLock(EmbeddedVisual.NAME), geometry, x -> x.uvLock() == null ? new UvLock.Flag(false) : x.uvLock(), gb::uvLock);
        ops.field(g + "n_way_visual_rotation", ROTATION_CODEC, geometry,
            x -> x.nWayVisualRotation() == null ? null : new String[] {x.nWayVisualRotation().x(), x.nWayVisualRotation().y(), x.nWayVisualRotation().z()},
            v -> gb.nWayVisualRotation(EmbeddedVisual.NWayVisualRotation.builder().x(v[0]).y(v[1]).z(v[2]).build()), ROTATION);
        ops.object(mark, gb::build, b::geometry);
    }

    /** {@code item_visual.geometry.bone_visibility} ({@link Transforms#itemVisualBoneVisibility}). */
    public static void itemVisualBoneVisibility(@NonNull Ops ops, ItemVisual.@Nullable VisualGeometry c, ItemVisual.VisualGeometry.@NonNull Builder b) {
        ops.field("minecraft:item_visual.geometryDescription.bone_visibility", boneVisibility(ItemVisual.NAME), c, x -> orEmpty(x.boneVisibility()),
            b::boneVisibility);
    }

    /** {@code item_visual.geometry.uv_lock} ({@link Transforms#itemVisualUvLock}). */
    public static void itemVisualUvLock(@NonNull Ops ops, ItemVisual.@Nullable VisualGeometry c, ItemVisual.VisualGeometry.@NonNull Builder b) {
        ops.field("minecraft:item_visual.geometryDescription.uv_lock", uvLock(ItemVisual.NAME), c, x -> x.uvLock() == null ? new UvLock.Flag(false) : x.uvLock(), b::uvLock);
    }

    private static <V> Map<String, V> orEmpty(@Nullable Map<String, V> map) {
        return map == null ? Map.of() : map;
    }

    /** BDS sends the default culling shape as an empty string. */
    private static String cullingShape(@Nullable String shape) {
        return shape == null || shape.equals(DEFAULT_CULLING_SHAPE) ? "" : shape;
    }

    /** {@code n_way_visual_rotation}: every axis, "" for an axis not set. */
    private static final Codec<String[]> ROTATION_CODEC = Codec.of(
        v -> NbtMap.builder().putString("x", v[0] == null ? "" : v[0]).putString("y", v[1] == null ? "" : v[1]).putString("z", v[2] == null ? "" : v[2]).build(),
        nbt -> nbt instanceof NbtMap m ? new String[] {axis(m, "x"), axis(m, "y"), axis(m, "z")} : null);

    private static @Nullable String axis(NbtMap m, String key) {
        String value = m.getString(key, "");
        return value.isEmpty() ? null : value;
    }

    /**
     * {@code uv_lock} ({@link Transforms#uvLock(UvLock)}): a byte, or the bones in BDS's hash order; decoding gives the flag or
     * the bones in that order. A list past {@link Transforms#MAX_UV_LOCK_BONES} is left out with a report, as unset.
     */
    private static Codec<UvLock> uvLock(String component) {
        return new Codec<>() {
            @Override
            public Object encode(@NonNull UvLock value) {
                throw new IllegalStateException("resolve first");
            }

            @Override
            public UvLock decode(@NonNull Object nbt) {
                throw new IllegalStateException("resolve first");
            }

            @Override
            public @NonNull Codec<UvLock> resolve(@NonNull Ops ops) {
                return Codec.of(v -> Transforms.uvLock(Transforms.uvLock(ops.ctx(), component, v)), nbt -> switch (nbt) {
                    case Number n -> new UvLock.Flag(n.byteValue() != 0);
                    case List<?> l when l.stream().allMatch(String.class::isInstance) -> new UvLock.Bones(l.stream().map(String.class::cast).toList());
                    default -> null;
                });
            }
        };
    }

    /**
     * {@code bone_visibility} as BDS sends it for the geometry of {@code minecraft:geometry}, {@code embedded_visual} and
     * {@code item_visual} alike: per bone a Molang expression, which BDS parses. The map of the API holds text: the
     * expression as the add-on JSON has it, {@code "true"} or {@code "false"} for a JSON boolean. The captures of BDS
     * 1.26.36.1 to 1.26.70.26, with a geometry other than {@code minecraft:geometry.full_block} (BDS refuses an entry
     * for that one, and so does the API; a bone the geometry does not have is taken), show the same in every build:
     * <ul>
     *     <li>A number is sent as the float it is, in six decimals: {@code "1"}, {@code "1.0"}, {@code " 1 "} and
     *     {@code "1."} as {@code "1.000000"}, {@code ".5"} as {@code "0.500000"}, {@code "1e3"} as {@code "1000.000000"},
     *     {@code "16777217"} as {@code "16777216.000000"}, {@code "0.0078125"} as {@code "0.007812"}, {@code "-0"} as
     *     {@code "-0.000000"} ({@link Wire#molangNumber}).</li>
     *     <li>{@code "true"} is {@code "1.000000"} and {@code "false"} is {@code "0.000000"}. That is what BDS sends for
     *     the text in every build and for the JSON boolean from 1.26.63.1 on; the older builds refuse the JSON boolean
     *     ("expected an object"), so there the text is what an add-on can write.</li>
     *     <li>An expression with a query is sent as written ({@code "q.block_state('a:b')"},
     *     {@code "!q.block_state('a:b')"}, {@code "query.block_state('a:b')"}).</li>
     *     <li>Any other expression BDS computes where it can ({@code "1 + 1"} is {@code "2.000000"}: a capture that is
     *     not kept, see {@code mapValues} of {@code fixtures.json}) and sends as written where it cannot ({@code "+1"},
     *     with an error in its log). Paletter does not compute Molang: it sends the text as written, with a warning.</li>
     * </ul>
     * BDS 1.26.36.1 sends each entry as a compound {@code {expression, version}}; 1.26.45.1 and later send the expression as
     * a string. The version of the compound is the {@code molangVersion} BDS sends for every block, for an expression
     * without a version and for a number or a boolean (the captures have those with version 1 only); another expression
     * with a version (the JSON object {@code {expression, version}}, {@link Molang#of(String, int)}) keeps it. BDS logs "Bad expression" for a version
     * below 0 or past the newest Molang version ({@code -1} and 14 to 100 in every captured build, where 13 is the newest)
     * and sends it all the same; so does Paletter, with a warning.
     * <p>
     * Decoding gives a constant as its normalised number ({@code "1.000000"}, which encodes alike), and an expression with the
     * block's version as one without a version.
     */
    private static Codec<Map<String, Molang>> boneVisibility(String component) {
        return new Codec<>() {
            @Override
            public Object encode(@NonNull Map<String, Molang> value) {
                throw new IllegalStateException("resolve first");
            }

            @Override
            public Map<String, Molang> decode(@NonNull Object nbt) {
                throw new IllegalStateException("resolve first");
            }

            @Override
            public @NonNull Codec<Map<String, Molang>> resolve(@NonNull Ops ops) {
                WireContext ctx = ops.ctx();
                boolean compound = ops.holds(Condition.until(V26_40));
                short blockVersion = 0;
                if (compound) {
                    WireNode envelope = new WireNode();
                    BlockWire.envelope(ctx, envelope);
                    blockVersion = (short) envelope.build().getInt("molangVersion");
                }
                short block = blockVersion;
                return Codec.of(bones -> encodeBones(ops, component, bones, compound, block), nbt -> {
                    if (!(nbt instanceof NbtMap map)) {
                        return null;
                    }
                    Map<String, Molang> bones = new LinkedHashMap<>();
                    map.forEach((bone, value) -> {
                        if (value instanceof String s) {
                            bones.put(bone, Molang.of(s));
                        } else if (value instanceof NbtMap m) {
                            short version = m.getShort("version");
                            bones.put(bone, version == block ? Molang.of(m.getString("expression")) : Molang.of(m.getString("expression"), version));
                        }
                    });
                    return bones.size() == map.size() ? bones : null;
                });
            }
        };
    }

    private static NbtMap encodeBones(Ops ops, String component, Map<String, Molang> bones, boolean compound, short blockVersion) {
        WireContext ctx = ops.ctx();
        NbtMapBuilder visibility = NbtMap.builder();
        for (Map.Entry<String, Molang> bone : bones.entrySet()) {
            String value = bone.getValue().expression();
            Integer written = bone.getValue().version();
            if (ops.encoding() && written != null && (written < 0 || written > ComponentIndex.molangVersion(null))) {
                ctx.changed(component, "bone_visibility " + bone.getKey() + ": version " + written + " is outside 0 to "
                    + ComponentIndex.molangVersion(null) + ", for which BDS logs a bad expression; sent as written, as BDS does");
            }
            String constant = value.equals("true") ? "1.000000" : value.equals("false") ? "0.000000" : Wire.molangNumber(value);
            String expression = constant;
            if (expression == null) {
                expression = value;
                if (ops.encoding() && !Transforms.MOLANG_QUERY.matcher(value).find()) {
                    ctx.changed(component, "bone_visibility " + bone.getKey() + ": " + value + " is sent as written; BDS computes an "
                        + "expression without a query where it can, which Paletter does not");
                }
            }
            if (compound) {
                short version = constant != null || written == null ? blockVersion : written.shortValue();
                visibility.putCompound(bone.getKey(), NbtMap.builder().putString("expression", expression).putShort("version", version).build());
            } else {
                visibility.putString(bone.getKey(), expression);
            }
        }
        return visibility.build();
    }

    // ---- material_instances ------------------------------------------------------------------------------------------

    /** {@code minecraft:material_instances} ({@link Transforms#materialInstances}). */
    public static void materialInstances(@NonNull Ops ops, @Nullable MaterialInstances c, MaterialInstances.@NonNull Builder b) {
        ops.field("minecraft:material_instances", MATERIALS, c, x -> x, m -> copy(m, b));
    }

    /** {@code item_visual}'s material instances ({@link Transforms#materialInstancesPacked}). */
    public static void materialInstancesPacked(@NonNull Ops ops, @Nullable ItemVisual c, ItemVisual.@NonNull Builder b) {
        ops.field("minecraft:item_visual.materialInstancesDescription", MATERIALS, c, ItemVisual::materialInstances, b::materialInstances);
    }

    /**
     * {@code embedded_visual}'s material instances ({@link Transforms#materialInstancesInline}): inline per face, flags as
     * bytes, aliases not sent, {@code alpha_masked_tint} sent as 0 (reported when set).
     */
    public static void materialInstancesInline(@NonNull Ops ops, @Nullable EmbeddedVisual c, EmbeddedVisual.@NonNull Builder b) {
        ops.derived((ctx, out) -> faces(c.materialInstances()).forEach((face, instance) -> {
            if (Boolean.TRUE.equals(instance.alphaMaskedTint())) {
                ctx.changed(EmbeddedVisual.NAME, "material instance " + face + " alpha_masked_tint is sent as 0; no capture shows BDS sending it");
            }
        }));
        ops.field("minecraft:embedded_visual.material_instances", INLINE, c, EmbeddedVisual::materialInstances, b::materialInstances);
    }

    private static void copy(MaterialInstances m, MaterialInstances.Builder b) {
        b.all(m.all()).down(m.down()).east(m.east()).north(m.north()).south(m.south()).up(m.up()).west(m.west()).instances(m.instances());
    }

    /** The faces of the fixed names, as {@link #entries} names them. */
    private static final List<String> FACES = List.of("*", "down", "east", "north", "south", "up", "west");

    private static Map<String, MaterialInstances.InstanceOrAlias> entries(MaterialInstances c) {
        Map<String, MaterialInstances.InstanceOrAlias> entries = new LinkedHashMap<>();
        MaterialInstances.InstanceOrAlias[] fixed = {c.all(), c.down(), c.east(), c.north(), c.south(), c.up(), c.west()};
        for (int i = 0; i < FACES.size(); i++) {
            if (fixed[i] != null) {
                entries.put(FACES.get(i), fixed[i]);
            }
        }
        entries.putAll(c.instances());
        return entries;
    }

    private static Map<String, MaterialInstances.Instance> faces(MaterialInstances c) {
        Map<String, MaterialInstances.Instance> faces = new LinkedHashMap<>();
        entries(c).forEach((face, value) -> {
            if (value instanceof MaterialInstances.InstanceOrAlias.Define define) {
                faces.put(face, define.value());
            }
        });
        return faces;
    }

    /** The material instances of the entries, the fixed faces through their builder fields. */
    private static MaterialInstances of(Map<String, MaterialInstances.InstanceOrAlias> entries) {
        MaterialInstances.Builder b = MaterialInstances.builder();
        Map<String, MaterialInstances.InstanceOrAlias> others = new LinkedHashMap<>();
        entries.forEach((face, value) -> {
            switch (face) {
                case "*" -> b.all(value);
                case "down" -> b.down(value);
                case "east" -> b.east(value);
                case "north" -> b.north(value);
                case "south" -> b.south(value);
                case "up" -> b.up(value);
                case "west" -> b.west(value);
                default -> others.put(face, value);
            }
        });
        return b.instances(others).build();
    }

    /** {@code {mappings: {face: {value}}, materials: {face: {..., packed_bools}}}} with the bits of {@link Transforms}. */
    static final Codec<MaterialInstances> MATERIALS = Codec.of(c -> {
        NbtMapBuilder mappings = NbtMap.builder();
        NbtMapBuilder materials = NbtMap.builder();
        entries(c).forEach((face, value) -> {
            switch (value) {
                case MaterialInstances.InstanceOrAlias.Alias alias -> mappings.putCompound(face, NbtMap.builder().putString("value", alias.value()).build());
                case MaterialInstances.InstanceOrAlias.Define define -> {
                    MaterialInstances.Instance instance = define.value();
                    int packed = Transforms.SUPPORTS_TEXTURE_VARIATIONS_BIT
                        | (instance.faceDimming() == null || instance.faceDimming() ? Transforms.FACE_DIMMING_BIT : 0)
                        | (instance.isotropic() ? Transforms.RANDOMIZE_UV_ROTATION_BIT : 0)
                        | (Boolean.TRUE.equals(instance.alphaMaskedTint()) ? Transforms.ALPHA_MASKED_TINT_BIT : 0);
                    materials.putCompound(face, NbtMap.builder()
                        .putFloat("ambient_occlusion", instance.ambientOcclusion() == null ? 1f : instance.ambientOcclusion())
                        .putByte("packed_bools", (byte) packed)
                        .putString("render_method", instance.renderMethod() == null ? "opaque" : instance.renderMethod().value())
                        .putString("texture", instance.texture() == null ? "" : instance.texture())
                        .putString("tint_method", instance.tintMethod() == null ? "none" : instance.tintMethod())
                        .build());
                }
                default -> throw new IllegalArgumentException(value.toString());
            }
        });
        return NbtMap.builder().putCompound("mappings", mappings.build()).putCompound("materials", materials.build()).build();
    }, nbt -> {
        if (!(nbt instanceof NbtMap m)) {
            return null;
        }
        Map<String, MaterialInstances.InstanceOrAlias> entries = new LinkedHashMap<>();
        m.getCompound("mappings").forEach((face, value) -> entries.put(face,
            new MaterialInstances.InstanceOrAlias.Alias(((NbtMap) value).getString("value"))));
        m.getCompound("materials").forEach((face, value) -> {
            NbtMap material = (NbtMap) value;
            int packed = material.getByte("packed_bools");
            entries.put(face, new MaterialInstances.InstanceOrAlias.Define(instance(material,
                (packed & Transforms.FACE_DIMMING_BIT) != 0, (packed & Transforms.RANDOMIZE_UV_ROTATION_BIT) != 0,
                (packed & Transforms.ALPHA_MASKED_TINT_BIT) != 0)));
        });
        return of(entries);
    });

    /** Inline per face, flags as bytes ({@link Transforms#materialInstancesInline}). */
    static final Codec<MaterialInstances> INLINE = Codec.of(c -> {
        NbtMapBuilder faces = NbtMap.builder();
        faces(c).forEach((face, instance) -> faces.putCompound(face, NbtMap.builder()
            .putString("texture", instance.texture() == null ? "" : instance.texture())
            .putString("render_method", instance.renderMethod() == null ? "opaque" : instance.renderMethod().value())
            .putString("tint_method", instance.tintMethod() == null ? "none" : instance.tintMethod())
            .putFloat("ambient_occlusion", instance.ambientOcclusion() == null ? 1f : instance.ambientOcclusion())
            .putByte("face_dimming", Wire.bool(instance.faceDimming() == null || instance.faceDimming()))
            .putByte("isotropic", Wire.bool(instance.isotropic()))
            .putByte("alpha_masked_tint", (byte) 0)
            .build()));
        return faces.build();
    }, nbt -> {
        if (!(nbt instanceof NbtMap m)) {
            return null;
        }
        Map<String, MaterialInstances.InstanceOrAlias> entries = new LinkedHashMap<>();
        m.forEach((face, value) -> {
            NbtMap material = (NbtMap) value;
            entries.put(face, new MaterialInstances.InstanceOrAlias.Define(instance(material, material.getByte("face_dimming") != 0,
                material.getByte("isotropic") != 0, false)));
        });
        return of(entries);
    });

    private static MaterialInstances.Instance instance(NbtMap material, boolean faceDimming, boolean isotropic, boolean alphaMaskedTint) {
        return MaterialInstances.Instance.builder()
            .ambientOcclusion(material.getFloat("ambient_occlusion"))
            .faceDimming(faceDimming)
            .isotropic(isotropic)
            .alphaMaskedTint(alphaMaskedTint ? Boolean.TRUE : null)
            .renderMethod(MaterialInstances.RenderMethod.of(material.getString("render_method")))
            .texture(material.getString("texture"))
            .tintMethod(material.getString("tint_method"))
            .build();
    }
}
