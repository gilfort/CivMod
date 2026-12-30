package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.logistics.Pickups;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;
import com.gilfort.civmod.settlement.TimeWindow;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for a time window that closes during work (#548, vault {@code Systems/Jobs.md}): the current step is finished,
 * then delivered; the claim is released also in catch-up; a Pantry gives no food to somebody who was already on the way.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class WindowCloseGameTests {

    private static final Optional<TimeWindow> CLOSED_NOW = Optional.of(new TimeWindow(15, 20));

    private WindowCloseGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "time_window_craft", WindowCloseGameTests::craft);
            register(helper, "time_window_collect", WindowCloseGameTests::collect);
            register(helper, "time_window_meal", WindowCloseGameTests::meal);
            register(helper, "time_window_after_work", WindowCloseGameTests::afterWork);
            register(helper, "time_window_claim", WindowCloseGameTests::claim);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** Test places are spread over the world and the terrain below them varies: an own floor to walk on. */
    private static void floor(GameTestHelper helper) {
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 9; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                for (int y = 1; y < 4; y++) {
                    helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                }
            }
        }
    }

    private static void close(GameTestHelper helper, Settler settler, BlockPos jobBlock) {
        helper.assertTrue(SettlementWorld.setJobWindow(helper.getLevel(), settler, jobBlock, CLOSED_NOW), "Window set");
    }

    private static void release(GameTestHelper helper, List<long[]> forced) {
        forced.forEach(chunk -> helper.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false));
    }

    private record Order(BlockPos clerk, BlockPos craft, Settlement settlement, Request request, Settler settler) {
    }

    /** A Craftsperson with planks in its collect inventory and a request of the Clerk for sticks. */
    private static Order sticks(GameTestHelper helper, int sticks) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ClerkGameTests.clerkWithStorage(helper);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        BlockPos craft = CraftspersonGameTests.craftsperson(helper, new BlockPos(1, 1, 5));
        CraftspersonGameTests.placeTable(helper, new BlockPos(4, 1, 6));
        CraftspersonGameTests.define(helper, craft, 0, Items.STICK);
        Container collect = (Container) level.getBlockEntity(craft);
        for (int slot = 0; slot < collect.getContainerSize(); slot++) {
            collect.setItem(slot, new ItemStack(Items.OAK_PLANKS, 64));
        }
        Request request = Requests.post(data, settlement, ItemKey.of(Items.STICK), sticks, Optional.of(clerk), Optional.empty());
        Settler settler = CraftspersonGameTests.craftsperson(helper, craft, new BlockPos(2, 1, 7), "Cora");
        return new Order(clerk, craft, settlement, request, settler);
    }

    private static int buffered(Order order) {
        return order.settler().getWork().buffer(order.craft()).stacks().stream().filter(stack -> stack.is(Items.STICK))
                .mapToInt(ItemStack::getCount).sum();
    }

    /** The window closes while a craft runs: it is finished and everything made goes to the requesting Clerk. */
    private static void craft(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        floor(helper);
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Order order = sticks(helper, 64);
        order.settler().setNoAi(false);
        Container clerkSlots = ClerkGameTests.store(level, order.clerk());
        int[] made = new int[1];
        helper.succeedWhen(() -> {
            if (made[0] == 0) {
                made[0] = buffered(order);
                helper.assertTrue(made[0] > 0, "Nothing crafted yet: " + order.settler().getWork().status(order.craft()));
                // The next execution has started with the end of the first.
                close(helper, order.settler(), order.craft());
            }
            int delivered = clerkSlots.countItem(Items.STICK);
            helper.assertTrue(delivered >= made[0] + 4, "The running craft finished and was delivered: " + delivered + " after " + made[0]
                    + ", buffer " + order.settler().getWork().buffer(order.craft()).stacks());
            helper.assertTrue(delivered < 64, "No further crafts: " + delivered);
            Request left = Requests.get(order.settlement(), order.request().id()).orElseThrow();
            helper.assertTrue(left.claimOf(order.settler().getUUID()).isEmpty(), "Claim released: " + left);
            order.settler().discard();
            release(helper, forced);
        });
    }

    /** Catch-up: a round cut by the window keeps no claim on its request. */
    private static void claim(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Order order = sticks(helper, 4000);
        helper.assertTrue(SettlementWorld.setJobWindow(level, order.settler(), order.craft(), Optional.of(new TimeWindow(6, 8))), "Window set");
        CraftspersonGameTests.catchUp(level, order.settler(), 6000L);
        Request left = Requests.get(order.settlement(), order.request().id()).orElseThrow();
        helper.assertTrue(left.claimOf(order.settler().getUUID()).isEmpty(), "Claim released at 08:00: " + left);
        order.settler().discard();
        helper.succeed();
    }

    /** The window closes on the way to a source: the Deliveryman collects there, delivers and leaves the other source. */
    private static void collect(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        floor(helper);
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        TestSettlements.setBlock(helper, new BlockPos(1, 1, 1), ModBlocks.CLERK_BLOCK.get());
        BlockPos warehouse = helper.absolutePos(new BlockPos(1, 1, 1));
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(warehouse).orElseThrow();
        // The Warehouse's store is a linked chest.
        BlockPos chest = new BlockPos(1, 1, 3);
        helper.setBlock(chest, Blocks.CHEST);
        helper.assertTrue(JobAssignments.cycleClerkPoint(data, warehouse, helper.absolutePos(chest), true, false, Direction.NORTH)
                == JobAssignments.PointResult.STORAGE, "Chest linked");
        List<BlockPos> sources = List.of(new BlockPos(7, 1, 1), new BlockPos(7, 1, 7)).stream().map(relative -> {
            TestSettlements.setBlock(helper, relative, ModBlocks.LUMBERJACK_BLOCK.get());
            BlockPos pos = helper.absolutePos(relative);
            ((Container) level.getBlockEntity(pos)).setItem(0, new ItemStack(Items.OAK_LOG, 64));
            Pickups.delivered(level, JobBlockSite.at(level, pos).orElseThrow(), true);
            return pos;
        }).toList();
        Settler dora = ClerkGameTests.settler(helper, new BlockPos(2, 1, 4), data, settlement);
        dora.getFood().setMorningDay(Math.floorDiv(level.getOverworldClockTime(), 24000L));
        ResultDeliveryGameTests.deliveryman(helper, warehouse, dora.getUUID());
        dora.addJob(new SettlerJob(ModJobs.DELIVERYMAN.get(), warehouse));
        dora.setNoAi(false);
        dora.getWork().decideNow(level);
        helper.assertTrue(dora.getWork().status(warehouse) == JobStatus.COLLECTING, "On the way: " + dora.getWork().status(warehouse));
        close(helper, dora, warehouse);
        helper.succeedWhen(() -> {
            long stored = ((Container) level.getBlockEntity(helper.absolutePos(chest))).countItem(Items.OAK_LOG);
            helper.assertTrue(stored == 64, "One source delivered: " + stored + ", " + dora.getWork().status(warehouse));
            int left = sources.stream().mapToInt(pos -> ((Container) level.getBlockEntity(pos)).countItem(Items.OAK_LOG)).sum();
            helper.assertTrue(left == 64, "The other source is left: " + left);
            TestAssignments.unassign(data, warehouse);
            dora.discard();
            release(helper, forced);
        });
    }

    /** Somebody walking to the Pantry when its Host's window closes gets no food there. */
    private static void meal(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        floor(helper);
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        BlockPos relative = new BlockPos(7, 1, 7);
        TestSettlements.setBlock(helper, relative, ModBlocks.PANTRY_BLOCK.get());
        BlockPos pantry = helper.absolutePos(relative);
        Container food = (Container) level.getBlockEntity(pantry);
        food.setItem(0, new ItemStack(Items.BREAD, 16));
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(pantry).orElseThrow();
        Settler host = ClerkGameTests.settler(helper, new BlockPos(6, 1, 3), data, settlement);
        helper.assertTrue(SettlementWorld.assign(level, pantry, host, ModJobs.TAVERN_HOST.get()) == JobAssignments.AssignResult.OK, "Tavern Host");
        Settler guest = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 spawn = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(1, 1, 1)));
        guest.snapTo(spawn.x, spawn.y, spawn.z, 0.0F, 0.0F);
        level.addFreshEntity(guest);
        guest.joinSettlement(data, settlement);
        guest.getFood().setLevel(5);
        guest.getWork().decideNow(level);
        close(helper, host, pantry);
        boolean[] arrived = new boolean[1];
        helper.onEachTick(() -> arrived[0] |= guest.blockPosition().distSqr(pantry) <= 8.0);
        helper.runAfterDelay(300L, () -> {
            helper.assertTrue(arrived[0], "Walked to the Pantry: " + helper.relativePos(guest.blockPosition()));
            helper.assertTrue(food.countItem(Items.BREAD) == 16 && guest.getFood().level() == 5,
                    "Served outside the window: " + food.countItem(Items.BREAD) + " bread, food " + guest.getFood().level());
            SettlementWorld.unassignAll(level, host);
            host.discard();
            guest.discard();
            release(helper, forced);
            helper.succeed();
        });
    }

    /** After work a job outside its window stays marked (the environment's clock stands after the end of work). */
    private static void afterWork(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = CatchUpGameTests.lumberjack(helper, forced);
        BlockPos jobBlock = settler.getJobs().getFirst().jobBlock();
        helper.assertTrue(SettlementWorld.setJobWindow(level, settler, jobBlock, Optional.of(new TimeWindow(6, 12))), "Window set");
        settler.getWork().decideNow(level);
        JobStatus status = SettlerInfo.of(settler).jobStates().getFirst().status();
        helper.assertTrue(status == JobStatus.OUTSIDE_HOURS, "Still marked after work: " + status);
        SettlementWorld.unassignAll(level, settler);
        settler.discard();
        release(helper, forced);
        helper.succeed();
    }
}
