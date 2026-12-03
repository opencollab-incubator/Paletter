package dev.opencollab.paletter.tools.generate.component;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

import static java.util.Map.entry;

/**
 * The fields no inferred rule explains, and the hand codec method of {@code dev.opencollab.paletter.internal.component}
 * that encodes and decodes each one instead (its class in {@link #CODECS}; the permutations are
 * {@code BlockCompiler.permutationComponents}). The generated codecs call that method with the record that holds the field
 * (the component itself for a whole component transform). Why a field needs one, and which captures or BDS behaviour back
 * it, is the Javadoc of the method; protocol differences are checks inside it.
 * <p>
 * Keys are {@code <component>:<path>}; an empty path is the whole component, {@code []} its list form. A key covers its
 * path and everything below it. A field the inference does explain does not belong here.
 */
public final class HandTransforms {
    /** {@code <component>:<path>} -> hand codec method, sorted by key (the outputs list them in this order). */
    public static final SortedMap<String, String> BY_PATH = Collections.unmodifiableSortedMap(new TreeMap<>(Map.ofEntries(
        // blocks
        // every form: the boxes of two formats (origin and size, min and max) and the voxel shape name of 1.26.70, which take
        // the form of the experiment voxel_shapes when the palette enables it
        entry("block:minecraft:collision_box:", "collisionBox"),
        entry("block:minecraft:destructible_by_mining:", "destructibleByMining"),
        entry("block:minecraft:embedded_visual:geometry", "embeddedGeometry"),
        entry("block:minecraft:embedded_visual:material_instances", "materialInstancesInline"),
        entry("block:minecraft:geometry:", "geometry"),
        entry("block:minecraft:item_visual:geometry.bone_visibility", "itemVisualBoneVisibility"),
        entry("block:minecraft:item_visual:geometry.uv_lock", "itemVisualUvLock"),
        entry("block:minecraft:item_visual:material_instances", "materialInstancesPacked"),
        entry("block:minecraft:material_instances:", "materialInstances"),
        // states as a list of {state, type, value}: another layout than the descriptor rule's states compound
        entry("block:minecraft:placement_filter:conditions[].block_filter[].states", "blockDescriptorStates"),
        entry("block:minecraft:selection_box:", "selectionBox"),
        entry("block:permutations:[].components", "permutationComponents"),
        entry("block:permutations:[].condition", "permutationComponents"),
        // items
        // the name is resolved against the registry and sent as "" for a vanilla block this version lacks: the leaf is no function of the value
        entry("item:minecraft:block_placer:block", "blockName"),
        // follows two fields and the item's own identifier
        entry("item:minecraft:block_placer:replace_block_item", "replaceBlockItem"),
        entry("item:minecraft:dyeable:default_color", "rgbColor"),
        // the name as written or {}, where the JSON is a string or an object's name: two JSON forms onto one leaf
        entry("item:minecraft:food:using_converts_to", "usingConvertsTo"),
        entry("item:minecraft:hover_text_color:value", "formattingCode"),
        entry("item:minecraft:icon:", "iconTextures"),
        // item descriptors and Molang that change shape with the protocol, in one list the entries of which are dropped by the registry
        entry("item:minecraft:repairable:repair_items", "itemDescriptorList"),
        // {name} for an item the registry knows, {} for any other value (an object without a name too, every build)
        entry("item:minecraft:shooter:ammunition[].item", "ammunitionItemDescriptor"),
        entry("item:minecraft:use_animation:value", "useAnimationId"))));

    /**
     * The transforms that are codecs ({@code HandCodecs}, both directions in one {@code name(Ops ops, C c, C.Builder b)}); the
     * others fail the generation (name a codec for each).
     */
    public static final Map<String, String> CODECS = Map.ofEntries(
        entry("collisionBox", "HandCodecs"), entry("destructibleByMining", "HandCodecs"), entry("itemDescriptorList", "HandCodecs"),
        entry("geometry", "VisualCodecs"), entry("embeddedGeometry", "VisualCodecs"), entry("itemVisualBoneVisibility", "VisualCodecs"),
        entry("itemVisualUvLock", "VisualCodecs"), entry("materialInstances", "VisualCodecs"), entry("materialInstancesPacked", "VisualCodecs"),
        entry("materialInstancesInline", "VisualCodecs"), entry("useAnimationId", "LookupCodecs"), entry("formattingCode", "LookupCodecs"),
        entry("iconTextures", "LookupCodecs"), entry("rgbColor", "LookupCodecs"), entry("usingConvertsTo", "LookupCodecs"),
        entry("ammunitionItemDescriptor", "LookupCodecs"), entry("blockName", "LookupCodecs"), entry("replaceBlockItem", "LookupCodecs"),
        entry("selectionBox", "LookupCodecs"), entry("blockDescriptorStates", "LookupCodecs"));

    private HandTransforms() {
    }

    /**
     * The keys of {@code transforms} whose component is not among {@code docs} or whose path is no field of it (nor below or
     * above one): a rename or removal in the docs would otherwise leave the transform silently unused. The path of the
     * whole component is empty.
     *
     * @param docs the component documents of the model ({@code id}, {@code fields[].path})
     */
    public static List<String> stale(Map<String, String> transforms, List<JsonObject> docs) {
        List<String> stale = new ArrayList<>();
        for (String key : transforms.keySet()) {
            JsonObject doc = docs.stream().filter(d -> key.startsWith(d.get("id").getAsString() + ":"))
                .max((a, b) -> Integer.compare(a.get("id").getAsString().length(), b.get("id").getAsString().length())).orElse(null);
            if (doc == null) {
                stale.add(key + " (no such component)");
                continue;
            }
            String path = key.substring(doc.get("id").getAsString().length() + 1);
            boolean found = path.isEmpty() || doc.getAsJsonArray("fields").asList().stream().map(JsonElement::getAsJsonObject)
                .map(f -> f.get("path").getAsString()).anyMatch(p -> p.equals(path) || p.startsWith(path + ".") || p.startsWith(path + "[")
                    || path.startsWith(p + ".") || path.startsWith(p + "["));
            if (!found) {
                stale.add(key + " (no such field)");
            }
        }
        return stale;
    }

    /**
     * The key of {@code transforms} that covers a field: the field itself, the nearest object or list containing it, or the
     * whole component; null if none does.
     */
    public static String covering(Map<String, String> transforms, String component, String path) {
        String p = path;
        while (true) {
            if (transforms.containsKey(component + ":" + p)) {
                return component + ":" + p;
            }
            int cut = Math.max(p.lastIndexOf('.'), p.lastIndexOf("[]"));
            if (cut < 0) {
                return p.isEmpty() || !transforms.containsKey(component + ":") ? null : component + ":";
            }
            p = p.substring(0, cut);
        }
    }
}
