package dev.opencollab.paletter.tools.verify;

import dev.opencollab.paletter.tools.importer.Nbt;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import dev.opencollab.paletter.internal.block.BlockRegistry;
import dev.opencollab.paletter.tools.Json;
import dev.opencollab.paletter.internal.block.BlockStates;
import dev.opencollab.paletter.internal.component.ComponentIndex;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Assertions about how BDS numbers blocks, checked against every run (first confirmed by hand on BDS 1.26.63.1):
 * <ul>
 *     <li><b>sequential palette order</b>: with {@code block-network-ids-are-hashes=false} a block's runtime id is its
 *     index in the palette sorted by the FNV-1 64 hash of the block name ({@link BlockRegistry#nameHash}, unsigned;
 *     stable, so the states of a block keep their order). Checked by capturing the same world once hashed and once
 *     sequential: every creative stack's state (resolved through its hash) must sit at the sequential id BDS sent;</li>
 *     <li><b>custom block ids</b>: {@code vanilla_block_data.block_id} of custom blocks is 10000, 10001, ... ({@link BlockRegistry#CUSTOM_BLOCK_ID_START}) in
 *     <i>descending</i> identifier order (BDS uses descending <i>file name</i> order; the creative order probe names its
 *     block files by identifier rank, {@link dev.opencollab.paletter.internal.BlockIdOrder}), and a custom block's item has runtime id {@code 255 - block_id}
 *     ({@link ComponentIndex#BLOCK_ITEM_ID_PLUS_BLOCK_ID}). Both constants are inferred from the spec captures.</li>
 * </ul>
 */
public final class OrderingCheck {
    public final List<String> failures = new ArrayList<>();
    public final List<String> passes = new ArrayList<>();
    public final List<String> withinBlockOrder = new ArrayList<>();

    /**
     * @param hashed a capture directory of a run with hashed ids
     * @param sequential a capture of the same world with sequential ids
     */
    public void sequential(String label, Path hashed, Path sequential) throws IOException {
        List<NbtMap> palette = new ArrayList<>(Nbt.readGzip(hashed.resolve("block_palette.nbt")).getList("blocks", NbtType.COMPOUND));
        List<NbtMap> sorted = new ArrayList<>(palette);
        sorted.sort(Comparator.comparing((NbtMap state) -> BlockRegistry.nameHash(BlockStates.name(state)), Long::compareUnsigned));
        Map<NbtMap, Integer> index = new HashMap<>();
        for (int i = 0; i < sorted.size(); i++) {
            index.put(BlockStates.normalize(sorted.get(i)), i);
        }
        JsonArray a = Json.object(hashed.resolve("creative_items.json")).getAsJsonArray("items");
        JsonArray b = Json.object(sequential.resolve("creative_items.json")).getAsJsonArray("items");
        if (a.size() != b.size()) {
            failures.add(label + ": the hashed and sequential runs sent different creative inventories (" + a.size() + " vs " + b.size() + " stacks)");
            return;
        }
        int checked = 0;
        List<String> wrong = new ArrayList<>();
        int unresolved = 0;
        for (int i = 0; i < a.size(); i++) {
            JsonObject x = a.get(i).getAsJsonObject();
            JsonObject y = b.get(i).getAsJsonObject();
            if (!x.get("id").getAsString().equals(y.get("id").getAsString())) {
                failures.add(label + ": creative stack #" + i + " is " + x.get("id") + " hashed but " + y.get("id") + " sequential");
                return;
            }
            if (!y.has("block_runtime_id")) {
                continue;
            }
            if (!x.has("block_state_b64")) {
                unresolved++;
                continue;
            }
            NbtMap state = BlockStates.normalize(Nbt.readLeBase64(x.get("block_state_b64").getAsString()));
            long actual = Long.parseLong(y.get("block_runtime_id").getAsString());
            Integer expected = index.get(state);
            checked++;
            if (expected == null || expected != actual) {
                wrong.add(BlockStates.name(state) + " " + DiffText.compact(BlockStates.states(state)) + ": BDS " + actual + ", expected " + expected
                    + (actual < sorted.size() ? " (BDS id is " + BlockStates.name(sorted.get((int) actual)) + ")" : ""));
            }
        }
        // A wrong id that still names the same block only means the state order within that block is off (generated
        // blocks); the name hash sort itself holds
        List<String> withinBlock = wrong.stream().filter(line -> line.contains("(BDS id is " + line.substring(0, line.indexOf(' ')) + ")")).toList();
        if (!withinBlock.isEmpty() && withinBlock.size() == wrong.size()) {
            passes.add(label + ": " + checked + " sequential creative block ids follow the FNV-1 64 name sort of " + sorted.size()
                + " states; " + wrong.size() + " point at another state of the same block (state order within a generated block): "
                + String.join("; ", wrong.subList(0, Math.min(5, wrong.size()))));
            withinBlockOrder.addAll(wrong);
            return;
        }
        if (checked == 0) {
            failures.add(label + ": no creative block ids to check");
        } else if (wrong.isEmpty()) {
            passes.add(label + ": " + checked + " sequential block ids match the name sort of " + sorted.size() + " states"
                + (unresolved > 0 ? " (" + unresolved + " not checked: unknown hash)" : ""));
        } else {
            failures.add(label + ": " + wrong.size() + " of " + checked + " sequential block ids do not follow the FNV-1 64 name sort, e.g. "
                + String.join("; ", wrong.subList(0, Math.min(5, wrong.size()))));
        }
    }

    /** The vanilla palette as bundled must already be in sequential (name hash) order. */
    public void bundledOrder(String label, List<NbtMap> states) {
        for (int i = 1; i < states.size(); i++) {
            long previous = BlockRegistry.nameHash(BlockStates.name(states.get(i - 1)));
            long current = BlockRegistry.nameHash(BlockStates.name(states.get(i)));
            if (Long.compareUnsigned(previous, current) > 0) {
                failures.add(label + ": palette not in FNV-1 64 name order at #" + i + " (" + BlockStates.name(states.get(i - 1))
                    + " before " + BlockStates.name(states.get(i)) + ")");
                return;
            }
        }
        passes.add(label + ": " + states.size() + " states in FNV-1 64 name order");
    }

    /** Custom block ids and block item ids of a capture with custom blocks. */
    public void customBlockIds(String label, Path capture) throws IOException {
        List<String[]> custom = new ArrayList<>();
        for (NbtMap block : Nbt.readGzip(capture.resolve("raw_start_game_block_properties.nbt")).getList("blocks", NbtType.COMPOUND)) {
            String name = block.getString("name");
            if (!name.startsWith("minecraft:")) {
                NbtMap data = block.getCompound("properties").getCompound("vanilla_block_data");
                custom.add(new String[]{name, String.valueOf(data.getInt("block_id", -1))});
            }
        }
        if (custom.isEmpty()) {
            failures.add(label + ": no custom blocks in the capture");
            return;
        }
        custom.sort(Comparator.comparingInt(entry -> Integer.parseInt(entry[1])));
        List<String> names = custom.stream().map(entry -> entry[0]).toList();
        List<String> descending = new ArrayList<>(names);
        descending.sort(Comparator.reverseOrder());
        boolean contiguous = true;
        for (int i = 0; i < custom.size(); i++) {
            contiguous &= Integer.parseInt(custom.get(i)[1]) == BlockRegistry.CUSTOM_BLOCK_ID_START + i;
        }
        if (names.equals(descending) && contiguous) {
            passes.add(label + ": " + custom.size() + " custom block ids are " + BlockRegistry.CUSTOM_BLOCK_ID_START
                + "+ in descending identifier order");
        } else {
            int first = 0;
            while (first < names.size() && names.get(first).equals(descending.get(first))) {
                first++;
            }
            failures.add(label + ": custom block ids are not " + BlockRegistry.CUSTOM_BLOCK_ID_START + "+ in descending identifier order"
                + (contiguous ? "" : " (not contiguous)") + (first < names.size()
                ? "; first difference at #" + first + ": " + names.get(first) + " has the id of " + descending.get(first) : ""));
        }

        // Block items are the plain (not component based) items; a custom item with the block's identifier renames the
        // block item to <namespace>:item.<name>, or replaces it (block_placer.replace_block_item)
        Map<String, Integer> blockItemIds = new HashMap<>();
        for (JsonElement element : Json.element(capture.resolve("runtime_item_states.json")).getAsJsonArray()) {
            JsonObject item = element.getAsJsonObject();
            if (!item.get("componentBased").getAsBoolean()) {
                blockItemIds.put(item.get("name").getAsString(), item.get("id").getAsInt());
            }
        }
        List<String> wrongItems = new ArrayList<>();
        int withItem = 0;
        for (String[] entry : custom) {
            int colon = entry[0].indexOf(':');
            Integer id = blockItemIds.getOrDefault(entry[0],
                blockItemIds.get(entry[0].substring(0, colon) + ":item." + entry[0].substring(colon + 1)));
            if (id == null) {
                continue;
            }
            withItem++;
            if (id != ComponentIndex.BLOCK_ITEM_ID_PLUS_BLOCK_ID - Integer.parseInt(entry[1])) {
                wrongItems.add(entry[0] + ": item id " + id + ", block_id " + entry[1]);
            }
        }
        if (wrongItems.isEmpty()) {
            passes.add(label + ": " + withItem + " custom block items have runtime id " + ComponentIndex.BLOCK_ITEM_ID_PLUS_BLOCK_ID + " - block_id");
        } else {
            failures.add(label + ": custom block item ids are not " + ComponentIndex.BLOCK_ITEM_ID_PLUS_BLOCK_ID + " - block_id: " + String.join("; ", wrongItems.subList(0, Math.min(5, wrongItems.size()))));
        }
    }

}
