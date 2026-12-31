package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Patterns;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TimeWindow;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for "specialists first" (#564, vault {@code Systems/Sub-Requests.md}): a generalist leaves a request to a free
 * settler with a higher job factor that can make it. The specialist is a Smith next to an anvil (1.2), the generalist a
 * Craftsperson (0.3); both have an iron pickaxe pattern.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class SpecialistGameTests {

    /** Work time of the previous workday each pass catches up. */
    private static final long WORK_TICKS = 4000L;

    private SpecialistGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "specialist_first", SpecialistGameTests::specialistFirst);
            register(helper, "specialist_without_station_extra", SpecialistGameTests::withoutStationExtra);
            register(helper, "specialist_busy", SpecialistGameTests::busy);
            register(helper, "specialist_outside_hours", SpecialistGameTests::outsideHours);
            register(helper, "specialist_not_loaded", SpecialistGameTests::notLoaded);
            register(helper, "specialist_cannot_make", SpecialistGameTests::cannotMake);
            register(helper, "specialist_lacked_inputs", SpecialistGameTests::lackedInputs);
            register(helper, "specialist_other_job_first", SpecialistGameTests::otherJobFirst);
            register(helper, "specialist_other_job_last", SpecialistGameTests::otherJobLast);
            register(helper, "specialist_catch_up", SpecialistGameTests::inCatchUp);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** A Clerk with the materials of one iron pickaxe, a Smith and a Craftsperson who can both make it, and the request. */
    private record Scene(GameTestHelper helper, SettlementData data, Settlement settlement, BlockPos clerk, BlockPos smithy, BlockPos workshop,
            Settler smith, Settler crafter) {

        static Scene build(GameTestHelper helper, boolean anvil) {
            return build(helper, anvil, List.of(new ItemStack(Items.IRON_INGOT, 3), new ItemStack(Items.STICK, 2)));
        }

        static Scene build(GameTestHelper helper, boolean anvil, List<ItemStack> stock) {
            ServerLevel level = helper.getLevel();
            BlockPos clerk = SubRequestGameTests.clerkWith(helper, stock);
            SettlementData data = SettlementData.get(level);
            Settlement settlement = data.settlementAt(clerk).orElseThrow();
            BlockPos smithy = SmithGameTests.smithy(helper, new BlockPos(1, 1, 5));
            helper.setBlock(new BlockPos(3, 1, 5), Blocks.SMITHING_TABLE);
            if (anvil) {
                helper.setBlock(new BlockPos(3, 1, 4), Blocks.ANVIL);
            }
            BlockPos workshop = CraftspersonGameTests.craftsperson(helper, new BlockPos(1, 1, 11));
            CraftspersonGameTests.placeTable(helper, new BlockPos(3, 1, 11));
            Settler smith = SubRequestGameTests.worker(helper, data, settlement, smithy, new BlockPos(2, 1, 7), "Sigrun", SmithGameTests.smith());
            Settler crafter = SubRequestGameTests.worker(helper, data, settlement, workshop, new BlockPos(2, 1, 9), "Carl",
                    CraftspersonGameTests.craftJob());
            helper.assertTrue(Patterns.setOutput(level, smithy, SmithGameTests.smith(), 0, ItemKey.of(Items.IRON_PICKAXE)).orElseThrow().checked(),
                    "Smith pickaxe checked");
            CraftspersonGameTests.define(helper, workshop, 0, Items.IRON_PICKAXE);
            return new Scene(helper, data, settlement, clerk, smithy, workshop, smith, crafter);
        }

        /** Orders the pickaxe, the only request a test posts for the two producers. */
        void order() {
            Requests.post(data, settlement, ItemKey.of(Items.IRON_PICKAXE), 1, Optional.of(clerk), Optional.empty());
        }

        boolean open() {
            return settlement.requests().stream().anyMatch(found -> found.item().is(Items.IRON_PICKAXE));
        }

        /** Whether the settler has claimed the pickaxe; a claimed request is no longer claimable. */
        boolean claimedBy(Settler settler) {
            return settlement.requests().stream().anyMatch(found -> found.item().is(Items.IRON_PICKAXE) && found.claimOf(settler.getUUID()).isPresent());
        }

        void decide(Settler settler) {
            settler.getWork().decideNow(helper.getLevel());
        }

        /** The Craftsperson decides and takes the request: nothing holds it back. */
        void crafterTakesIt(String why) {
            decide(crafter);
            helper.assertTrue(claimedBy(crafter), why + ": the Craftsperson takes it, status " + crafter.getWork().status(workshop));
        }

        /** The Craftsperson decides and leaves the request to the Smith. */
        void crafterLeavesIt(String why) {
            decide(crafter);
            helper.assertTrue(!claimedBy(crafter), why + ": the Craftsperson leaves it, status " + crafter.getWork().status(workshop));
        }

        void assertWorks(BlockPos jobBlock) {
            helper.assertTrue(smith.getWork().activeJob().map(SettlerJob::jobBlock).equals(Optional.of(jobBlock)), "The Smith works its other Job");
        }

        void finish() {
            // Neighbouring tests can share the settlement: the requests of this test go with it.
            settlement.requests().stream().filter(found -> found.target().equals(Optional.of(clerk))).toList()
                    .forEach(found -> Requests.withdraw(data, settlement, found.id()));
            TestAssignments.unassign(data, smithy);
            TestAssignments.unassign(data, workshop);
            smith.discard();
            crafter.discard();
            helper.succeed();
        }
    }

    private static void specialistFirst(GameTestHelper helper) {
        Scene scene = Scene.build(helper, true);
        scene.order();
        scene.crafterLeavesIt("A free Smith");
        scene.decide(scene.smith);
        helper.assertTrue(scene.claimedBy(scene.smith), "The Smith takes it, status " + scene.smith.getWork().status(scene.smithy));
        scene.finish();
    }

    /** Without an anvil the Smith works at the Craftsperson's factor: no specialist. */
    private static void withoutStationExtra(GameTestHelper helper) {
        Scene scene = Scene.build(helper, false);
        scene.order();
        scene.crafterTakesIt("No anvil");
        scene.finish();
    }

    /** A Smith with a request of its own is not free. */
    private static void busy(GameTestHelper helper) {
        Scene scene = Scene.build(helper, true);
        scene.order();
        Request other = Requests.post(scene.data, scene.settlement, ItemKey.of(Items.DIAMOND), 1, Optional.of(scene.clerk), Optional.empty());
        Requests.claim(scene.data, scene.settlement, other.id(), scene.smith.getUUID(), "Sigrun", 1);
        scene.crafterTakesIt("The Smith has a request of its own");
        scene.finish();
    }

    private static void outsideHours(GameTestHelper helper) {
        Scene scene = Scene.build(helper, true);
        scene.order();
        // The test runs around noon; the Smith's window opens in the evening.
        scene.smith.setJobs(List.of(new SettlerJob(SmithGameTests.smith(), scene.smithy).withWindow(Optional.of(new TimeWindow(18, 20)))));
        scene.crafterTakesIt("The Smith is off shift");
        scene.finish();
    }

    private static void notLoaded(GameTestHelper helper) {
        Scene scene = Scene.build(helper, true);
        scene.order();
        scene.smith.discard();
        scene.crafterTakesIt("The Smith is not there");
        scene.finish();
    }

    /** A Smith without a smithing table, or without the checked pattern, holds nothing back. */
    private static void cannotMake(GameTestHelper helper) {
        Scene scene = Scene.build(helper, true);
        scene.order();
        helper.setBlock(new BlockPos(3, 1, 5), Blocks.AIR);
        scene.crafterTakesIt("The Smith has no station");
        scene.finish();
    }

    /** A Smith that could not cover the request when it last looked holds nothing back, even once the inputs are there. */
    private static void lackedInputs(GameTestHelper helper) {
        Scene scene = Scene.build(helper, true, List.of(new ItemStack(Items.STICK, 2)));
        scene.order();
        scene.decide(scene.smith);
        helper.assertTrue(!scene.claimedBy(scene.smith), "The Smith lacks the ingots");
        ClerkStorage.dropOff(helper.getLevel(), scene.clerk).insert(new ItemStack(Items.IRON_INGOT, 3));
        scene.crafterTakesIt("The Smith lacked inputs");
        scene.finish();
    }

    /** A Smith working another Job of higher priority is not free. */
    private static void otherJobFirst(GameTestHelper helper) {
        Scene scene = Scene.build(helper, true);
        BlockPos side = sideJob(scene, true);
        scene.decide(scene.smith);
        scene.assertWorks(side);
        scene.order();
        scene.crafterTakesIt("The Smith works a Job of higher priority");
        TestAssignments.unassign(scene.data, side);
        scene.finish();
    }

    /** A Smith working another Job of lower priority is free: its next decision takes it to the Smith Job. */
    private static void otherJobLast(GameTestHelper helper) {
        Scene scene = Scene.build(helper, true);
        BlockPos side = sideJob(scene, false);
        scene.decide(scene.smith);
        scene.assertWorks(side);
        scene.order();
        scene.crafterLeavesIt("The Smith Job has the higher priority");
        TestAssignments.unassign(scene.data, side);
        scene.finish();
    }

    /**
     * Gives the Smith a second Job, a Craftsperson's always-produce round, which claims no request.
     *
     * @param first whether it comes before the Smith Job in the priority list
     */
    private static BlockPos sideJob(Scene scene, boolean first) {
        GameTestHelper helper = scene.helper;
        ServerLevel level = helper.getLevel();
        BlockPos side = CraftspersonGameTests.craftsperson(helper, new BlockPos(9, 1, 5));
        CraftspersonGameTests.placeTable(helper, new BlockPos(11, 1, 5));
        ((Container) level.getBlockEntity(side)).setItem(0, new ItemStack(Items.OAK_PLANKS, 16));
        helper.assertTrue(TestAssignments.assign(scene.data, side, scene.smith.getUUID(), "Sigrun", scene.settlement.id(), List.of())
                == JobAssignments.AssignResult.OK, "Second JobBlock assigned");
        CraftspersonGameTests.define(helper, side, 0, Items.STICK);
        helper.assertTrue(Patterns.toggleAlways(level, side, CraftspersonGameTests.craftJob(), 0), "Always produce");
        SettlerJob sideJob = new SettlerJob(CraftspersonGameTests.craftJob(), side);
        SettlerJob smithJob = new SettlerJob(SmithGameTests.smith(), scene.smithy);
        scene.smith.setJobs(first ? List.of(sideJob, smithJob) : List.of(smithJob, sideJob));
        return side;
    }

    private static void inCatchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Scene scene = Scene.build(helper, true);
        scene.order();
        catchUp(level, scene.crafter);
        helper.assertTrue(scene.open() && !scene.claimedBy(scene.crafter),
                "The Craftsperson leaves it to the Smith, status " + scene.crafter.getWork().status(scene.workshop));
        catchUp(level, scene.smith);
        helper.assertTrue(!scene.open(), "The Smith made it, status " + scene.smith.getWork().status(scene.smithy));
        scene.finish();
    }

    private static void catchUp(ServerLevel level, Settler settler) {
        long dayStart = Math.floorDiv(level.getOverworldClockTime(), 24000L) * 24000L;
        // From 07:00: a settler wakes up to 499 ticks after 06:00, and off shift it is no free specialist.
        long from = dayStart - 24000L + 1000L;
        settler.getWork().setCatchUp(from, from + WORK_TICKS);
        CatchUp.runNow(level, List.of(settler));
    }
}
