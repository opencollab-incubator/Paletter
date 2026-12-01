package dev.opencollab.paletter.internal.component;

import dev.opencollab.paletter.Molang;
import dev.opencollab.paletter.block.component.CollisionBox;
import dev.opencollab.paletter.block.component.DestructibleByMining;
import dev.opencollab.paletter.item.component.ItemsOrTags;
import dev.opencollab.paletter.item.component.RepairAmount;
import dev.opencollab.paletter.item.component.Repairable;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.nbt.NbtMap;

import java.util.ArrayList;
import java.util.List;

import static dev.opencollab.paletter.internal.component.Transforms.BOX_LIMIT;
import static dev.opencollab.paletter.internal.component.Transforms.BOX_MAX;
import static dev.opencollab.paletter.internal.component.Transforms.BOX_MIN;
import static dev.opencollab.paletter.internal.component.Transforms.BOX_ORIGIN;
import static dev.opencollab.paletter.internal.component.Transforms.BOX_SIZE;
import static dev.opencollab.paletter.internal.component.Transforms.UPCOMING_CREATOR_FEATURES;
import static dev.opencollab.paletter.internal.component.Transforms.VOXEL_SHAPES;
import static dev.opencollab.paletter.internal.component.Transforms.VOXEL_SHAPE_NAME;

/**
 * The hand codecs: the hand transforms whose logic is not per field, written both ways in one method each
 * ({@code name(Io io, C c, C.Builder b)}, called by the generated codecs by name, {@code HandTransforms.CODECS}). Each
 * keeps the evidence of the transform it replaces ({@link Transforms} has the Javadoc). What only one direction has is
 * marked: {@code io.writing()} for a check that leaves the value out, {@code io.derive} for a report.
 */
public final class HandCodecs {
    private HandCodecs() {
    }

    // ---- collision_box -----------------------------------------------------------------------------------------------

    private static final String BOX = "minecraft:collision_box.";
    private static final String[] BOUNDS = {"minX", "maxX", "minY", "maxY", "minZ", "maxZ"};

    /**
     * {@code minecraft:collision_box} ({@link Transforms#collisionBox} has the forms and the evidence). The boxes are six
     * bounds each, an affine map of origin and size that BDS mirrors on x from 26.60 on ({@link #bounds}); reading gives
     * origin and size back, which a box of min and max writes alike from 26.60 on. The form is the wire's: a shape, the
     * boolean (no boxes), or the boxes.
     */
    public static void collisionBox(@NonNull Io io, @Nullable CollisionBox c, CollisionBox.@NonNull Builder b) {
        boolean newer = io.protocol() >= ComponentIndex.V26_70;
        boolean voxelShapes = newer && io.experiment(VOXEL_SHAPES);
        boolean mirrorX = io.protocol() >= ComponentIndex.V26_60;
        if (io.writing() && !sendable(io.ctx(), c, newer, voxelShapes)) {
            return;
        }
        // Reading collects the wire and picks the form at the end
        Boolean[] enabled = {null};
        List<CollisionBox.Entry> boxes = new ArrayList<>();
        String[] shape = {null};
        Boolean[] useVoxelShapes = {null};
        io.list(BOX + "boxes", c, x -> x.enabled() == null ? x.boxes() : List.of(), boxes::addAll, (e, box) -> box(e, box, mirrorX));
        io.field(BOX + "enabled", Leaf.BOOL, c, x -> x.enabled() == null || x.enabled(), v -> enabled[0] = v);
        if (newer) {
            io.field(BOX + "shape", Leaf.STRING, c, x -> x.shape() == null ? "" : x.shape(), v -> shape[0] = v);
            io.field(BOX + "useVoxelShapes", Leaf.BOOL, c, x -> x.shape() != null || voxelShapes && !(x.enabled() == null && x.boxes().isEmpty()),
                v -> useVoxelShapes[0] = v);
        }
        if (io.reading()) {
            if (shape[0] != null && !shape[0].isEmpty()) {
                b.shape(shape[0]);
            } else if (!boxes.isEmpty()) {
                b.boxes(boxes);
            } else if (!(Boolean.TRUE.equals(enabled[0]) && voxelShapes && Boolean.FALSE.equals(useVoxelShapes[0]))) {
                // the empty list writes enabled 1 without boxes too, and only it keeps useVoxelShapes 0 under the experiment
                b.enabled(enabled[0]);
            }
        }
    }

