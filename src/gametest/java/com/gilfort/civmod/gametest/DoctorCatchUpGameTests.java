package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.InfirmaryBeds;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for patients and the Doctor in unloaded time (vault {@code Jobs/Doctor.md}, spec #368, ticket #377): the
 * catch-up treats nobody, patients heal by themselves and a settler that lies in bed does no work.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class DoctorCatchUpGameTests {

    /** The simulated hours of {@link #missSixHours}. */
    private static final int HOURS = 6;
    private static final int POOL = 7;

    private DoctorCatchUpGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "doctor_catch_up_treats_nobody", DoctorCatchUpGameTests::treatsNobody);
            register(helper, "doctor_catch_up_no_work_in_bed", DoctorCatchUpGameTests::noWorkInBed);
            register(helper, "doctor_catch_up_no_duty_in_bed", DoctorCatchUpGameTests::noDutyInBed);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** Yesterday from this time of day on, six hours of the awake day, simulated for the settlers. */
    private static void missSixHours(GameTestHelper helper, Settler... settlers) {
        long from = helper.getLevel().getOverworldClockTime() - DayClock.DAY_TICKS;
        for (Settler settler : settlers) {
            settler.getWork().setCatchUp(from, from + HOURS * DayClock.HOUR_TICKS);
        }
        CatchUp.runNow(helper.getLevel(), List.of(settlers));
    }

    /** Places an Infirmary, binds a bed to it and returns the Infirmary. */
    private static BlockPos infirmaryWithBed(GameTestHelper helper, BlockPos at, BlockPos bedAt) {
        TestSettlements.setBlock(helper, at, ModBlocks.INFIRMARY.get());
        BlockPos infirmary = helper.absolutePos(at);
        BlockPos bed = VillagerConversionGameTests.bed(helper, bedAt);
        helper.assertTrue(InfirmaryBeds.toggle(helper.getLevel(), infirmary, bed) == InfirmaryBeds.Result.BOUND, "The bed is bound");
        return infirmary;
    }

    private static void admit(GameTestHelper helper, BlockPos infirmary, Settler settler) {
        helper.assertTrue(InfirmaryBeds.assign(helper.getLevel(), infirmary, settler.getUUID()).isPresent(), "Given a bed");
    }

    private static boolean hasBed(GameTestHelper helper, Settler settler) {
        Settlement settlement = SettlementData.get(helper.getLevel()).settlement(settler.getSettlementId()).orElseThrow();
        return InfirmaryBeds.bedOf(helper.getLevel(), settlement, settler.getUUID()).isPresent();
    }

    // ---------------------------------------------------------------- the Doctor

    /**
     * Six missed hours with water, kelp and a full pool at hand: nothing is used and the Doctor earns no EXP. The patient
     * heals one health an hour by itself, the severe one not at all.
     */
    private static void treatsNobody(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        BlockPos infirmary = helper.absolutePos(ServiceGameTests.JOB_BLOCK);
        Container stock = DoctorTreatmentGameTests.inventory(helper);
        stock.setItem(0, PotionContents.createItemStack(Items.POTION, Potions.WATER));
        stock.setItem(1, new ItemStack(Items.KELP, 4));
        SettlementData data = SettlementData.get(helper.getLevel());
        data.updateInfirmary(JobBlockSite.blockAt(helper.getLevel(), infirmary).orElseThrow(), state -> state.withPool(POOL));
        Settler patient = DoctorTreatmentGameTests.patient(helper, scene, new BlockPos(6, 1, 4), "Patient", 10.0F);
        Settler severe = DoctorTreatmentGameTests.patient(helper, scene, new BlockPos(3, 1, 4), "Severe", 3.0F);
        for (Settler settler : List.of(scene.performer(), patient, severe)) {
            settler.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.COOKED_BEEF, 64));
        }

        missSixHours(helper, scene.performer(), patient, severe);

        helper.assertValueEqual(DoctorTreatmentGameTests.totalExp(scene.performer(), scene.job()), 0, "No EXP");
        helper.assertValueEqual(DoctorTreatmentGameTests.stocked(helper, Items.KELP), 4, "No dose");
        helper.assertValueEqual(JobBlockSite.blockAt(helper.getLevel(), infirmary).orElseThrow().infirmary().pool(), POOL, "The pool");
        helper.assertTrue(patient.getHealth() == 10.0F + HOURS, "Heals by itself: " + patient.getHealth());
        helper.assertTrue(severe.getHealth() == 3.0F, "A severe one does not: " + severe.getHealth());
        ServiceGameTests.cleanUp(helper.getLevel(), scene, patient, severe);
        helper.succeed();
    }

    // ---------------------------------------------------------------- patients do not work

    /**
     * A Lumberjack that is severely injured, or has an Infirmary bed, brings no wood from missed time. In bed it heals one
     * health an hour, without the bed bonus. Once it is full the bed is free and it works the hours that are left.
     */
    private static void noWorkInBed(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler lumberjack = CatchUpGameTests.lumberjack(helper, forced);
        BlockPos jobBlock = lumberjack.getJobs().get(0).jobBlock();
        BlockPos infirmary = infirmaryWithBed(helper, new BlockPos(1, 1, 7), new BlockPos(5, 1, 6));
        boolean[] done = new boolean[1];
        // The catch-up needs the live scan.
        helper.onEachTick(() -> {
            if (done[0] || LumberjackGameTests.foundNothing(lumberjack, lumberjack.getJobs().get(0))) {
                return;
            }
            done[0] = true;
            int before = wood(level, jobBlock, lumberjack);

            lumberjack.setHealth(3.0F);
            missSixHours(helper, lumberjack);
            helper.assertValueEqual(wood(level, jobBlock, lumberjack), before, "Severely injured: no wood");
            helper.assertTrue(lumberjack.getHealth() == 3.0F, "And no healing: " + lumberjack.getHealth());

            admit(helper, infirmary, lumberjack);
            lumberjack.setHealth(10.0F);
            missSixHours(helper, lumberjack);
            helper.assertValueEqual(wood(level, jobBlock, lumberjack), before, "In bed: no wood");
            helper.assertTrue(lumberjack.getHealth() == 10.0F + HOURS, "One health an hour: " + lumberjack.getHealth());
            helper.assertTrue(hasBed(helper, lumberjack), "Not full: it keeps its bed");

            lumberjack.setHealth(18.0F);
            missSixHours(helper, lumberjack);
            helper.assertTrue(lumberjack.getHealth() == 20.0F, "Full: " + lumberjack.getHealth());
            helper.assertFalse(hasBed(helper, lumberjack), "Full: the bed is free");
            helper.assertTrue(wood(level, jobBlock, lumberjack) > before, "It works the hours that are left");

            lumberjack.discard();
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
            helper.succeed();
        });
    }

    private static int wood(ServerLevel level, BlockPos jobBlock, Settler lumberjack) {
        Container container = (Container) level.getBlockEntity(jobBlock);
        List<ItemStack> stacks = new ArrayList<>();
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            stacks.add(container.getItem(slot));
        }
        return stacks.stream().mapToInt(ItemStack::getCount).sum() + lumberjack.getWork().buffer(jobBlock).count();
    }

    /** A Guard with an Infirmary bed earns no duty EXP in missed time, the nights included; up again, it does. */
    private static void noDutyInBed(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        BlockPos infirmary = infirmaryWithBed(helper, new BlockPos(12, 1, 6), new BlockPos(9, 1, 4));
        Settler guard = scene.performer();
        guard.setNoAi(true);
        guard.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.COOKED_BEEF, 64));
        long dayStart = DayClock.day(helper.getLevel()) * DayClock.DAY_TICKS;
        admit(helper, infirmary, guard);
        // Severely injured, so it stays in bed for all of it.
        guard.setHealth(3.0F);
        int before = DoctorTreatmentGameTests.totalExp(guard, ModJobs.GUARD.get());

        guard.getWork().setCatchUp(dayStart - 2 * DayClock.DAY_TICKS, dayStart);
        CatchUp.runNow(helper.getLevel(), List.of(guard));
        helper.assertValueEqual(DoctorTreatmentGameTests.totalExp(guard, ModJobs.GUARD.get()), before, "Two days in bed: no duty EXP");

        guard.setHealth(19.0F);
        guard.getWork().setCatchUp(dayStart - DayClock.DAY_TICKS, dayStart);
        CatchUp.runNow(helper.getLevel(), List.of(guard));
        helper.assertFalse(hasBed(helper, guard), "Full after an hour");
        helper.assertTrue(DoctorTreatmentGameTests.totalExp(guard, ModJobs.GUARD.get()) > before, "Up, its duty is paid again");
        ServiceGameTests.cleanUp(helper.getLevel(), scene);
        helper.succeed();
    }
}
