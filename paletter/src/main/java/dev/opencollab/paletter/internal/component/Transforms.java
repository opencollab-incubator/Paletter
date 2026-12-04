package dev.opencollab.paletter.internal.component;

import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtMapBuilder;
import dev.opencollab.paletter.Molang;
import dev.opencollab.paletter.block.CustomBlock;
import dev.opencollab.paletter.block.component.BlockComponent;
import dev.opencollab.paletter.block.component.CollisionBox;
import dev.opencollab.paletter.block.component.DestructibleByMining;
import dev.opencollab.paletter.block.component.EmbeddedVisual;
import dev.opencollab.paletter.block.component.Geometry;
import dev.opencollab.paletter.block.component.ItemVisual;
import dev.opencollab.paletter.block.component.MaterialInstances;
import dev.opencollab.paletter.block.component.PlacementFilter;
import dev.opencollab.paletter.block.component.SelectionBox;
import dev.opencollab.paletter.block.component.UvLock;
import dev.opencollab.paletter.item.component.BlockPlacer;
import dev.opencollab.paletter.item.component.ColorValue;
import dev.opencollab.paletter.item.component.Dyeable;
import dev.opencollab.paletter.item.component.Food;
import dev.opencollab.paletter.item.component.HoverTextColor;
import dev.opencollab.paletter.item.component.Icon;
import dev.opencollab.paletter.item.component.ItemsOrTags;
import dev.opencollab.paletter.item.component.RepairAmount;
import dev.opencollab.paletter.item.component.Repairable;
import dev.opencollab.paletter.item.component.Shooter;
import dev.opencollab.paletter.item.component.UseAnimation;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The hand transforms: the fields no rule inferred from the BDS captures explains. The code generator's table
 * ({@code HandTransforms} in the tools) names the field each method encodes; the generated encoders call
 * {@code Transforms.name(ctx, node, owner)} with the node the owner writes to and the record that holds the field (the
 * component itself for a whole component transform), so a name the table gives and this class lacks does not compile.
 * Overloads per owner type.
 * <p>
 * Each method's Javadoc says why no inferred rule explains its field and what evidence its output rests on. Where BDS
 * builds differ, the method compares {@link WireContext#protocol()} with the generated {@link ComponentIndex} constant
 * of the first capture that shows the newer shape.
 */
public final class Transforms {
    // The bits of a material instance's packed_bools, in the order of Mojang's BlockMaterialInstancePackedBools
    // (names from LeviLamina's headers; BDS 1.26.63.1 reads and writes the low five bits).

    /** {@code mFaceDimming}: JSON {@code face_dimming}, set by default. */
    static final int FACE_DIMMING_BIT = 1;
    /** {@code mRandomizeUVRotation}: JSON {@code isotropic}. */
    static final int RANDOMIZE_UV_ROTATION_BIT = 1 << 1;
    /**
     * {@code mSupportsTextureVariations}. BDS sets it on every material instance of a block whose JSON
     * {@code format_version} is 1.21.110 or newer, and clears it below. The BDS 1.26.63.1 binary does this in
     * {@code handleVersionBasedInitialization} of {@code BlockMaterialInstancesDescription}, {@code BlockItemVisualDescription}
     * and {@code BlockEmbeddedVisualDescription}, by comparing the format version with a static 1.21.110. The captures of
     * BDS 1.26.36.1 to 1.26.63.1 agree, and there the bit does not depend on the texture, the render method or the face.
     * Paletter models current-format blocks, so it is always set.
     */
    static final int SUPPORTS_TEXTURE_VARIATIONS_BIT = 1 << 2;
    /** {@code mAlphaMaskedTint}: JSON {@code alpha_masked_tint}. */
    static final int ALPHA_MASKED_TINT_BIT = 1 << 3;
    /** {@code mDithering}: BDS never sends it (it rejects or ignores JSON {@code dithering}), so Paletter does not either. */
    static final int DITHERING_BIT = 1 << 4;

    private static final String DEFAULT_CULLING_LAYER = "minecraft:culling_layer.undefined";
    /** The documented default of {@code culling_shape}; BDS sends an empty string when it is omitted. */
    private static final String DEFAULT_CULLING_SHAPE = "minecraft:empty";

    private Transforms() {
    }

    // ---- collision_box ---------------------------------------------------------------------------------------------

    /** The experiment toggle under which BDS takes {@code collision_box} in its 1.26.70 form ({@link #collisionBox}). */
    public static final String VOXEL_SHAPES = "voxel_shapes";
    /** The experiment toggle without which BDS 1.26.63.1 rejects boxes of {@code min} and {@code max} ({@link #collisionBox}). */
    public static final String UPCOMING_CREATOR_FEATURES = "upcoming_creator_features";
    /** The {@code origin} of a box of {@code origin} and {@code size} when it is not set: BDS's schema default, which every captured build sends. */
    public static final Vector3f BOX_ORIGIN = Vector3f.from(-8, 0, -8);
    /** The {@code size} of a box of {@code origin} and {@code size} when it is not set: BDS's schema default, which every captured build sends. */
    public static final Vector3f BOX_SIZE = Vector3f.from(16, 16, 16);
    /**
     * The {@code min} of a box of {@code min} and {@code max} when it is not set: BDS 1.26.63.1 (with
     * {@link #UPCOMING_CREATOR_FEATURES}) and 1.26.70.26 send (0, 0, 0) then.
     */
    public static final Vector3f BOX_MIN = Vector3f.ZERO;
    /**
     * The {@code max} of a box of {@code min} and {@code max} when it is not set: BDS 1.26.63.1 (with
     * {@link #UPCOMING_CREATOR_FEATURES}) and 1.26.70.26 send (16, 16, 16) then.
     */
    public static final Vector3f BOX_MAX = Vector3f.from(16, 16, 16);
    /**
     * The highest {@code min} and {@code max} per axis, x, y and z; the lowest is 0 on every axis. BDS 1.26.63.1 and 1.26.70.26
     * take (16, 24, 16) and reject 17, 25 and 17 on one axis, and -1 on each, for both ("Expected [x, y, z]"; {@code spec} and
     * {@code spec-experiments/upcoming_creator_features}); their schema says the same ("The area covered by all boxes must
     * be within Vec3(0,0,0) to Vec3(16,24,16)").
     */
    static final Vector3f BOX_LIMIT = Vector3f.from(16, 24, 16);
    /**
     * The voxel shape names BDS 1.26.70.26 takes, as its content log states it for a name it rejects
     * ({@code data/bds/1.26.70.26/spec}: "expected string to match the ... regex").
     */
    private static final Pattern VOXEL_SHAPE_NAME = Pattern.compile("^(?:minecraft:empty|minecraft:unit_cube|(?!minecraft:)[a-z0-9].*[a-z0-9])$");

    /**
     * The experiment toggles the output of the hand transforms depends on in a version, besides the experiment overlays of
     * {@link ComponentIndex}: a palette that requests one enables it, though no vanilla content needs it.
     *
     * @param protocol the protocol of the version
     * @return the toggles
     */
    public static @NonNull Set<String> toggles(int protocol) {
        if (protocol >= ComponentIndex.V26_70) {
            return Set.of(VOXEL_SHAPES);
        }
        return protocol >= ComponentIndex.V26_60 ? Set.of(UPCOMING_CREATOR_FEATURES) : Set.of();
    }

    /**
     * {@code minecraft:collision_box}, every form: no inferred rule fits, as each box leaf depends on two fields of a box (and
     * BDS orders min and max per axis), and the forms follow experiments rather than values.
     * <ul>
     *   <li>Boolean: {@code enabled}, no boxes.</li>
     *   <li>Boxes of {@code origin} and {@code size}: y is {@code origin.y} to {@code origin.y + size.y}, z {@code 8 + origin.z}
     *   to that plus {@code size.z}. x runs like z in the captures of BDS 1.26.36.1 to 1.26.52.3; from 1.26.63.1 BDS mirrors
     *   it: {@code minX = 8 - origin.x - size.x}, {@code maxX = 8 - origin.x}. Unset, origin is {@link #BOX_ORIGIN} and size
     *   {@link #BOX_SIZE}. An empty list is {@code enabled} 1 without boxes (every captured build takes it).</li>
     *   <li>Boxes of {@code min} and {@code max}: BDS sends them on the same leaves, the lower of the two per axis as the
     *   minimum, with the defaults {@link #BOX_MIN} and {@link #BOX_MAX}, each inside 0 to {@link #BOX_LIMIT} (a palette leaves
     *   the component out past it). BDS 1.26.36.1 to 1.26.52.3 have no such keys at any format; 1.26.63.1 takes them at format
     *   1.26.60 only with {@link #UPCOMING_CREATOR_FEATURES} ("Upcoming Creator Features experiment is required to use
     *   "min"/"max""; {@code data/bds/1.26.63.1/spec-experiments/upcoming_creator_features}); 1.26.70.26 at format 1.26.70
     *   without experiments. A palette without them leaves the component out. One box has one of the two forms (BDS
     *   1.26.63.1: "origin"/"size" cannot be combined with "min"/"max"; the generated Entry checks it); boxes of both forms in
     *   one list are each written as the leaves they are.</li>
     *   <li>A voxel shape name (format 1.26.70): {@code shape} is the name, no boxes, {@code enabled} 1. BDS 1.26.70.26 rejects it
     *   without the experiment ("Voxel Shapes experiment is required to use voxel shape identifiers"), and a name its regex
     *   does not match ({@link #VOXEL_SHAPE_NAME}); the component is left out then.</li>
     * </ul>
     * From 1.26.70 BDS also sends {@code shape} ("" without a name) and {@code useVoxelShapes}: 0 without the experiment; with
     * it, 1 for every value written in the 1.26.70 form ({@code data/bds/1.26.70.26/spec-experiments/voxel_shapes}), and 0 for
     * the older form of the add-on's own format. A palette that enables {@code voxel_shapes} gets the 1.26.70 form for every
     * value the form can write: a box of origin and size is the same leaves there, as the capture of both forms shows. An
     * empty list it cannot (BDS 1.26.70.26: "Expected collision box to not be empty"), so that one keeps the older form, as
     * BDS sends it with the experiment.
     */
    public static void collisionBox(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull CollisionBox c) {
        boolean newer = ctx.protocol() >= ComponentIndex.V26_70;
        boolean voxelShapes = newer && ctx.experiment(VOXEL_SHAPES);
        if (c.shape() != null) {
            if (!voxelShapes) {
                ctx.drop(CollisionBox.NAME, "shape " + c.shape() + " needs the experiment " + VOXEL_SHAPES + " and Bedrock 26.70 (BDS rejects a voxel shape name without them)");
                return;
            }
            if (!VOXEL_SHAPE_NAME.matcher(c.shape()).matches()) {
                ctx.drop(CollisionBox.NAME, "shape " + c.shape() + " is no voxel shape name BDS takes (" + VOXEL_SHAPE_NAME.pattern() + ")");
                return;
            }
            out.put("minecraft:collision_box.boxes", Wire.EMPTY_LIST);
            out.put("minecraft:collision_box.enabled", (byte) 1);
            out.put("minecraft:collision_box.shape", c.shape());
            out.put("minecraft:collision_box.useVoxelShapes", (byte) 1);
            return;
        }
        List<CollisionBox.Entry> corners = c.boxes().stream().filter(box -> box.min() != null || box.max() != null).toList();
        if (!corners.isEmpty()) {
            if (ctx.protocol() < ComponentIndex.V26_60) {
                ctx.drop(CollisionBox.NAME, "boxes of min and max need Bedrock 26.60 (give origin and size)");
                return;
            }
            if (!newer && !ctx.experiment(UPCOMING_CREATOR_FEATURES)) {
                ctx.drop(CollisionBox.NAME, "boxes of min and max need the experiment " + UPCOMING_CREATOR_FEATURES + " in Bedrock 26.60 (BDS rejects them without it)");
                return;
            }
            for (CollisionBox.Entry box : corners) {
                for (Vector3f corner : new Vector3f[] {box.min(), box.max()}) {
                    if (corner != null && !insideBoxLimit(corner)) {
                        ctx.drop(CollisionBox.NAME, "box corner " + corner + " is outside (0, 0, 0) to " + BOX_LIMIT + " (BDS rejects it)");
                        return;
                    }
                }
            }
        }
        if (c.enabled() != null) {
            out.put("minecraft:collision_box.boxes", Wire.EMPTY_LIST);
            out.put("minecraft:collision_box.enabled", Wire.bool(c.enabled()));
        } else {
            boolean mirrorX = ctx.protocol() >= ComponentIndex.V26_60;
            out.put("minecraft:collision_box.enabled", (byte) 1);
            out.list("minecraft:collision_box.boxes");
            for (CollisionBox.Entry box : c.boxes()) {
                WireNode b = out.element("minecraft:collision_box.boxes");
                float x1, x2, y1, y2, z1, z2;
                if (box.min() != null || box.max() != null) {
                    Vector3f min = box.min() == null ? BOX_MIN : box.min();
                    Vector3f max = box.max() == null ? BOX_MAX : box.max();
                    x1 = min.getX();
                    x2 = max.getX();
                    y1 = min.getY();
                    y2 = max.getY();
                    z1 = min.getZ();
                    z2 = max.getZ();
                } else {
                    Vector3f origin = box.origin() == null ? BOX_ORIGIN : box.origin();
                    Vector3f size = box.size() == null ? BOX_SIZE : box.size();
                    x1 = mirrorX ? 8f - origin.getX() - size.getX() : 8f + origin.getX();
                    x2 = x1 + size.getX();
                    y1 = origin.getY();
                    y2 = origin.getY() + size.getY();
                    z1 = 8f + origin.getZ();
                    z2 = z1 + size.getZ();
                }
                b.put("minX", Math.min(x1, x2)).put("maxX", Math.max(x1, x2));
                b.put("minY", Math.min(y1, y2)).put("maxY", Math.max(y1, y2));
                b.put("minZ", Math.min(z1, z2)).put("maxZ", Math.max(z1, z2));
            }
        }
        if (newer) {
            boolean emptyList = c.enabled() == null && c.boxes().isEmpty();
            out.put("minecraft:collision_box.shape", "");
            out.put("minecraft:collision_box.useVoxelShapes", (byte) (voxelShapes && !emptyList ? 1 : 0));
        }
    }

    /** Whether a {@code min} or {@code max} is inside 0 to {@link #BOX_LIMIT} on every axis. */
    private static boolean insideBoxLimit(@NonNull Vector3f corner) {
        return corner.getX() >= 0 && corner.getY() >= 0 && corner.getZ() >= 0
            && corner.getX() <= BOX_LIMIT.getX() && corner.getY() <= BOX_LIMIT.getY() && corner.getZ() <= BOX_LIMIT.getZ();
    }

    // ---- geometry ----------------------------------------------------------------------------------------------------

    /**
     * {@code minecraft:geometry}, in the shape every BDS 1.26.63.1 capture shows: the description fields plus four flags
     * BDS always sends as 0 ({@code ignoreGeometryForIsSolid}, {@code isV1Fullblock}, {@code needsLegacyTopRotation},
     * {@code useBlockTypeLightAbsorption}), unset fields as BDS sends them ({@code culling} "", {@code culling_layer}
     * undefined). Bone visibility is {@link #boneVisibility}.
     * <p>
     * BDS sends {@code n_way_visual_rotation} from 1.26.63.1 on, every axis, "" for an axis not set. The captures of
     * BDS 1.26.36.1 to 1.26.52.3 rejected the base of the component, so their shape is this one without it.
     */
    public static void geometry(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull Geometry c) {
        NbtMapBuilder geometry = geometry(c.identifier(), boneVisibility(ctx, Geometry.NAME, c.boneVisibility()), c.culling(), c.cullingLayer(),
            c.cullingShape(), uvLock(ctx, Geometry.NAME, c.uvLock())).toBuilder();
        Geometry.NWayVisualRotation rotation = c.nWayVisualRotation();
        if (rotation != null && ctx.protocol() >= ComponentIndex.V26_60) {
            geometry.putCompound("n_way_visual_rotation", rotation(rotation.x(), rotation.y(), rotation.z()));
        }
        out.put("minecraft:geometry", geometry.build());
    }

    /**
     * The geometry of {@code minecraft:embedded_visual}: the shape of {@link #geometry} without its four flags, inline,
     * with {@code n_way_visual_rotation} from BDS 1.26.63.1 on, the {@code uv_lock} of {@link #uvLock(UvLock)} and the
     * bone visibility of {@link #boneVisibility}. The captures of BDS 1.26.36.1 to 1.26.70.26 bear it out.
     */
    public static void embeddedGeometry(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull EmbeddedVisual c) {
        EmbeddedVisual.VisualGeometry g = c.geometry();
        NbtMapBuilder geometry = geometry(g.identifier(), boneVisibility(ctx, EmbeddedVisual.NAME, g.boneVisibility()), g.culling(),
            g.cullingLayer(), g.cullingShape(), uvLock(ctx, EmbeddedVisual.NAME, g.uvLock())).toBuilder();
        for (String flag : List.of("ignoreGeometryForIsSolid", "isV1Fullblock", "needsLegacyTopRotation", "useBlockTypeLightAbsorption")) {
            geometry.remove(flag);
        }
        EmbeddedVisual.NWayVisualRotation rotation = g.nWayVisualRotation();
        if (rotation != null && ctx.protocol() >= ComponentIndex.V26_60) {
            geometry.putCompound("n_way_visual_rotation", rotation(rotation.x(), rotation.y(), rotation.z()));
        }
        out.put("minecraft:embedded_visual.geometry", geometry.build());
    }

    /**
     * {@code item_visual.geometry.bone_visibility}: the {@link #boneVisibility} every geometry sends, which no rule over the
     * JSON value fits (BDS parses the expression); the other geometry fields of {@code item_visual} have inferred rules.
     */
    public static void itemVisualBoneVisibility(@NonNull WireContext ctx, @NonNull WireNode out, ItemVisual.@NonNull VisualGeometry c) {
        out.put("minecraft:item_visual.geometryDescription.bone_visibility", boneVisibility(ctx, ItemVisual.NAME, c.boneVisibility()));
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
     */
    private static @NonNull NbtMap boneVisibility(@NonNull WireContext ctx, @NonNull String component, @Nullable Map<String, Molang> bones) {
        NbtMapBuilder visibility = NbtMap.builder();
        if (bones == null || bones.isEmpty()) {
            return visibility.build();
        }
        boolean compound = ctx.protocol() < ComponentIndex.V26_40;
        short blockVersion = 0;
        if (compound) {
            WireNode envelope = new WireNode();
            BlockWire.envelope(ctx, envelope);
            blockVersion = (short) envelope.build().getInt("molangVersion");
        }
        for (Map.Entry<String, Molang> bone : bones.entrySet()) {
            String value = bone.getValue().expression();
            Integer written = bone.getValue().version();
            if (written != null && (written < 0 || written > ComponentIndex.molangVersion(null))) {
                ctx.changed(component, "bone_visibility " + bone.getKey() + ": version " + written + " is outside 0 to "
                    + ComponentIndex.molangVersion(null) + ", for which BDS logs a bad expression; sent as written, as BDS does");
            }
            String constant = value.equals("true") ? "1.000000" : value.equals("false") ? "0.000000" : Wire.molangNumber(value);
            String expression = constant;
            if (expression == null) {
                expression = value;
                if (!MOLANG_QUERY.matcher(value).find()) {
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

    /** A query in a Molang expression: BDS sends an expression that has one as written. */
    private static final Pattern MOLANG_QUERY = Pattern.compile("(?<![A-Za-z0-9_.])(q|query)\\.[a-z_]");

    /** {@code n_way_visual_rotation}: every axis, an empty string for an axis that is not set. */
    private static NbtMap rotation(@Nullable String x, @Nullable String y, @Nullable String z) {
        return NbtMap.builder()
            .putString("x", x == null ? "" : x)
            .putString("y", y == null ? "" : y)
            .putString("z", z == null ? "" : z)
            .build();
    }

    static @NonNull NbtMap geometry(String identifier, @NonNull NbtMap boneVisibility, @Nullable String culling,
                                    @Nullable String cullingLayer, @Nullable String cullingShape, @Nullable UvLock uvLock) {
        NbtMapBuilder geometry = NbtMap.builder()
            .putCompound("bone_visibility", boneVisibility)
            .putString("culling", culling == null ? "" : culling)
            .putString("culling_layer", cullingLayer == null ? DEFAULT_CULLING_LAYER : cullingLayer)
            .putString("culling_shape", cullingShape == null || cullingShape.equals(DEFAULT_CULLING_SHAPE) ? "" : cullingShape)
            .putString("identifier", identifier)
            // 1 for ignoreGeometryForIsSolid below format_version 1.21.90 and for isV1Fullblock of the full block geometry up to
            // 1.21.120 (the format sweep of BDS 1.26.63.1); 0 for the current format Paletter writes
            .putByte("ignoreGeometryForIsSolid", (byte) 0)
            .putByte("isV1Fullblock", (byte) 0)
            .putByte("needsLegacyTopRotation", (byte) 0)
            .putByte("useBlockTypeLightAbsorption", (byte) 0);
        geometry.put("uv_lock", uvLock(uvLock));
        return geometry.build();
    }

    /**
     * {@code geometry.uv_lock} of {@code minecraft:item_visual}: the value {@code minecraft:geometry} sends for its
     * {@code uv_lock}. The bones are sent in the order of {@link Wire#byNameHash}, which depends on the hash of each name: a
     * rule fitted to the captured names would only order those. The captures of BDS 1.26.36.1 to 1.26.70.26 send
     * {@code true} as 1, a list as its bones, and take both for the full block geometry too.
     */
    public static void itemVisualUvLock(@NonNull WireContext ctx, @NonNull WireNode out, ItemVisual.@NonNull VisualGeometry g) {
        out.put("minecraft:item_visual.geometryDescription.uv_lock", uvLock(uvLock(ctx, ItemVisual.NAME, g.uvLock())));
    }

    /**
     * {@code uv_lock} as BDS sends it for every geometry ({@code minecraft:geometry} and the geometry of {@code item_visual}
     * and {@code embedded_visual}, BDS 1.26.36.1 to 1.26.70.26): a byte for the boolean form, 0 when it is not set; for the
     * list form the bones as strings in {@link Wire#byNameHash BDS's order}, an empty list without element type.
     */
    /**
     * The most {@code uv_lock} bones of a geometry: the BDS of Bedrock 26.60 rejects the whole block above it, counting
     * duplicates. Only that build was tried, so the limit is a palette's, not the component's: a palette leaves a longer list
     * out ({@code uv_lock} unset) with a report warning, instead of the block refusing to build.
     */
    static final int MAX_UV_LOCK_BONES = 64;

    /** The {@code uv_lock} a palette sends: a bone list longer than {@link #MAX_UV_LOCK_BONES} is left out and reported. */
    static @Nullable UvLock uvLock(@NonNull WireContext ctx, @NonNull String component, @Nullable UvLock uvLock) {
        if (uvLock instanceof UvLock.Bones bones && bones.value().size() > MAX_UV_LOCK_BONES) {
            ctx.drop(component, "uv_lock lists " + bones.value().size() + " bones, more than the " + MAX_UV_LOCK_BONES
                + " BDS 26.60 allows (it rejects the block)");
            return null;
        }
        return uvLock;
    }

    static @NonNull Object uvLock(@Nullable UvLock uvLock) {
        return switch (uvLock) {
            case null -> Wire.bool(false);
            case UvLock.Flag flag -> Wire.bool(flag.value());
            case UvLock.Bones bones -> Wire.strings(Wire.byNameHash(bones.value()));
            default -> throw new IllegalArgumentException(uvLock.toString());
        };
    }

    // ---- material_instances ----------------------------------------------------------------------------------------

    /**
     * {@code minecraft:material_instances}: face aliases to {@code mappings}, faces to {@code materials}, face dimming,
     * isotropic and alpha_masked_tint packed into {@code packed_bools} (bits 0, 1 and 3; bit 2,
     * {@link #SUPPORTS_TEXTURE_VARIATIONS_BIT}, always set), defaults as BDS sends them. The flags share one byte, so each
     * field's value table only fits with the others at their default, and the faces and aliases of one JSON object split
     * into two compounds: the rules inferred per field describe neither.
     */
    public static void materialInstances(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull MaterialInstances c) {
        out.put("minecraft:material_instances", materials(c));
    }

    /**
     * {@code minecraft:item_visual}'s material instances, sent as {@code materialInstancesDescription} in the
     * {@code minecraft:material_instances} shape (see {@link #materialInstances}).
     */
    public static void materialInstancesPacked(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull ItemVisual c) {
        out.put("minecraft:item_visual.materialInstancesDescription", materials(c.materialInstances()));
    }

    /**
     * {@code minecraft:embedded_visual}'s material instances: a whole {@code minecraft:material_instances} object, inline
     * per face with its flags as bytes. Setting it also fills in the sibling geometry's defaults, so correlating one field
     * at a time cannot separate the two. The captures of BDS 1.26.36.1 to 1.26.70.26 bear out three accepted variants,
     * none of which sets {@code alpha_masked_tint}: it is sent as 0, and a caller who sets it is told (unverified until a
     * capture shows what BDS sends).
     */
    public static void materialInstancesInline(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull EmbeddedVisual c) {
        NbtMapBuilder faces = NbtMap.builder();
        faces(c.materialInstances()).forEach((face, instance) -> {
            if (Boolean.TRUE.equals(instance.alphaMaskedTint())) {
                ctx.changed(EmbeddedVisual.NAME, "material instance " + face + " alpha_masked_tint is sent as 0; no capture shows BDS sending it");
            }
            faces.putCompound(face, NbtMap.builder()
                .putString("texture", instance.texture() == null ? "" : instance.texture())
                .putString("render_method", instance.renderMethod() == null ? "opaque" : instance.renderMethod().value())
                .putString("tint_method", instance.tintMethod() == null ? "none" : instance.tintMethod())
                .putFloat("ambient_occlusion", instance.ambientOcclusion() == null ? 1f : instance.ambientOcclusion())
                .putByte("face_dimming", Wire.bool(instance.faceDimming() == null || instance.faceDimming()))
                .putByte("isotropic", Wire.bool(instance.isotropic()))
                .putByte("alpha_masked_tint", (byte) 0)
                .build());
        });
        out.put("minecraft:embedded_visual.material_instances", faces.build());
        // (an empty material_instances object is sent empty)
    }

    static @NonNull NbtMap materials(@NonNull MaterialInstances c) {
        NbtMapBuilder mappings = NbtMap.builder();
        aliases(c).forEach((face, target) -> mappings.putCompound(face, NbtMap.builder().putString("value", target).build()));
        NbtMapBuilder materials = NbtMap.builder();
        faces(c).forEach((face, instance) -> {
            int packed = SUPPORTS_TEXTURE_VARIATIONS_BIT | (instance.faceDimming() == null || instance.faceDimming() ? FACE_DIMMING_BIT : 0)
                | (instance.isotropic() ? RANDOMIZE_UV_ROTATION_BIT : 0) | (Boolean.TRUE.equals(instance.alphaMaskedTint()) ? ALPHA_MASKED_TINT_BIT : 0);
            materials.putCompound(face, NbtMap.builder()
                .putFloat("ambient_occlusion", instance.ambientOcclusion() == null ? 1f : instance.ambientOcclusion())
                .putByte("packed_bools", (byte) packed)
                .putString("render_method", instance.renderMethod() == null ? "opaque" : instance.renderMethod().value())
                .putString("texture", instance.texture() == null ? "" : instance.texture())
                .putString("tint_method", instance.tintMethod() == null ? "none" : instance.tintMethod())
                .build());
        });
        return NbtMap.builder().putCompound("mappings", mappings.build()).putCompound("materials", materials.build()).build();
    }

    /** The faces and instances that are set, in the order they are sent: the fixed faces, then the others. */
    private static Map<String, MaterialInstances.InstanceOrAlias> entries(MaterialInstances c) {
        Map<String, MaterialInstances.InstanceOrAlias> entries = new LinkedHashMap<>();
        putIfSet(entries, "*", c.all());
        putIfSet(entries, "down", c.down());
        putIfSet(entries, "east", c.east());
        putIfSet(entries, "north", c.north());
        putIfSet(entries, "south", c.south());
        putIfSet(entries, "up", c.up());
        putIfSet(entries, "west", c.west());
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

    private static Map<String, String> aliases(MaterialInstances c) {
        Map<String, String> aliases = new LinkedHashMap<>();
        entries(c).forEach((face, value) -> {
            if (value instanceof MaterialInstances.InstanceOrAlias.Alias alias) {
                aliases.put(face, alias.value());
            }
        });
        return aliases;
    }

    private static <V> void putIfSet(Map<String, V> map, String key, @Nullable V value) {
        if (value != null) {
            map.put(key, value);
        }
    }

    // ---- block_descriptor_states -------------------------------------------------------------------------------------

    /**
     * Placement filter descriptors send their states as a list of {@code {state, type, value}}, only when there are any, in
     * the order given. BDS 1.26.36.1 to 1.26.70.26 send a string as type 1 with the string ({@code pillar_axis "x"},
     * {@code open_bit "true"}), and an int as type 2 with the int; a boolean is an int too (type 2, 1 or 0), whatever the
     * named block's states are.
     */
    public static void blockDescriptorStates(@NonNull WireContext ctx, @NonNull WireNode out, PlacementFilter.BlockFilter d) {
        if (d.states().isEmpty()) {
            return;
        }
        out.list("states");
        d.states().forEach((state, value) -> {
            WireNode entry = out.element("states");
            entry.put("state", state);
            if (value instanceof String text) {
                entry.put("type", 1);
                entry.put("value", text);
            } else {
                entry.put("type", 2);
                entry.put("value", value instanceof Boolean b ? (b ? 1 : 0) : value);
            }
        });
    }

    // ---- block_name ----------------------------------------------------------------------------------------------------

    /**
     * {@code block_placer.block}: the block's name (a name without namespace gets {@code minecraft:}, as BDS 1.26.x sends
     * {@code "dirt"}), or an empty string for a vanilla block this version does not have.
     * BDS resolves the name against its block registry: the captures of 1.26.45.1 and 1.26.52.3 send
     * {@code minecraft:ice_crystal} and {@code minecraft:icicle} as {@code ""}, that of 1.26.63.1 as named, so the leaf
     * depends on the version's blocks, not on the JSON value. A name of another namespace is a custom block, which may be
     * registered after the item, so it is sent as it is.
     */
    public static void blockName(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull BlockPlacer c) {
        String block = c.block();
        if (block == null) {
            return;
        }
        boolean vanilla = block.indexOf(':') < 0 || block.startsWith("minecraft:");
        if (vanilla && ctx.registry().blockStates(block) == null) {
            ctx.changed(BlockPlacer.NAME, "block " + block + " is not a block of this version; sent as an empty name, like BDS");
            out.put("minecraft:block_placer.block", "");
            return;
        }
        out.put("minecraft:block_placer.block", vanilla ? Wire.namespaced(block) : block);
    }

    /**
     * {@code block_placer.replace_block_item}: BDS takes it only for the block that has the item's own identifier. For
     * any other block it logs "Item identifier ... does not match the block identifier ... Cannot replace the block item"
     * and sends {@code replaceBlockItem} 0, so the leaf follows two fields and the item's identifier, which no rule over
     * the field's value fits. The captures of BDS 1.26.36.1 to 1.26.70.26 send 1 for {@code true} with a block of the
     * item's identifier and 0 for {@code true} with {@code minecraft:dirt}.
     */
    public static void replaceBlockItem(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull BlockPlacer c) {
        boolean ownBlock = c.block() != null && Wire.namespaced(c.block()).equals(ctx.subject());
        if (c.replaceBlockItem() && !ownBlock) {
            ctx.changed(BlockPlacer.NAME, "replace_block_item needs the block to have the item's identifier, not " + c.block()
                + "; sent as false, like BDS");
        }
        out.put("minecraft:block_placer.replaceBlockItem", Wire.bool(c.replaceBlockItem() && ownBlock));
    }

    // ---- item descriptors --------------------------------------------------------------------------------------------

    /**
     * {@code food.using_converts_to}: {@code {name}} with the name as written (BDS 1.26.36.1 to 1.26.70.26 neither namespace it
     * nor check it against the registry: {@code "bowl"} and {@code "minecraft:paletter_unknown"} are sent as given), {@code {}}
     * for an empty name or none. The add-on JSON's object form {@code {"name": X}} is the same value X.
     */
    public static void usingConvertsTo(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull Food c) {
        String item = c.usingConvertsTo();
        out.put("minecraft:food.using_converts_to", NbtMap.EMPTY);
        if (item != null && !item.isEmpty()) {
            out.put("minecraft:food.using_converts_to.name", item);
        }
    }

    /**
     * {@code ammunition[].item}: an item descriptor: {@code {name}} for an item the
     * registry knows, {@code {}} for any other descriptor (the captures send {@code "item": {}} and objects without a
     * {@code name} as {@code {}}, where the inferred identity of {@code item.name} would leave the compound out). BDS's schema
     * requires the item, so every entry has one.
     */
    public static void ammunitionItemDescriptor(@NonNull WireContext ctx, @NonNull WireNode out, Shooter.@NonNull Ammunition c) {
        Wire.itemDescriptor(ctx, out, "item", Shooter.NAME, "ammunition[].item", c.item());
    }

    /**
     * {@code repair_items}: items as {@code [{name}]} (names as written, not namespaced; or one {@code {tags}} Molang
     * query), an entry without known items dropped with its repair amount. The repair amount is a float for a number and
     * Molang for a string: the two JSON types land on the same leaf with different NBT types, which no single rule fits.
     * BDS 1.26.36.1 sends the Molang as a compound {@code {expression, version}}, 1.26.45.1 and later as a string. The
     * version is 0 for an expression without one (the JSON string), the expression's own ({@link Molang#of(String, int)},
     * the JSON object) otherwise, and {@code -1} for an empty expression whatever its version. An expression whose version
     * is past the newest Molang version ({@link ComponentIndex#molangVersion} of the newest engine: 13; tried with 14 to 100)
     * is sent as the fixed amount 0.0 in every captured build (1.26.36.1 to 1.26.70.26), without a log line; so does
     * Paletter, with a warning.
     */
    public static void itemDescriptorList(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull Repairable c) {
        boolean molangCompound = ctx.protocol() < ComponentIndex.V26_40;
        out.list("minecraft:repairable.repair_items");
        for (Repairable.RepairItems entry : c.repairItems()) {
            List<String> items = entry.items() instanceof ItemsOrTags.Items list ? list.value() : List.of();
            for (String item : items) {
                if (!ctx.registry().itemExists(item)) {
                    ctx.changed(Repairable.NAME, "repair item " + item + " is not an item of this version; sent anyway, as BDS does");
                }
            }
            WireNode e = out.element("minecraft:repairable.repair_items");
            e.list("items");
            for (String item : items) {
                e.element("items").put("name", item);
            }
            if (entry.items() instanceof ItemsOrTags.TagQuery tags) {
                // The string form is a Molang tag query ({tags}), e.g. query.any_tag('minecraft:planks')
                e.element("items").put("tags", tags.value());
            }
            switch (entry.repairAmount()) {
                case null -> {
                }
                case RepairAmount.Fixed fixed -> e.put("repair_amount", fixed.value());
                case RepairAmount.Expression expression when expression.value().version() != null
                    && expression.value().version() > ComponentIndex.molangVersion(null) -> {
                    ctx.changed(Repairable.NAME, "repair_amount " + expression.value().expression() + ": version " + expression.value().version()
                        + " is past the newest Molang version " + ComponentIndex.molangVersion(null) + ", which BDS sends as the amount 0.0");
                    e.put("repair_amount", 0.0f);
                }
                case RepairAmount.Expression expression when molangCompound -> {
                    // version -1 for an empty expression (BDS 1.26.36.1: repair_amount "" and {"expression": "", "version": 1})
                    Molang molang = expression.value();
                    int version = molang.expression().isEmpty() ? -1 : molang.version() == null ? 0 : molang.version();
                    e.child("repair_amount").put("expression", molang.expression()).put("version", (short) version);
                }
                case RepairAmount.Expression expression -> e.put("repair_amount", expression.value().expression());
                default -> throw new IllegalArgumentException(entry.repairAmount().toString());
            }
        }
    }

    // ---- formatting_code ---------------------------------------------------------------------------------------------

    /**
     * Color name -> formatting code of {@code item_properties.hover_text_color}: Bedrock's color table, hand-entered. The
     * captures have only the names of the accepted {@code hover_text_color} variants; HandTransformsTest lists every other
     * entry as unverified.
     */
    private static final Map<String, Character> FORMATTING = new LinkedHashMap<>();

    static {
        String[] names = {"black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple", "gold", "gray", "dark_gray",
            "blue", "green", "aqua", "red", "light_purple", "yellow", "white", "minecoin_gold", "material_quartz", "material_iron",
            "material_netherite", "material_redstone", "material_copper", "material_gold", "material_emerald", "material_diamond",
            "material_lapis", "material_amethyst", "material_resin"};
        String codes = "0123456789abcdefghijmnpqstuv";
        for (int i = 0; i < names.length; i++) {
            FORMATTING.put(names[i], codes.charAt(i));
        }
    }

    /**
     * {@code minecraft:hover_text_color}: the component keeps the color name, {@code item_properties.hover_text_color}
     * gets its formatting code ({@code red} -> {@code §c}); unknown names only in the component, and with no value BDS
     * sends the component with an empty value. The docs give no enum for the field, so the captured names make no table
     * that covers the others: the codes are Bedrock's text color table ({@link #FORMATTING}).
     */
    public static void formattingCode(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull HoverTextColor c) {
        out.put("minecraft:hover_text_color.value", c.value() == null ? "" : c.value());
        if (c.value() == null) {
            return;
        }
        Character code = FORMATTING.get(c.value().toLowerCase(Locale.ROOT));
        if (code != null) {
            out.put("item_properties.hover_text_color", "§" + code);
        }
    }

    // ---- icon_textures -----------------------------------------------------------------------------------------------

    /**
     * {@code minecraft:icon}: only {@code item_properties.minecraft:icon} as {@code {textures: {default: <texture>}}}; the
     * string form is the default texture. The captures vary the textures map only as {@code {}}, and the documented
     * {@code texture} field is unknown to BDS, so only the string form has an inferred rule.
     */
    public static void iconTextures(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull Icon c) {
        NbtMapBuilder textures = NbtMap.builder();
        if (c.textures() != null) {
            c.textures().forEach(textures::putString);
        }
        if (c.texture() != null) {
            textures.putString("default", c.texture());
        }
        out.put("item_properties.minecraft:icon", NbtMap.builder().putCompound("textures", textures.build()).build());
    }

    // ---- rgb_color ---------------------------------------------------------------------------------------------------

    /**
     * {@code minecraft:dyeable} default_color: six hex digits or exactly [r, g, b] to a list of three ints, white by
     * default. BDS 1.26.x rejects the whole item for any other form ("a hex value with 6 characters"; the captured
     * {@code []}, {@code [3]} and {@code [3, 7]}), so those are reported and the field is left out rather than sent as a
     * derived color. Channels outside 0-255 are clamped, as captured ({@code [-90, 450, 720]}). Three or eight hex digits
     * are uncaptured; they are treated as rejected, like BDS's message says.
     */
    public static void rgbColor(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull Dyeable c) {
        List<Integer> rgb = List.of(255, 255, 255);
        switch (c.defaultColor()) {
            case null -> {
            }
            case ColorValue.Hex color -> {
                String hex = color.value().startsWith("#") ? color.value().substring(1) : color.value();
                if (!HEX_COLOR.matcher(hex).matches()) {
                    ctx.drop(Dyeable.NAME, "default_color " + color.value() + " is not a hex color of 6 digits");
                    return;
                }
                int value = Integer.parseInt(hex, 16);
                rgb = List.of((value >> 16) & 0xff, (value >> 8) & 0xff, value & 0xff);
            }
            case ColorValue.Channels color -> {
                if (color.value().size() != 3) {
                    ctx.drop(Dyeable.NAME, "default_color " + color.value() + " does not have exactly 3 channels");
                    return;
                }
                rgb = color.value().stream().map(v -> Math.max(0, Math.min(255, v))).toList();
            }
            default -> throw new IllegalArgumentException(c.defaultColor().toString());
        }
        out.put("minecraft:dyeable.default_color", Wire.ints(rgb));
    }

    private static final Pattern HEX_COLOR = Pattern.compile("[0-9a-fA-F]{6}");

    // ---- destructible_by_mining --------------------------------------------------------------------------------------

    /**
     * {@code minecraft:destructible_by_mining}: {@code value} is seconds_to_destroy (0 by default, -1 for the false form);
     * item specific speeds in the legacy {@code {Name, Aux}} item descriptor shape, only when the list is not empty (a list
     * of entries without item is sent empty, as BDS does for {@code "item": []}). The captures rejected the base, and
     * fitting one field at a time gave conflicting count and table rules for {@code value}.
     */
    public static void destructibleByMining(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull DestructibleByMining c) {
        float value = Boolean.FALSE.equals(c.enabled()) ? -1f : Boolean.TRUE.equals(c.enabled()) ? 0f : c.secondsToDestroy();
        out.put("minecraft:destructible_by_mining.value", value);
        if (c.itemSpecificSpeeds() != null && !c.itemSpecificSpeeds().isEmpty()) {
            out.list("minecraft:destructible_by_mining.item_specific_speeds");
            for (DestructibleByMining.ItemSpecificSpeeds speed : c.itemSpecificSpeeds()) {
                if (speed.item() == null || Wire.namespaced(speed.item()).startsWith("minecraft:") && !ctx.registry().itemExists(speed.item())) {
                    // BDS keeps the list but drops an entry that names no item ("item": [] in add-on JSON) or a vanilla item
                    // it does not have ("", "minecraft:paletter_unknown"); a custom item may be registered later
                    continue;
                }
                WireNode e = out.element("minecraft:destructible_by_mining.item_specific_speeds");
                e.put("destroy_speed", speed.destroySpeed());
                e.put("item", NbtMap.builder().putString("Name", Wire.namespaced(speed.item())).putShort("Aux", (short) 32767).build());
            }
        }
    }


    /**
     * A permutation's Molang condition as BDS sends it ({@link Wire#molang}): {@code true} and a number constant as a Molang
     * number, anything else as written. BDS 1.26.36.1 to 1.26.70.26 send {@code "true"} and {@code "1"} as {@code "1.000000"},
     * {@code "0"} as {@code "0.000000"}; {@code "false"} and the other number shapes are unverified as conditions.
     */
    static String condition(String condition) {
        return Wire.molang(condition);
    }

    // ---- selection_box -----------------------------------------------------------------------------------------------

    /**
     * {@code minecraft:selection_box}: {@code enabled} and the box as origin/size in JSON units, always all three; the
     * false form keeps the full cube. BDS validates the box against the block bounds and rejected every origin variant of
     * the captures, so {@code origin} has no inferred rule.
     */
    public static void selectionBox(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull SelectionBox c) {
        Vector3f origin = c.origin() == null ? Vector3f.from(-8, 0, -8) : c.origin();
        Vector3f size = c.size() == null ? Vector3f.from(16, 16, 16) : c.size();
        out.put("minecraft:selection_box.enabled", Wire.bool(c.enabled() == null || c.enabled()));
        out.put("minecraft:selection_box.origin", Wire.floats(List.of(origin.getX(), origin.getY(), origin.getZ())));
        out.put("minecraft:selection_box.size", Wire.floats(List.of(size.getX(), size.getY(), size.getZ())));
    }

    // ---- use_animation_id --------------------------------------------------------------------------------------------

    /**
     * Animation name -> {@code item_properties.use_animation}, hand-entered; every entry is captured (HandTransformsTest holds it
     * to the inference's table).
     */
    private static final Map<String, Integer> USE_ANIMATIONS = Map.of("none", 0, "eat", 1, "drink", 2, "block", 3, "bow", 4,
        "camera", 5, "spear", 6, "crossbow", 9, "spyglass", 10, "brush", 12);

    /**
     * {@code minecraft:use_animation}: the component keeps the name, {@code item_properties.use_animation} numbers it
     * ({@link #USE_ANIMATIONS}: every name of BDS's schema enum is captured, from 1.26.36.1 to 1.26.70.26); unknown names are 0.
     */
    public static void useAnimationId(@NonNull WireContext ctx, @NonNull WireNode out, @NonNull UseAnimation c) {
        // The value's add-on string (an enum of the schema's names, whose toString is that string)
        String value = java.util.Objects.toString(c.value(), "none");
        out.put("minecraft:use_animation.value", value);
        out.put("item_properties.use_animation", USE_ANIMATIONS.getOrDefault(value, 0));
    }

    // ---- permutation_components --------------------------------------------------------------------------------------

    /**
     * One entry of {@code permutations}: its components compiled with each component's own rules; a permutation without
     * components is not sent at all, which takes its condition leaf with it. The condition is sent as BDS sends it
     * ({@link #condition}: a number constant with six decimals).
     * <p>
     * {@code minecraft:tags} is the entry's own {@code blockTags}, as at the top level, and an entry with only tags has no
     * {@code components} (BDS 1.26.70.26, data/bds/1.26.70.26/permutation-tags). Tags next to other components were not
     * captured: both keys are written.
     *
     * @param out the block property data
     */
    public static void permutationComponents(@NonNull WireContext ctx, @NonNull WireNode out, CustomBlock.Permutation p) {
        if (p.components().isEmpty()) {
            return;
        }
        WireNode components = new WireNode();
        java.util.List<String> tags = new java.util.ArrayList<>();
        for (BlockComponent component : WireOnlyWire.rawLast(p.components())) {
            if (component instanceof dev.opencollab.paletter.block.component.BlockTags blockTags) {
                tags.addAll(blockTags.tags());
                continue;
            }
            BlockWire.write(component, ctx, components);
        }
        WireNode entry = out.element("permutations");
        if (!components.isEmpty() || tags.isEmpty()) {
            entry.put("components", components.build());
        }
        if (!tags.isEmpty()) {
            entry.put("blockTags", Wire.strings(tags));
        }
        entry.put("condition", condition(p.condition()));
    }
}
