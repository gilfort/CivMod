package com.gilfort.civmod.gametest;

import static com.gilfort.civmod.gametest.BiomeBonusGameTests.fillBiome;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.improvement.SettlerImprovements;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementRules;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;
import com.gilfort.civmod.logistics.Pickups;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the walk speed of the biome at a Deliveryman's Clerk JobBlock (vault {@code Jobs/Deliveryman.md}), live and
 * in catch-up.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class DeliverymanBiomeGameTests {

    private static final double EPSILON = 1.0E-6;
    private static final double PLAINS_WALK_SPEED = 1.2;
    /** Brisk Step, tier 1: +3 %. */
    private static final double BRISK_STEP_TIER_1 = 1.03;

    private DeliverymanBiomeGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "deliveryman_walk_speed", DeliverymanBiomeGameTests::live);
            register(helper, "deliveryman_walk_speed_catch_up", DeliverymanBiomeGameTests::catchUp);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /**
     * A Clerk JobBlock in savanna with a linked chest, two Lumberjack drop-offs full of logs some blocks away and a
     * Deliveryman for them. Only the area of the Clerk JobBlock is savanna: that is the biome that counts.
     */
    private record Scene(GameTestHelper helper, SettlementData data, BlockPos warehouse, BlockPos storeChest, List<BlockPos> dropOffs,
            Settler dora, List<long[]> forced) {

        static Scene of(GameTestHelper helper, int distance) {
            ServerLevel level = helper.getLevel();
            // The JobBlock at x 1, z 1 may read the biome cell before 0 on either axis, so the fill starts before it.
            List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(BiomeBonusGameTests.BEFORE_AREA, 0, BiomeBonusGameTests.BEFORE_AREA),
                    new BlockPos(distance + 2, 0, 16));
            fillBiome(helper, new BlockPos(BiomeBonusGameTests.BEFORE_AREA, -4, BiomeBonusGameTests.BEFORE_AREA), new BlockPos(12, 8, 12), Biomes.SAVANNA);
            BlockPos warehouse = helper.absolutePos(new BlockPos(1, 1, 1));
            TestSettlements.setBlock(level, warehouse, ModBlocks.CLERK_BLOCK.get().defaultBlockState(), Block.UPDATE_ALL);
            SettlementData data = SettlementData.get(level);
            SettlementManager.setLevel(data, warehouse, SettlementRules.MAX_LEVEL, SettlementManager.Listener.NONE);
            BlockPos storeChest = warehouse.south();
            TestSettlements.setBlock(level, storeChest, Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
            helper.assertTrue(JobAssignments.cycleClerkPoint(data, warehouse, storeChest, true, false, Direction.NORTH)
                    == JobAssignments.PointResult.STORAGE, "Chest linked");
            List<BlockPos> dropOffs = List.of(warehouse.east(distance), warehouse.east(distance).south(3));
            for (BlockPos dropOff : dropOffs) {
                TestSettlements.setBlock(level, dropOff, ModBlocks.LUMBERJACK_BLOCK.get().defaultBlockState(), Block.UPDATE_ALL);
                Container inventory = (Container) level.getBlockEntity(dropOff);
                for (int i = 0; i < inventory.getContainerSize(); i++) {
                    inventory.setItem(i, new ItemStack(Items.OAK_LOG, 64));
                }
            }
            Settlement settlement = data.settlementAt(warehouse).orElseThrow();
            for (BlockPos dropOff : dropOffs) {
                helper.assertTrue(data.settlementAt(dropOff).filter(settlement::equals).isPresent(), "Same settlement");
                Pickups.delivered(level, JobBlockSite.at(level, dropOff).orElseThrow(), true);
            }
            Settler dora = ClerkGameTests.settler(helper, new BlockPos(2, 1, 3), data, settlement);
            dora.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.COOKED_BEEF, 64));
            helper.assertTrue(TestAssignments.assign(data, warehouse, dora.getUUID(), "Dora", settlement.id(), List.of(), ModJobs.DELIVERYMAN.get())
                    == JobAssignments.AssignResult.OK, "Deliveryman assigned");
            return new Scene(helper, data, warehouse, storeChest, dropOffs, dora, forced);
        }

        void hire() {
            dora.addJob(new SettlerJob(ModJobs.DELIVERYMAN.get(), warehouse));
        }

        void remove() {
            ServerLevel level = helper.getLevel();
            TestAssignments.unassign(data, warehouse);
            dora.discard();
            // The level-5 border must not reach JobBlocks of later tests.
            SettlementManager.setLevel(data, warehouse, SettlementRules.MIN_LEVEL, SettlementManager.Listener.NONE);
            dropOffs.forEach(dropOff -> level.setBlock(dropOff, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL));
            level.setBlock(storeChest, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(warehouse, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            fillBiome(helper, new BlockPos(BiomeBonusGameTests.BEFORE_AREA, -4, BiomeBonusGameTests.BEFORE_AREA), new BlockPos(12, 8, 12), Biomes.PLAINS);
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
        }
    }

    /**
     * While the Deliveryman job is the active one the settler walks 1.2 times as fast, on top of Brisk Step; without the
     * job it walks at its own speed again.
     */
    private static void live(GameTestHelper helper) {
        Scene scene = Scene.of(helper, 8);
        Settler dora = scene.dora();
        double own = dora.getAttributeValue(Attributes.MOVEMENT_SPEED);
        dora.setNoAi(false);
        scene.hire();
        helper.startSequence()
                .thenWaitUntil(() -> assertSpeed(helper, dora, own * PLAINS_WALK_SPEED))
                .thenExecute(() -> dora.getImprovements().set(ModJobs.DELIVERYMAN.get(), Improvements.BRISK_STEP,
                        new SettlerImprovements.Progress(1, 0, 0)))
                .thenWaitUntil(() -> assertSpeed(helper, dora, own * PLAINS_WALK_SPEED * BRISK_STEP_TIER_1))
                .thenExecute(() -> {
                    dora.removeJob(scene.warehouse());
                    helper.assertTrue(Math.abs(dora.getAttributeValue(Attributes.MOVEMENT_SPEED) - own) < EPSILON,
                            "No job, no bonus: " + dora.getAttributeValue(Attributes.MOVEMENT_SPEED));
                    scene.remove();
                })
                .thenSucceed();
    }

    private static void assertSpeed(GameTestHelper helper, Settler settler, double expected) {
        double speed = settler.getAttributeValue(Attributes.MOVEMENT_SPEED);
        helper.assertTrue(Math.abs(speed - expected) < EPSILON, "Walk speed " + speed + ", expected " + expected);
    }

    /**
     * Two sources 44 blocks away, each a trip of its own (a source is visited once an hour): a trip takes
     * 2 × 44 / (0.2 × 1.2) + 2 stops = 447 ticks, so both fit into one simulated hour of work. Without the bonus a trip takes
     * 520 ticks and only one fits (an hour has about 936 ticks of work).
     */
    private static void catchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Scene scene = Scene.of(helper, 44);
        scene.hire();
        long missed = Math.floorDiv(level.getOverworldClockTime(), 24000L) * 24000L - 24000L;
        scene.dora().getWork().setCatchUp(missed + 2000L, missed + 3000L);
        CatchUp.runNow(level, List.of(scene.dora()));
        int moved = ClerkStorage.stock(level, scene.warehouse(), true).count(stack -> stack.is(Items.OAK_LOG)) / 64;
        helper.assertTrue(moved == 18, "Two trips of 9 stacks in the hour, moved " + moved);
        scene.remove();
        helper.succeed();
    }
}
