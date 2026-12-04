package dev.opencollab.paletter;

import dev.opencollab.paletter.behaviour.BehaviourGroup;
import dev.opencollab.paletter.behaviour.BehaviourKey;
import dev.opencollab.paletter.behaviour.BlockBehaviour;
import dev.opencollab.paletter.behaviour.BlockShape;
import dev.opencollab.paletter.behaviour.BlockValues;
import dev.opencollab.paletter.behaviour.ItemBehaviour;
import dev.opencollab.paletter.block.CustomBlock;
import dev.opencollab.paletter.block.component.Friction;
import dev.opencollab.paletter.data.DataVersion;
import dev.opencollab.paletter.vanilla.BedrockBlocks;
import dev.opencollab.paletter.vanilla.BedrockItems;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link Paletter.Builder#behaviour(BehaviourGroup...)}: a Paletter builds the values of the groups it loads when it compiles
 * (an extension when it is made), never another group, and a key of another group throws, naming the group.
 */
class BehaviourGroupsTest {
    private static Paletter newest(BehaviourGroup... groups) {
        DataVersion newest = Paletter.bundledVersions().getLast();
        return Paletter.builder().versions(newest::equals).behaviour(groups).build();
    }

    @Test
    void everyKeyIsInAGroupAndEveryGroupHasKeys() {
        List<BehaviourKey<?>> keys = new ArrayList<>(BlockBehaviour.keys());
        keys.addAll(ItemBehaviour.keys());
        EnumSet<BehaviourGroup> used = EnumSet.noneOf(BehaviourGroup.class);
        keys.forEach(key -> used.add(key.group()));
        assertEquals(EnumSet.allOf(BehaviourGroup.class), used);
    }

    @Test
    void onlyTheLoadedGroupsAreBuiltAndAnotherGroupThrows() {
        Paletter paletter = newest(BehaviourGroup.SHAPES, BehaviourGroup.MINING);
        Palette palette = paletter.palette(paletter.newest().protocolVersion());
        // built when compiled, and only those groups (loaded() also checks that the other columns are not built)
        assertTrue(palette.loadedEagerly(true));

        BlockValues stone = palette.resolve(BedrockBlocks.STONE.defaultState()).behaviour();
        assertEquals(BlockShape.FULL_CUBE, stone.get(BlockBehaviour.COLLISION_SHAPE));
        assertEquals(1.5f, stone.get(BlockBehaviour.DESTROY_TIME));

        IllegalStateException friction = assertThrows(IllegalStateException.class, () -> stone.get(BlockBehaviour.FRICTION));
        assertTrue(friction.getMessage().contains("MOVEMENT"), friction.getMessage());
        assertThrows(IllegalStateException.class, () -> stone.getOrElse(BlockBehaviour.FRICTION, 0.6f));
        assertThrows(IllegalStateException.class, () -> stone.has(BlockBehaviour.FRICTION));
        assertThrows(IllegalStateException.class, () -> stone.explain(BlockBehaviour.FRICTION));
        IllegalStateException stack = assertThrows(IllegalStateException.class,
            () -> palette.resolve(BedrockItems.APPLE).behaviour().get(ItemBehaviour.MAX_STACK_SIZE));
        assertTrue(stack.getMessage().contains("ITEM"), stack.getMessage());
        // asking did not build the other group
        assertTrue(palette.loadedEagerly(true));
    }

    @Test
    void anExtensionBuildsTheLoadedGroupsOfItsOwnStatesWhenItIsMade() {
        Paletter paletter = newest(BehaviourGroup.MOVEMENT);
        Palette base = paletter.palette(paletter.newest().protocolVersion());
        Palette extended = base.extend(PaletteLayer.builder("session")
            .block(CustomBlock.builder("groups:slippery").component(Friction.of(0.1f)).build()).build());
        assertTrue(extended.behaviour().loaded(), "the extension's own columns of MOVEMENT, and no other");
        int slippery = extended.blocks().block("groups:slippery").defaultState().getRuntimeId();
        assertEquals(0.9f, extended.resolveBlock(slippery).behaviour().get(BlockBehaviour.FRICTION), 1e-6f);
        assertThrows(IllegalStateException.class, () -> extended.resolve(BedrockBlocks.STONE.defaultState()).behaviour()
            .get(BlockBehaviour.DESTROY_TIME));
    }

    @Test
    void noGroupIsBehaviourOff() {
        Paletter paletter = newest();
        Palette palette = paletter.palette(paletter.newest().protocolVersion());
        IllegalStateException off = assertThrows(IllegalStateException.class,
            () -> palette.resolve(BedrockBlocks.STONE.defaultState()).behaviour().get(BlockBehaviour.FRICTION));
        assertTrue(off.getMessage().contains("switched off"), off.getMessage());
    }
}
