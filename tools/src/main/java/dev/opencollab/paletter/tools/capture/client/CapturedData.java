package dev.opencollab.paletter.tools.capture.client;

import dev.opencollab.paletter.tools.importer.Nbt;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import dev.opencollab.paletter.internal.block.BlockStates;
import dev.opencollab.paletter.creative.CreativeCategory;
import dev.opencollab.paletter.internal.creative.RawGroup;
import dev.opencollab.paletter.internal.creative.RawLayout;
import dev.opencollab.paletter.internal.creative.RawNode;
import dev.opencollab.paletter.internal.creative.RawStack;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.Map;

/**
 * A capture directory read back: raw item registry, raw block properties and the creative layout.
 *
 * @param creativeWithBlock the items of which a creative stack carries a block runtime id, resolved to a state or not (a block
 *                          a toggle marks as experiment content without states is sent, but resolves to none)
 */
public record CapturedData(Map<String, NbtMap> items, Map<String, NbtMap> blockProperties, RawLayout creative, Set<String> creativeWithBlock) {

    /** The data of a capture whose stacks carry a block exactly where they carry a resolved one. */
    public CapturedData(Map<String, NbtMap> items, Map<String, NbtMap> blockProperties, RawLayout creative) {
        this(items, blockProperties, creative, withBlock(creative));
    }

    private static Set<String> withBlock(RawLayout creative) {
        Set<String> items = new TreeSet<>();
        creative.stacks().forEach(stack -> {
            if (stack.blockState() != null) {
                items.add(stack.identifier());
            }
        });
        return items;
    }

    public static CapturedData read(Path directory) throws IOException {
        Map<String, NbtMap> items = new LinkedHashMap<>();
        for (NbtMap item : Nbt.readGzip(directory.resolve("raw_item_registry.nbt")).getList("items", NbtType.COMPOUND)) {
            items.put(item.getString("name"), item);
        }
        Map<String, NbtMap> blocks = new LinkedHashMap<>();
        for (NbtMap block : Nbt.readGzip(directory.resolve("raw_start_game_block_properties.nbt")).getList("blocks", NbtType.COMPOUND)) {
            blocks.put(block.getString("name"), block.getCompound("properties"));
        }
        JsonObject creative;
        try (var reader = Files.newBufferedReader(directory.resolve("creative_items.json"))) {
            creative = JsonParser.parseReader(reader).getAsJsonObject();
        }
        Set<String> withBlock = new TreeSet<>();
        for (JsonElement item : creative.getAsJsonArray("items")) {
            if (item.getAsJsonObject().has("block_runtime_id")) {
                withBlock.add(item.getAsJsonObject().get("id").getAsString());
            }
        }
        return new CapturedData(items, blocks, creativeLayout(creative), Set.copyOf(withBlock));
    }

    /** The recipe files of a capture directory ({@link RecipeCapture}). */
    public static RecipeCapture.Recipes recipes(Path directory) throws IOException {
        return RecipeCapture.read(directory);
    }

    /** Same conversion as the generator's importer: wire groups (unnamed = run of loose stacks) to the layout model. */
    static RawLayout creativeLayout(JsonObject root) throws IOException {
        JsonArray groups = root.getAsJsonArray("groups");
        List<List<RawStack>> stacksByGroup = new ArrayList<>();
        for (int i = 0; i < groups.size(); i++) {
            stacksByGroup.add(new ArrayList<>());
        }
        for (JsonElement element : root.getAsJsonArray("items")) {
            JsonObject item = element.getAsJsonObject();
            stacksByGroup.get(item.get("groupId").getAsInt()).add(stack(item));
        }
        Map<CreativeCategory, List<RawNode>> categories = new EnumMap<>(CreativeCategory.class);
        for (int i = 0; i < groups.size(); i++) {
            JsonObject group = groups.get(i).getAsJsonObject();
            List<RawNode> nodes = categories.computeIfAbsent(
                CreativeCategory.fromBedrockName(group.get("category").getAsString()), c -> new ArrayList<>());
            String name = group.get("name").getAsString();
            if (name.isEmpty()) {
                nodes.addAll(stacksByGroup.get(i));
            } else {
                JsonObject icon = group.getAsJsonObject("icon");
                RawStack iconStack = icon == null || icon.get("id").getAsString().equals("minecraft:air") ? null : stack(icon);
                nodes.add(new RawGroup(name, iconStack, stacksByGroup.get(i)));
            }
        }
        return RawLayout.of(categories);
    }

    private static RawStack stack(JsonObject json) throws IOException {
        NbtMap block = json.has("block_state_b64") ? BlockStates.normalize(Nbt.readLeBase64(json.get("block_state_b64").getAsString())) : null;
        NbtMap tag = json.has("nbt_b64") ? Nbt.readLeBase64(json.get("nbt_b64").getAsString()) : null;
        return new RawStack(json.get("id").getAsString(), json.has("damage") ? json.get("damage").getAsInt() : 0,
            json.has("count") ? json.get("count").getAsInt() : 1, block, tag);
    }

}
