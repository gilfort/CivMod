package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.DeliverySlip;
import com.gilfort.civmod.logistics.DeliverySlip.Variant;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Pickups;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for Delivery Slips in catch-up (#561): each slip is visited once per caught-up hour on the real containers, in
 * the live order, with automatic tasks on or off, and without loading a chunk.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class SlipCatchUpGameTests {

    /** A Deliveryman at skill level 1 carries 9 stacks. */
    private static final int CARRY = 9 * 64;

    private SlipCatchUpGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "slip_catch_up_once_per_hour", SlipCatchUpGameTests::oncePerHour);
            register(helper, "slip_catch_up_order", SlipCatchUpGameTests::order);
            register(helper, "slip_catch_up_auto_off", SlipCatchUpGameTests::autoOff);
            register(helper, "slip_catch_up_unloaded", SlipCatchUpGameTests::unloaded);
            register(helper, "slip_catch_up_carry_over", SlipCatchUpGameTests::carryOver);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- tests

    /** One visit per slip and hour: a source with more than a load is emptied one load per caught-up hour. */
    private static void oncePerHour(GameTestHelper helper) {
        Layout layout = Layout.of(helper);
        BlockPos source = chest(helper, 3, 5);
        BlockPos target = chest(helper, 5, 5);
        fill(helper, source, Items.BREAD, 27);
        layout.slip(0, source, List.of(target), Items.BREAD);

        layout.catchUp(2, 3);
        helper.assertTrue(count(helper, target, Items.BREAD) == CARRY, "One hour, one visit: " + count(helper, target, Items.BREAD));
        layout.catchUp(3, 5);
        helper.assertTrue(count(helper, target, Items.BREAD) == 3 * CARRY, "Two hours, two more visits: " + count(helper, target, Items.BREAD));
        helper.assertTrue(count(helper, source, Items.BREAD) == 0, "The source is emptied");
        helper.assertTrue(layout.exp() > 0, "EXP for the stacks brought");
        layout.remove();
        helper.succeed();
    }

    /**
     * The live order: an urgent automatic task first, then the slips by slot, then the other automatic tasks. All three
     * take from the drop-off of a Lumberjack that holds 20 stacks, so what each gets tells the order.
     */
    private static void order(GameTestHelper helper) {
        Layout layout = Layout.of(helper);
        TestSettlements.setBlock(helper, new BlockPos(1, 1, 5), ModBlocks.LUMBERJACK_BLOCK.get());
        BlockPos dropOff = helper.absolutePos(new BlockPos(1, 1, 5));
        BlockPos first = chest(helper, 3, 5);
        BlockPos second = chest(helper, 5, 5);
        fill(helper, dropOff, Items.OAK_LOG, 20);
        layout.slip(2, dropOff, List.of(first), Items.OAK_LOG);
        layout.slip(5, dropOff, List.of(second), Items.OAK_LOG);
        Pickups.delivered(helper.getLevel(), JobBlockSite.at(helper.getLevel(), dropOff).orElseThrow(), true);

        layout.catchUp(2, 3);
        int stored = count(helper, layout.storage, Items.OAK_LOG);
        helper.assertTrue(stored == CARRY, "The urgent pickup goes first: " + stored);
        helper.assertTrue(count(helper, first, Items.OAK_LOG) == CARRY, "Then the lower slot: " + count(helper, first, Items.OAK_LOG));
        helper.assertTrue(count(helper, second, Items.OAK_LOG) == 2 * 64, "Then the next slot gets the rest: " + count(helper, second, Items.OAK_LOG));

        // The urgent pickup is still open; an hour with an empty drop-off closes it.
        layout.catchUp(3, 4);
        fill(helper, dropOff, Items.OAK_LOG, 20);
        Pickups.delivered(helper.getLevel(), JobBlockSite.at(helper.getLevel(), dropOff).orElseThrow(), false);
        layout.catchUp(4, 5);
        helper.assertTrue(count(helper, first, Items.OAK_LOG) == 2 * CARRY && count(helper, second, Items.OAK_LOG) == 2 * 64 + CARRY,
                "Without urgency the slips go before the pickup: " + count(helper, first, Items.OAK_LOG) + ", " + count(helper, second, Items.OAK_LOG));
        helper.assertTrue(count(helper, layout.storage, Items.OAK_LOG) == CARRY + 2 * 64, "The pickup gets what is left: "
                + count(helper, layout.storage, Items.OAK_LOG));
        layout.remove();
        helper.succeed();
    }

    /** With "Auto" off the slips are worked in catch-up and the automatic tasks are left alone. */
    private static void autoOff(GameTestHelper helper) {
        Layout layout = Layout.of(helper);
        TestSettlements.setBlock(helper, new BlockPos(1, 1, 5), ModBlocks.LUMBERJACK_BLOCK.get());
        BlockPos dropOff = helper.absolutePos(new BlockPos(1, 1, 5));
        BlockPos source = chest(helper, 3, 5);
        BlockPos target = chest(helper, 5, 5);
        fill(helper, dropOff, Items.OAK_LOG, 4);
        fill(helper, source, Items.BREAD, 4);
        layout.slip(0, source, List.of(target), Items.BREAD);
        Pickups.delivered(helper.getLevel(), JobBlockSite.at(helper.getLevel(), dropOff).orElseThrow(), true);
        layout.dora.setJobAuto(layout.warehouse, false);

        layout.catchUp(2, 3);
        helper.assertTrue(count(helper, target, Items.BREAD) == 4 * 64, "The slip is worked: " + count(helper, target, Items.BREAD));
        helper.assertTrue(count(helper, dropOff, Items.OAK_LOG) == 4 * 64, "The pickup stays, urgent or not");
        layout.remove();
        helper.succeed();
    }

    /** A source or target in an unloaded chunk is left out; nothing loads it, the loaded targets are served. */
    private static void unloaded(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Layout layout = Layout.of(helper);
        BlockPos source = chest(helper, 3, 5);
        BlockPos target = chest(helper, 5, 5);
        BlockPos far = layout.warehouse.east(10_000);
        fill(helper, source, Items.BREAD, 4);
        helper.assertTrue(!level.isLoaded(far), "The far chunk is not loaded");
        layout.slip(0, far, List.of(target), Items.BREAD);
        layout.slip(1, source, List.of(far.south(), target), Items.BREAD);

        layout.catchUp(2, 4);
        helper.assertTrue(count(helper, target, Items.BREAD) == 4 * 64, "The loaded target is served: " + count(helper, target, Items.BREAD));
        helper.assertTrue(!level.isLoaded(far) && !level.isLoaded(far.south()), "Catch-up loads no chunk");
        layout.remove();
        helper.succeed();
    }

    /**
     * A trip longer than an hour's work time uses several caught-up hours and moves its items when it arrives; the slip
     * behind it is served with the time left. A trip still under way at the end of the run moves nothing.
     */
    private static void carryOver(GameTestHelper helper) {
        Layout layout = Layout.of(helper);
        // 170 blocks up: inside the test's own chunks, and a trip of about two work hours.
        BlockPos farSource = chest(helper, 3, 170, 5);
        BlockPos farTarget = chest(helper, 5, 5);
        BlockPos nearSource = chest(helper, 3, 3);
        BlockPos nearTarget = chest(helper, 5, 3);
        fill(helper, farSource, Items.BREAD, 4);
        fill(helper, nearSource, Items.OAK_LOG, 4);
        layout.slip(0, farSource, List.of(farTarget), Items.BREAD);
        layout.slip(1, nearSource, List.of(nearTarget), Items.OAK_LOG);

        layout.catchUp(2, 3);
        layout.catchUp(2, 3);
        helper.assertTrue(count(helper, farSource, Items.BREAD) == 4 * 64 && count(helper, farTarget, Items.BREAD) == 0,
                "An unfinished trip moves nothing, also not in a later run: " + count(helper, farTarget, Items.BREAD));
        layout.catchUp(2, 8);
        helper.assertTrue(count(helper, farTarget, Items.BREAD) == 4 * 64, "The long trip arrives: " + count(helper, farTarget, Items.BREAD));
        helper.assertTrue(count(helper, nearTarget, Items.OAK_LOG) == 4 * 64, "The later slip is served too: " + count(helper, nearTarget, Items.OAK_LOG));
        helper.getLevel().setBlockAndUpdate(farSource, Blocks.AIR.defaultBlockState());
        layout.remove();
        helper.succeed();
    }

    // ---------------------------------------------------------------- helpers

    /** A Warehouse with a linked storage chest and its Deliveryman. */
    private record Layout(GameTestHelper helper, BlockPos warehouse, BlockPos storage, Settler dora) {

        static Layout of(GameTestHelper helper) {
            BlockPos warehouse = ClerkGameTests.clerkWithStorage(helper);
            SettlementData data = SettlementData.get(helper.getLevel());
            Settlement settlement = data.settlementAt(warehouse).orElseThrow();
            Settler dora = ClerkGameTests.settler(helper, new BlockPos(2, 1, 3), data, settlement);
            dora.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.COOKED_BEEF, 64));
            helper.assertTrue(TestAssignments.assign(data, warehouse, dora.getUUID(), "Dora", settlement.id(), List.of(), ModJobs.DELIVERYMAN.get())
                    == JobAssignments.AssignResult.OK, "Deliveryman assigned");
            dora.addJob(new SettlerJob(ModJobs.DELIVERYMAN.get(), warehouse));
            return new Layout(helper, warehouse, helper.absolutePos(new BlockPos(4, 1, 1)), dora);
        }

        void slip(int slot, BlockPos source, List<BlockPos> targets, Item item) {
            ItemStack stack = new ItemStack(ModItems.DELIVERY_SLIP.get());
            stack.set(ModDataComponents.DELIVERY_SLIP.get(), new DeliverySlip(UUID.randomUUID(), Optional.of(source), targets, false,
                    List.of(ItemKey.of(item)), Variant.NEAREST, 0, 0, DeliverySlip.Status.OK));
            JobBlockSite.blockAt(helper.getLevel(), warehouse).orElseThrow().orders().setSlip(slot, stack);
        }

        /** Catches up the hours of yesterday from hour {@code from} (0 is 06:00) to before hour {@code to}. */
        void catchUp(int from, int to) {
            long yesterday = (DayClock.day(helper.getLevel().getOverworldClockTime()) - 1) * DayClock.DAY_TICKS;
            dora.getWork().setCatchUp(yesterday + from * DayClock.HOUR_TICKS, yesterday + to * DayClock.HOUR_TICKS);
            CatchUp.runNow(helper.getLevel(), List.of(dora));
        }

        double exp() {
            return dora.getSkills().get(ModJobs.DELIVERYMAN.get()).exp() + dora.getSkills().get(ModJobs.DELIVERYMAN.get()).level() - 1;
        }

        void remove() {
            TestAssignments.unassign(SettlementData.get(helper.getLevel()), warehouse);
            dora.discard();
        }
    }

    private static BlockPos chest(GameTestHelper helper, int x, int z) {
        return chest(helper, x, 1, z);
    }

    private static BlockPos chest(GameTestHelper helper, int x, int y, int z) {
        helper.setBlock(new BlockPos(x, y, z), Blocks.CHEST);
        return helper.absolutePos(new BlockPos(x, y, z));
    }

    private static void fill(GameTestHelper helper, BlockPos pos, Item item, int stacks) {
        Container container = (Container) helper.getLevel().getBlockEntity(pos);
        for (int slot = 0; slot < container.getContainerSize() && stacks > 0; slot++) {
            if (container.getItem(slot).isEmpty()) {
                container.setItem(slot, new ItemStack(item, 64));
                stacks--;
            }
        }
    }

    private static int count(GameTestHelper helper, BlockPos pos, Item item) {
        return ClerkStorage.stock(helper.getLevel(), pos, true).count(stack -> stack.is(item));
    }
}