    /** One box: its six bounds, both ways. */
    private static CollisionBox.Entry box(Io io, CollisionBox.@Nullable Entry box, boolean mirrorX) {
        float[] bounds = box == null ? new float[6] : bounds(box, mirrorX);
        for (int i = 0; i < BOUNDS.length; i++) {
            int k = i;
            io.field(BOUNDS[i], Leaf.decimal("float"), bounds, a -> a[k], v -> bounds[k] = v);
        }
        return io.result(box, () -> fromBounds(bounds, mirrorX));
    }

    /**
     * The bounds of a box: min and max as they are; origin and size as {@code y = origin.y .. origin.y + size.y},
     * {@code z = 8 + origin.z .. + size.z}, and x like z before 26.60 ({@code minX = 8 + origin.x}) and mirrored from 26.60 on
     * ({@code minX = 8 - origin.x - size.x}, {@code maxX = 8 - origin.x}). Each axis lower bound first.
     */
    static float[] bounds(CollisionBox.@NonNull Entry box, boolean mirrorX) {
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
        return new float[] {Math.min(x1, x2), Math.max(x1, x2), Math.min(y1, y2), Math.max(y1, y2), Math.min(z1, z2), Math.max(z1, z2)};
    }

    /** The inverse of {@link #bounds} for origin and size. */
    static CollisionBox.Entry fromBounds(float[] b, boolean mirrorX) {
        float originX = mirrorX ? 8f - b[1] : b[0] - 8f;
        return CollisionBox.Entry.builder()
            .origin(originX, b[2], b[4] - 8f)
            .size(b[1] - b[0], b[3] - b[2], b[5] - b[4])
            .build();
    }

    /** The checks of a value BDS rejects in this version: a write-only report, the component left out. */
    private static boolean sendable(WireContext ctx, CollisionBox c, boolean newer, boolean voxelShapes) {
        if (c.shape() != null) {
            if (!voxelShapes) {
                ctx.drop(CollisionBox.NAME, "shape " + c.shape() + " needs the experiment " + VOXEL_SHAPES + " and Bedrock 26.70 (BDS rejects a voxel shape name without them)");
                return false;
            }
            if (!VOXEL_SHAPE_NAME.matcher(c.shape()).matches()) {
                ctx.drop(CollisionBox.NAME, "shape " + c.shape() + " is no voxel shape name BDS takes (" + VOXEL_SHAPE_NAME.pattern() + ")");
                return false;
            }
            return true;
        }
        List<CollisionBox.Entry> corners = c.boxes().stream().filter(box -> box.min() != null || box.max() != null).toList();
        if (corners.isEmpty()) {
            return true;
        }
        if (ctx.protocol() < ComponentIndex.V26_60) {
            ctx.drop(CollisionBox.NAME, "boxes of min and max need Bedrock 26.60 (give origin and size)");
            return false;
        }
        if (!newer && !ctx.experiment(UPCOMING_CREATOR_FEATURES)) {
            ctx.drop(CollisionBox.NAME, "boxes of min and max need the experiment " + UPCOMING_CREATOR_FEATURES + " in Bedrock 26.60 (BDS rejects them without it)");
            return false;
        }
        for (CollisionBox.Entry box : corners) {
            for (Vector3f corner : new Vector3f[] {box.min(), box.max()}) {
                if (corner != null && !(corner.getX() >= 0 && corner.getY() >= 0 && corner.getZ() >= 0 && corner.getX() <= BOX_LIMIT.getX()
                    && corner.getY() <= BOX_LIMIT.getY() && corner.getZ() <= BOX_LIMIT.getZ())) {
                    ctx.drop(CollisionBox.NAME, "box corner " + corner + " is outside (0, 0, 0) to " + BOX_LIMIT + " (BDS rejects it)");
                    return false;
                }
            }
        }
        return true;
    }

