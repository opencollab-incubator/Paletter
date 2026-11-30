package dev.opencollab.paletter.internal.component;

import dev.opencollab.paletter.Palette;
import dev.opencollab.paletter.PaletteLayer;
import dev.opencollab.paletter.Paletter;
import dev.opencollab.paletter.block.component.BlockComponent;
import dev.opencollab.paletter.block.component.Climbable;
import dev.opencollab.paletter.block.component.Friction;
import dev.opencollab.paletter.internal.PaletteReportBuilder;
import dev.opencollab.paletter.item.CustomItem;
import dev.opencollab.paletter.item.component.AllowOffHand;
import dev.opencollab.paletter.item.component.ItemComponent;
import dev.opencollab.paletter.item.component.Wearable;
import org.cloudburstmc.nbt.NbtMap;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The experiment overlays of {@code data/model/mappings.json}: what BDS sends with a toggle on, which the encoders write only
 * when the palette enables the toggle. The values are those of the captures of BDS 1.26.70.26 without experiments and with
 * each toggle on ({@code data/bds/1.26.70.26/spec-experiments}).
 */
class ExperimentOverlayTest {
    private static final Paletter PREVIEWS = Paletter.builder().previews(true).build();

    private final PaletteReportBuilder report = new PaletteReportBuilder();

    private WireContext at(int protocol, String... toggles) {
        return WireContext.of(PREVIEWS.vanillaData(PREVIEWS.version(protocol)), report, "test").subject("test:thing").experiments(Set.of(toggles));
    }

    private static NbtMap itemProperties(WireContext ctx, ItemComponent... components) {
        WireNode out = new WireNode();
        ItemWire.envelope(ctx, out);
        for (ItemComponent component : components) {
            ItemWire.write(component, ctx, out);
        }
        return out.build().getCompound("item_properties");
    }

    private static NbtMap block(WireContext ctx, BlockComponent component) {
        WireNode out = new WireNode();
        BlockWire.write(component, ctx, out);
        return out.build();
    }

    @Test
    void offhandParityTurnsTheOffHandDefaultOn() {
        assertEquals((byte) 0, itemProperties(at(ComponentIndex.V26_70)).getByte("allow_off_hand"));
        assertEquals((byte) 1, itemProperties(at(ComponentIndex.V26_70, "offhand_parity")).getByte("allow_off_hand"));
        // 26.60 has no such toggle: its captures have no overlay
        assertEquals((byte) 0, itemProperties(at(ComponentIndex.V26_60, "offhand_parity")).getByte("allow_off_hand"));
    }

    @Test
    void aWearableArmorSlotFollowsTheToggleAndAnExplicitValueStaysAsSet() {
        Wearable head = Wearable.builder().slot(Wearable.Slot.SLOT_ARMOR_HEAD).build();
        Wearable offHand = Wearable.builder().slot(Wearable.Slot.SLOT_WEAPON_OFFHAND).build();
        assertEquals((byte) 0, itemProperties(at(ComponentIndex.V26_70), head).getByte("allow_off_hand"));
        assertEquals((byte) 1, itemProperties(at(ComponentIndex.V26_70, "offhand_parity"), head).getByte("allow_off_hand"));
        assertEquals((byte) 1, itemProperties(at(ComponentIndex.V26_70), offHand).getByte("allow_off_hand"));
        assertEquals((byte) 1, itemProperties(at(ComponentIndex.V26_70, "offhand_parity"), offHand).getByte("allow_off_hand"));
        assertEquals((byte) 0, itemProperties(at(ComponentIndex.V26_70, "offhand_parity"), AllowOffHand.of(false)).getByte("allow_off_hand"));
        assertEquals(1, itemProperties(at(ComponentIndex.V26_70, "offhand_parity"), head).getInt("max_stack_size"));
    }

    @Test
    void aComponentBdsTakesOnlyWithAToggleIsLeftOutWithoutIt() {
        Climbable climbable = Climbable.builder().canClimb(true).build();
        assertFalse(block(at(ComponentIndex.V26_70), climbable).containsKey("minecraft:climbable"));
        assertTrue(report.warnings().stream().anyMatch(w -> w.message().contains("upcoming_creator_features")), report.warnings().toString());
        assertEquals((byte) 1, block(at(ComponentIndex.V26_70, "upcoming_creator_features"), climbable).getCompound("minecraft:climbable")
            .getByte("can_climb"));
    }

    @Test
    void whatAToggleDoesNotChangeIsTheSameEitherWay() {
        java.util.Map<String, Object> without = new java.util.TreeMap<>(itemProperties(at(ComponentIndex.V26_70)));
        java.util.Map<String, Object> with = new java.util.TreeMap<>(itemProperties(at(ComponentIndex.V26_70, "offhand_parity")));
        without.remove("allow_off_hand");
        with.remove("allow_off_hand");
        assertEquals(without, with);
        Friction friction = Friction.of(0.5f);
        assertEquals(block(at(ComponentIndex.V26_70), friction), block(at(ComponentIndex.V26_70, "offhand_parity", "upcoming_creator_features"), friction));
    }

    @Test
    void aPaletteEncodesWithTheTogglesItEnables() {
        CustomItem item = CustomItem.builder("test:thing").build();
        Palette without = PREVIEWS.palette(ComponentIndex.V26_70).extend(PaletteLayer.builder("test").item(item).build());
        Palette with = Paletter.builder().previews(true).experiments("offhand_parity").build().palette(ComponentIndex.V26_70)
            .extend(PaletteLayer.builder("test").item(item).build());
        assertEquals(List.of(), without.experiments().stream().filter(toggle -> toggle.equals("offhand_parity")).toList());
        assertTrue(with.experiments().contains("offhand_parity"));
        assertEquals((byte) 0, without.items().getDefinition("test:thing").getComponentData().getCompound("components")
            .getCompound("item_properties").getByte("allow_off_hand"));
        assertEquals((byte) 1, with.items().getDefinition("test:thing").getComponentData().getCompound("components")
            .getCompound("item_properties").getByte("allow_off_hand"));
    }
}
