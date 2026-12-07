package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.SettlementLanternBlock;
import com.gilfort.civmod.block.SettlementLanternBlockEntity;
import com.gilfort.civmod.npc.SettlerBeds;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.ExtensionBlock;
import com.gilfort.civmod.settlement.Hearths;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementOutline;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Settlement Lantern as a block in the world: it behaves like a vanilla lantern, shows whether it is
 * connected and stops natural monster spawns while it is (vault {@code Systems/Settlement.md}).
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class LanternWorldGameTests {

    /** Where the Center Block of the test settlement stands above; its circle reaches 25 blocks around. */
    private static final BlockPos ANCHOR = new BlockPos(1, 1, 1);
    private static final BlockPos LANTERN = new BlockPos(3, 2, 3);

    private LanternWorldGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "lantern_block_like_vanilla", LanternWorldGameTests::likeVanilla);
            register(helper, "lantern_block_shows_connection", LanternWorldGameTests::showsConnection);
            register(helper, "lantern_stops_natural_spawns", LanternWorldGameTests::stopsNaturalSpawns);
            register(helper, "lantern_unconnected_does_not_protect", LanternWorldGameTests::unconnectedDoesNotProtect);
            register(helper, "lantern_border_in_world", LanternWorldGameTests::borderInWorld);
            register(helper, "lantern_searches_its_chunks_for_hearths", LanternWorldGameTests::hearths);
            register(helper, "lantern_recipe", LanternWorldGameTests::recipe);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    private static BlockState lantern() {
        return ModBlocks.SETTLEMENT_LANTERN.get().defaultBlockState();
    }

    private static ExtensionBlock recorded(GameTestHelper helper, BlockPos relative) {
        return SettlementData.get(helper.getLevel()).extensionAt(helper.absolutePos(relative)).orElse(null);
    }

    private static void standingLantern(GameTestHelper helper, BlockPos relative) {
        helper.setBlock(relative.below(), Blocks.STONE);
        helper.setBlock(relative, lantern());
    }

    /** Standing and hanging, a light of 15, and without its support it drops and is forgotten. */
    private static void likeVanilla(GameTestHelper helper) {
        TestSettlements.center(helper.getLevel(), helper.absolutePos(ANCHOR));
        standingLantern(helper, LANTERN);
        helper.assertTrue(recorded(helper, LANTERN) != null && recorded(helper, LANTERN).connected(), "Joined the settlement");
        helper.assertTrue(helper.getBlockState(LANTERN).getLightEmission(helper.getLevel(), helper.absolutePos(LANTERN)) == 15, "Light");

        BlockPos hanging = new BlockPos(5, 2, 3);
        helper.setBlock(hanging.above(), Blocks.STONE);
        helper.setBlock(hanging, lantern().setValue(SettlementLanternBlock.HANGING, true).setValue(SettlementLanternBlock.WATERLOGGED, true));
        helper.assertTrue(recorded(helper, hanging) != null, "A hanging one counts too");

        helper.destroyBlock(LANTERN.below());
        helper.runAfterDelay(2, () -> {
            helper.assertBlockPresent(Blocks.AIR, LANTERN);
            helper.assertItemEntityPresent(ModItems.SETTLEMENT_LANTERN.get(), LANTERN, 2.0);
            helper.assertTrue(recorded(helper, LANTERN) == null, "Forgotten");
            helper.destroyBlock(hanging);
            helper.assertTrue(recorded(helper, hanging) == null, "Forgotten as well");
            helper.succeed();
        });
    }

    /** Out of reach it is marked unconnected; once the chain gets there the mark goes. */
    private static void showsConnection(GameTestHelper helper) {
        TestSettlements.center(helper.getLevel(), helper.absolutePos(ANCHOR));
        BlockPos far = new BlockPos(1, 2, 36);
        BlockPos first = new BlockPos(1, 2, 25);
        BlockPos second = new BlockPos(1, 2, 32);
        standingLantern(helper, far);
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(helper.getBlockEntity(far, SettlementLanternBlockEntity.class).isUnconnected(), "Marked");
            standingLantern(helper, first);
            standingLantern(helper, second);
            helper.assertFalse(helper.getBlockEntity(far, SettlementLanternBlockEntity.class).isUnconnected(), "The mark is gone");
            helper.destroyBlock(first);
            helper.assertTrue(helper.getBlockEntity(far, SettlementLanternBlockEntity.class).isUnconnected()
                    && helper.getBlockEntity(second, SettlementLanternBlockEntity.class).isUnconnected(), "The chain broke");
            helper.destroyBlock(second);
            helper.destroyBlock(far);
            helper.succeed();
        });
    }

    private static boolean placementAllowed(ServerLevel level, EntityType<?> type, BlockPos pos, EntitySpawnReason reason) {
        return EventHooks.checkSpawnPlacements(type, level, reason, pos, level.getRandom(), true);
    }

    /** What a spawner of vanilla or a mod does with a new mob, without adding it to the world. */
    private static boolean cancelled(ServerLevel level, EntityType<? extends Mob> type, BlockPos pos, EntitySpawnReason reason) {
        Mob mob = type.create(level, reason);
        mob.snapTo(pos, 0.0F, 0.0F);
        EventHooks.finalizeMobSpawn(mob, level, level.getCurrentDifficultyAt(pos), reason, null);
        return mob.isSpawnCancelled();
    }

    /** Monsters do not spawn by themselves within 10 blocks, over the full height; spawners, raids, eggs and commands work. */
    private static void stopsNaturalSpawns(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TestSettlements.center(level, helper.absolutePos(ANCHOR));
        standingLantern(helper, LANTERN);
        BlockPos pos = helper.absolutePos(LANTERN);

        for (EntityType<?> monster : new EntityType<?>[] {EntityTypes.ZOMBIE, EntityTypes.ENDERMAN, EntityTypes.ZOMBIFIED_PIGLIN}) {
            helper.assertFalse(placementAllowed(level, monster, pos.east(10), EntitySpawnReason.NATURAL), "Stopped: " + monster);
        }
        helper.assertFalse(placementAllowed(level, EntityTypes.ZOMBIE, pos.west(10).above(60), EntitySpawnReason.NATURAL), "High above");
        helper.assertTrue(placementAllowed(level, EntityTypes.ZOMBIE, pos.east(11), EntitySpawnReason.NATURAL), "11 blocks away");
        helper.assertTrue(placementAllowed(level, EntityTypes.SHEEP, pos, EntitySpawnReason.NATURAL), "Animals spawn");
        helper.assertTrue(placementAllowed(level, EntityTypes.ZOMBIE, pos, EntitySpawnReason.SPAWNER), "Spawners work");
        helper.assertTrue(placementAllowed(level, EntityTypes.ZOMBIE, pos, EntitySpawnReason.TRIAL_SPAWNER), "Trial spawners work");

        // Patrols and phantoms ask for no placement; they are stopped when their spawn is finalized.
        helper.assertTrue(cancelled(level, EntityTypes.PILLAGER, pos.east(3), EntitySpawnReason.PATROL), "Patrol");
        helper.assertTrue(cancelled(level, EntityTypes.PHANTOM, pos.above(25), EntitySpawnReason.NATURAL), "Phantom");
        helper.assertFalse(cancelled(level, EntityTypes.PILLAGER, pos, EntitySpawnReason.EVENT), "Raid");
        helper.assertFalse(cancelled(level, EntityTypes.ZOMBIE, pos, EntitySpawnReason.SPAWN_ITEM_USE), "Spawn egg");
        helper.assertFalse(cancelled(level, EntityTypes.ZOMBIE, pos, EntitySpawnReason.COMMAND), "Command");
        helper.assertFalse(cancelled(level, EntityTypes.PILLAGER, pos.east(11), EntitySpawnReason.PATROL), "A patrol further out");

        helper.destroyBlock(LANTERN);
        helper.assertTrue(placementAllowed(level, EntityTypes.ZOMBIE, pos, EntitySpawnReason.NATURAL), "Gone with the lantern");
        helper.succeed();
    }

    /** A place only the lantern at {@link #STREET} covers: 29 blocks from the center, 5 from the lantern. */
    private static final BlockPos BEYOND = new BlockPos(1, 2, 30);
    private static final BlockPos STREET = new BlockPos(1, 2, 25);

    /** Mob explosions break nothing, a bed is free to take and the outline shows the circle; holding the item shows it. */
    private static void borderInWorld(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TestSettlements.center(level, helper.absolutePos(ANCHOR));
        standingLantern(helper, STREET);
        Settlement settlement = SettlementData.get(level).extensionSettlement(helper.absolutePos(STREET)).orElseThrow();

        BlockPos head = BEYOND.east(2);
        helper.setBlock(head.below(), Blocks.STONE);
        helper.setBlock(head.south().below(), Blocks.STONE);
        BlockState bed = Blocks.BED.red().defaultBlockState().setValue(BedBlock.FACING, Direction.NORTH);
        helper.setBlock(head.south(), bed.setValue(BedBlock.PART, BedPart.FOOT));
        helper.setBlock(head, bed.setValue(BedBlock.PART, BedPart.HEAD));
        helper.setBlock(BEYOND.below(), Blocks.DIRT);

        var outline = TestSettlements.outline(level, helper.absolutePos(STREET));
        helper.assertTrue(outline.stream().anyMatch(circle -> circle.pos().equals(helper.absolutePos(STREET)) && circle.radius() == 7),
                "In the outline: " + outline);
        helper.assertTrue(SettlementOutline.showsOutline(ModItems.SETTLEMENT_LANTERN.get().getDefaultInstance()), "Held lantern");
        helper.assertFalse(SettlementOutline.showsOutline(Items.LANTERN.getDefaultInstance()), "A vanilla lantern shows nothing");
        helper.assertFalse(SettlementOutline.isJobBlockItem(ModItems.SETTLEMENT_LANTERN.get().getDefaultInstance()), "No job level");

        Vec3 blast = Vec3.atCenterOf(helper.absolutePos(BEYOND));
        level.explode(helper.spawn(EntityTypes.CREEPER, BEYOND.west()), blast.x, blast.y, blast.z, 3.0F, Level.ExplosionInteraction.MOB);
        helper.assertBlockPresent(Blocks.DIRT, BEYOND.below());

        helper.runAfterDelay(2, () -> {
            helper.assertTrue(SettlerBeds.freeBedsInSettlement(level, settlement, helper.absolutePos(ANCHOR)).contains(helper.absolutePos(head)),
                    "The bed is inside the border");
            helper.destroyBlock(STREET);
            helper.succeed();
        });
    }

    private static boolean knowsHearth(ServerLevel level, Settlement settlement, BlockPos pos) {
        return Hearths.of(level, settlement).contains(pos);
    }

    /** A new lantern finds the fires in its own circle and leaves the rest of the border alone. */
    private static void hearths(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TestSettlements.center(level, helper.absolutePos(ANCHOR));
        Settlement settlement = SettlementData.get(level).settlementContaining(helper.absolutePos(ANCHOR)).orElseThrow();
        Hearths.of(level, settlement);
        BlockPos outside = helper.absolutePos(BEYOND);
        // Placed without a neighbour update, so only a search of its chunk could find it.
        BlockPos unannounced = helper.absolutePos(new BlockPos(3, 2, 1));
        level.setBlock(unannounced, Blocks.CAMPFIRE.defaultBlockState(), Block.UPDATE_CLIENTS);
        helper.setBlock(BEYOND, Blocks.CAMPFIRE);
        helper.assertFalse(knowsHearth(level, settlement, outside), "Outside the border");

        standingLantern(helper, STREET);
        helper.assertTrue(knowsHearth(level, settlement, outside), "Inside the lantern's circle now");
        helper.assertFalse(knowsHearth(level, settlement, unannounced), "The rest of the border was not searched again");

        helper.destroyBlock(STREET);
        helper.assertFalse(knowsHearth(level, settlement, outside), "Outside again");
        level.removeBlock(unannounced, false);
        helper.succeed();
    }

    private static boolean crafts(ServerLevel level, ItemLike slabAbove, ItemLike slabBelow, ItemLike leftPane, ItemLike rightPane,
            ItemLike middle) {
        ItemStack nugget = new ItemStack(Items.GOLD_NUGGET);
        CraftingInput input = CraftingInput.of(3, 3, List.of(nugget, new ItemStack(slabAbove), nugget, new ItemStack(leftPane),
                new ItemStack(middle), new ItemStack(rightPane), nugget, new ItemStack(slabBelow), nugget));
        return level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, input, level)
                .map(recipe -> recipe.value().assemble(input))
                .filter(result -> result.is(ModItems.SETTLEMENT_LANTERN.get()) && result.getCount() == 1).isPresent();
    }

    /** Any stained pane, any cut copper slab, only the vanilla lantern in the middle. */
    private static void recipe(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ItemLike copper = Items.CUT_COPPER_SLAB.weathering().unaffected();
        ItemLike red = Items.STAINED_GLASS_PANE.red();
        ItemLike blue = Items.STAINED_GLASS_PANE.blue();
        helper.assertTrue(crafts(level, copper, copper, red, red, Items.LANTERN), "The plain case");
        helper.assertTrue(crafts(level, Items.CUT_COPPER_SLAB.waxed().oxidized(), Items.CUT_COPPER_SLAB.weathering().weathered(), red, blue, Items.LANTERN),
                "Mixed colours, any oxidation, waxed or not");
        helper.assertFalse(crafts(level, copper, copper, Items.GLASS_PANE, red, Items.LANTERN), "A clear pane");
        helper.assertFalse(crafts(level, copper, copper, red, red, Items.SOUL_LANTERN), "A soul lantern");
        helper.succeed();
    }

    /** A lantern without a settlement chain is no anti-monster torch. */
    private static void unconnectedDoesNotProtect(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        standingLantern(helper, LANTERN);
        helper.assertTrue(recorded(helper, LANTERN) != null && !recorded(helper, LANTERN).connected(), "Unconnected");
        helper.assertTrue(placementAllowed(level, EntityTypes.ZOMBIE, helper.absolutePos(LANTERN), EntitySpawnReason.NATURAL), "No protection");
        helper.destroyBlock(LANTERN);
        helper.succeed();
    }
}