    // ---- destructible_by_mining --------------------------------------------------------------------------------------

    /**
     * {@code minecraft:destructible_by_mining} ({@link Transforms} history: seconds_to_destroy, -1 for the false form; the
     * item speeds as legacy {@code {Name, Aux}} descriptors). The add-on key is {@code seconds_to_destroy} at format 1.26.60 and
     * {@code base_time_to_destroy} at 1.26.70 (api.json {@code newerFormatKeys}): both are the API's field, the wire does
     * not see the rename. Writing leaves out an entry without an item BDS knows, so reading gives the kept entries.
     */
    public static void destructibleByMining(@NonNull Io io, @Nullable DestructibleByMining c, DestructibleByMining.@NonNull Builder b) {
        io.field("minecraft:destructible_by_mining.value", Leaf.decimal("float"), c,
            x -> Boolean.FALSE.equals(x.enabled()) ? -1f : Boolean.TRUE.equals(x.enabled()) ? 0f : x.secondsToDestroy(),
            v -> {
                if (v == -1f) {
                    b.enabled(false);
                } else {
                    b.secondsToDestroy(v);
                }
            });
        if (io.reading() || c.itemSpecificSpeeds() != null && !c.itemSpecificSpeeds().isEmpty()) {
            io.list("minecraft:destructible_by_mining.item_specific_speeds", c, x -> knownItems(io.ctx(), x.itemSpecificSpeeds()),
                b::itemSpecificSpeeds, HandCodecs::itemSpecificSpeed);
        }
    }

    /** BDS keeps the list but drops an entry that names no item or a vanilla item it does not have; a custom item may come later. */
    private static List<DestructibleByMining.ItemSpecificSpeeds> knownItems(WireContext ctx, List<DestructibleByMining.ItemSpecificSpeeds> speeds) {
        return speeds.stream().filter(s -> s.item() != null && !(Wire.namespaced(s.item()).startsWith("minecraft:") && !ctx.registry().itemExists(s.item()))).toList();
    }

    private static DestructibleByMining.ItemSpecificSpeeds itemSpecificSpeed(Io io, DestructibleByMining.@Nullable ItemSpecificSpeeds s) {
        DestructibleByMining.ItemSpecificSpeeds.Builder b = DestructibleByMining.ItemSpecificSpeeds.builder();
        io.field("destroy_speed", Leaf.decimal("float"), s, DestructibleByMining.ItemSpecificSpeeds::destroySpeed, b::destroySpeed);
        io.field("item.Name", Leaf.STRING, s, x -> Wire.namespaced(x.item()), b::item);
        io.constant("item.Aux", (short) 32767);
        return io.result(s, b::build);
    }

    // ---- repairable (item descriptor list) ---------------------------------------------------------------------------

    /** One descriptor of {@code items}: {@code {name}} or {@code {tags}}. */
    private record Descriptor(@Nullable String name, @Nullable String tags) {
    }

    /**
     * {@code minecraft:repairable} ({@link Transforms} history: names as written, one {@code {tags}} query, the repair
     * amount a float or Molang). Unknown items are reported and sent, as BDS does. The Molang of the amount is the shape
     * change of BDS 1.26.36.1 (a compound {@code {expression, version}}) to 1.26.45.1 (a string): {@link #repairAmount}.
     */
    public static void itemDescriptorList(@NonNull Io io, @Nullable Repairable c, Repairable.@NonNull Builder b) {
        boolean compound = io.protocol() < ComponentIndex.V26_40;
        io.derive((ctx, out) -> {
            for (Repairable.RepairItems entry : c.repairItems()) {
                if (entry.items() instanceof ItemsOrTags.Items items) {
                    items.value().stream().filter(item -> !ctx.registry().itemExists(item)).forEach(item -> ctx.changed(Repairable.NAME,
                        "repair item " + item + " is not an item of this version; sent anyway, as BDS does"));
                }
            }
        });
        io.list("minecraft:repairable.repair_items", c, Repairable::repairItems, b::repairItems, (e, entry) -> repairItem(e, entry, compound));
    }

    private static Repairable.RepairItems repairItem(Io io, Repairable.@Nullable RepairItems entry, boolean compound) {
        Repairable.RepairItems.Builder b = Repairable.RepairItems.builder();
        io.list("items", entry, x -> descriptors(x.items()), list -> b.items(itemsOf(list)), HandCodecs::descriptor);
        io.field("repair_amount", repairAmount(compound), entry, x -> tooNew(io, x.repairAmount()), b::repairAmount);
        return io.result(entry, b::build);
    }

    private static Descriptor descriptor(Io io, @Nullable Descriptor d) {
        String[] read = {null, null};
        io.field("name", Leaf.STRING, d, Descriptor::name, v -> read[0] = v);
        io.field("tags", Leaf.STRING, d, Descriptor::tags, v -> read[1] = v);
        return io.result(d, () -> new Descriptor(read[0], read[1]));
    }

    private static List<Descriptor> descriptors(ItemsOrTags items) {
        return switch (items) {
            case ItemsOrTags.Items list -> list.value().stream().map(name -> new Descriptor(name, null)).toList();
            case ItemsOrTags.TagQuery tags -> List.of(new Descriptor(null, tags.value()));
            default -> throw new IllegalArgumentException(items.toString());
        };
    }

    private static ItemsOrTags itemsOf(List<Descriptor> descriptors) {
        if (descriptors.size() == 1 && descriptors.getFirst().tags() != null) {
            return new ItemsOrTags.TagQuery(descriptors.getFirst().tags());
        }
        return new ItemsOrTags.Items(descriptors.stream().map(Descriptor::name).toList());
    }

    /**
     * An expression whose version is past the newest Molang version is sent as the fixed amount 0.0 (every captured build):
     * one way, reading gives the fixed amount.
     */
    private static @Nullable RepairAmount tooNew(Io io, @Nullable RepairAmount amount) {
        if (amount instanceof RepairAmount.Expression e && e.value().version() != null && e.value().version() > ComponentIndex.molangVersion(null)) {
            io.ctx().changed(Repairable.NAME, "repair_amount " + e.value().expression() + ": version " + e.value().version()
                + " is past the newest Molang version " + ComponentIndex.molangVersion(null) + ", which BDS sends as the amount 0.0");
            return new RepairAmount.Fixed(0f);
        }
        return amount;
    }

    /**
     * The repair amount: a float for a number; for Molang a string, or before 26.40 a compound {@code {expression, version}}
     * with version 0 for an expression without one and -1 for an empty expression.
     */
    static Leaf<RepairAmount> repairAmount(boolean compound) {
        return new Leaf<>() {
            @Override
            public Object write(@NonNull RepairAmount amount) {
                return switch (amount) {
                    case RepairAmount.Fixed fixed -> fixed.value();
                    case RepairAmount.Expression e when compound -> {
                        Molang molang = e.value();
                        int version = molang.expression().isEmpty() ? -1 : molang.version() == null ? 0 : molang.version();
                        yield NbtMap.builder().putString("expression", molang.expression()).putShort("version", (short) version).build();
                    }
                    case RepairAmount.Expression e -> e.value().expression();
                    default -> throw new IllegalArgumentException(amount.toString());
                };
            }

            @Override
            public RepairAmount read(@NonNull Object nbt) {
                return switch (nbt) {
                    case Float f -> new RepairAmount.Fixed(f);
                    case String s -> new RepairAmount.Expression(Molang.of(s));
                    case NbtMap m -> {
                        String expression = m.getString("expression");
                        short version = m.getShort("version");
                        yield new RepairAmount.Expression(version <= 0 ? Molang.of(expression) : Molang.of(expression, version));
                    }
                    default -> null;
                };
            }
        };
    }
}
