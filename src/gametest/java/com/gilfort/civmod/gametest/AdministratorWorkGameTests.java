package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.improvement.Knowledge;
import com.gilfort.civmod.item.BookOfKnowledgeItem;
import com.gilfort.civmod.job.BookOffer;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.SkillRules;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.origin.Talent;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementRules;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;
import com.gilfort.civmod.settlement.TimeWindow;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Administrator's work at the Center Block and the EXP it earns for it (vault
 * {@code Jobs/Administrator.md}, spec #554, ticket #555): the work decision and catch-up.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class AdministratorWorkGameTests {

    private static final BlockPos CENTER = ServiceGameTests.JOB_BLOCK;
    private static final BlockPos DESK = new BlockPos(3, 1, 1);
    private static final long DAY = DayClock.DAY_TICKS;
    private static final long HOUR = DayClock.HOUR_TICKS;
    /** Day time 08:00. */
    private static final long MORNING = 2 * HOUR;

    private AdministratorWorkGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "administrator_works_at_center", AdministratorWorkGameTests::worksAtCenter);
            register(helper, "administrator_exp_live", AdministratorWorkGameTests::expLive);
            register(helper, "shown_job_administrator", AdministratorWorkGameTests::wearsItsClothing);
            register(helper, "administrator_exp_window_closed", AdministratorWorkGameTests::expWindowClosed);
            register(helper, "administrator_exp_book", AdministratorWorkGameTests::expNotWhileReading);
            register(helper, "administrator_exp_catch_up", AdministratorWorkGameTests::expCatchUp);
            register(helper, "administrator_exp_catch_up_window", AdministratorWorkGameTests::expCatchUpWindow);
            register(helper, "administrator_exp_catch_up_other_job", AdministratorWorkGameTests::expCatchUpOtherJob);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        TestFunctions.register(helper, name, test);
    }

    // ---------------------------------------------------------------- setup

    private record Office(Settlement settlement, Settler administrator, BlockPos center, List<long[]> forced) {
    }

    /** A Center Block on a stone floor, a Teacher's Desk beside it and an Administrator with plenty of food. */
    private static Office office(GameTestHelper helper, int blockLevel) {
        ServerLevel level = helper.getLevel();
        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 8; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(8, 0, 8));
        BlockPos center = helper.absolutePos(CENTER);
        TestSettlements.centerAt(level, center);
        TestSettlements.setBlock(helper, DESK, ModBlocks.TEACHERS_DESK.get());
        SettlementData data = SettlementData.get(level);
        if (blockLevel > 1) {
            helper.getBlockEntity(CENTER, JobBlockEntity.class).setJobLevel(blockLevel);
            SettlementManager.setLevel(data, center, blockLevel, SettlementManager.Listener.NONE);
        }
        Settlement settlement = data.settlementAt(center).orElseThrow();
        Settler administrator = ServiceGameTests.settler(helper, settlement, Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(2, 1, 2))), "Ada", true);
        helper.assertTrue(SettlementWorld.assign(level, center, administrator, ModJobs.ADMINISTRATOR.get()) == JobAssignments.AssignResult.OK,
                "Assigned at the Center Block");
        administrator.setNoAi(true);
        return new Office(settlement, administrator, center, forced);
    }

    /** Gives the Administrator the Teacher's job, above or below its own. */
    private static void addTeacher(GameTestHelper helper, Office office, boolean first) {
        ServerLevel level = helper.getLevel();
        Settler settler = office.administrator();
        helper.assertTrue(SettlementWorld.assign(level, helper.absolutePos(DESK), settler, ModJobs.TEACHER.get()) == JobAssignments.AssignResult.OK,
                "Assigned as Teacher");
        List<SettlerJob> jobs = new ArrayList<>(settler.getJobs().stream().filter(job -> job.jobType() == ModJobs.ADMINISTRATOR.get()).toList());
        List<SettlerJob> teacher = settler.getJobs().stream().filter(job -> job.jobType() == ModJobs.TEACHER.get()).toList();
        jobs.addAll(first ? 0 : jobs.size(), teacher);
        SettlementWorld.setJobs(level, settler, jobs);
    }

    private static void cleanUp(GameTestHelper helper, Office office) {
        ServerLevel level = helper.getLevel();
        SettlementWorld.unassignAll(level, office.administrator());
        office.administrator().discard();
        office.forced().forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
    }

    /** The total Administrator EXP of a settler, counting the levels it passed. */
    private static int totalExp(Settler settler) {
        var skill = settler.getSkills().get(ModJobs.ADMINISTRATOR.get());
        int total = skill.exp();
        for (int level = 1; level < skill.level(); level++) {
            total += SkillRules.get().expToNext(level);
        }
        return total;
    }

    /** A talent or the education level may add to the EXP, never more than half again. */
    private static void assertExp(GameTestHelper helper, int gained, int low, int high, String what) {
        helper.assertTrue(gained >= low && gained <= high + high / 2, what + " pays " + low + " to " + high + " EXP: " + gained);
    }

    private static void decideAt(ServerLevel level, Settler settler, long dayTime) {
        ServiceGameTests.setDayTime(level, dayTime);
        settler.getWork().decideNow(level);
    }

    // ---------------------------------------------------------------- the work decision

    /** On shift it goes to the Center Block and stays there; a Job below it does not get its turn. */
    private static void worksAtCenter(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = office(helper, 1);
        addTeacher(helper, office, false);
        Settler settler = office.administrator();
        decideAt(level, settler, MORNING);
        helper.assertTrue(settler.getWork().activeJob().filter(job -> job.jobType() == ModJobs.ADMINISTRATOR.get()).isPresent(),
                "The Administrator Job is the active one: " + settler.getWork().activeJob());
        helper.assertValueEqual(settler.getWork().status(office.center()), JobStatus.ADMINISTERING, "Status");
        helper.assertTrue(settler.getWork().administratorOnDuty(), "On duty");
        // Hungry: it eats from its pockets, and a meal is part of the duty.
        settler.getFood().setMorningDay(DayClock.day(level));
        settler.getFood().setLevel(2);
        decideAt(level, settler, MORNING + HOUR);
        helper.assertFalse(settler.getWork().atWork(), "Away from its work for the meal");
        helper.assertTrue(settler.getWork().administratorOnDuty(), "Still on duty at a meal");
        cleanUp(helper, office);
        helper.succeed();
    }

    /** The Administrator that works at its Center Block wears its clothing. */
    private static void wearsItsClothing(GameTestHelper helper) {
        Office office = office(helper, 1);
        Settler settler = office.administrator();
        settler.setNoAi(false);
        helper.succeedWhen(() -> {
            ShownJobGameTests.assertShows(helper, settler, ModJobs.ADMINISTRATOR.get());
            cleanUp(helper, office);
        });
    }

    // ---------------------------------------------------------------- EXP, live

    /** Three times the level of the Center Block for every whole in-game hour. */
    private static void expLive(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = office(helper, 3);
        Settler settler = office.administrator();
        decideAt(level, settler, MORNING);
        int before = totalExp(settler);
        decideAt(level, settler, MORNING + HOUR / 2);
        helper.assertValueEqual(totalExp(settler), before, "Half an hour pays nothing yet");
        decideAt(level, settler, MORNING + 2 * HOUR - 100);
        decideAt(level, settler, MORNING + 2 * HOUR);
        assertExp(helper, totalExp(settler) - before, 18, 18, "Two hours at level 3");
        cleanUp(helper, office);
        helper.succeed();
    }

    /** When its hours are over it goes off duty: the time on duty is paid, what comes after is not. */
    private static void expWindowClosed(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = office(helper, 1);
        Settler settler = office.administrator();
        helper.assertTrue(SettlementWorld.setJobWindow(level, settler, office.center(), Optional.of(new TimeWindow(8, 10))), "Window set");
        decideAt(level, settler, MORNING);
        int before = totalExp(settler);
        decideAt(level, settler, MORNING + HOUR);
        decideAt(level, settler, MORNING + 2 * HOUR);
        helper.assertFalse(settler.getWork().administratorOnDuty(), "Off duty once its hours are over");
        assertExp(helper, totalExp(settler) - before, 6, 6, "Two hours");
        decideAt(level, settler, MORNING + 3 * HOUR);
        assertExp(helper, totalExp(settler) - before, 6, 6, "Nothing after the window");
        cleanUp(helper, office);
        helper.succeed();
    }

    /** Writing or reading a Book of Knowledge is no duty, even at the Center Block. */
    private static void expNotWhileReading(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = office(helper, 1);
        Settler settler = office.administrator();
        ItemStack book = new ItemStack(ModItems.BOOK_OF_KNOWLEDGE.get());
        BookOfKnowledgeItem.write(book, new Knowledge(Map.of(ModJobs.LUMBERJACK.get(), Map.of(Improvements.QUICK_WORK, 1))));
        helper.assertValueEqual(settler.getWork().offerBook(book), BookOffer.TAKEN, "Taken");
        decideAt(level, settler, MORNING);
        int before = totalExp(settler);
        helper.assertFalse(settler.getWork().administratorOnDuty(), "Reading is no duty");
        decideAt(level, settler, MORNING + HOUR + HOUR / 2);
        helper.assertValueEqual(totalExp(settler), before, "No EXP while reading");
        cleanUp(helper, office);
        helper.succeed();
    }

    // ---------------------------------------------------------------- EXP, catch-up

    /** Two missed days pay the shift time, not the night, up to the skill cap of the Center Block. */
    private static void expCatchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = office(helper, 1);
        Settler settler = office.administrator();
        long dayStart = DayClock.day(level) * DAY;
        int before = totalExp(settler);
        settler.getWork().setCatchUp(dayStart - 2 * DAY, dayStart);
        CatchUp.runNow(level, List.of(settler));
        // Up between 06:00 and 06:30, done between 17:30 and 18:00: 22 to 24 hours of shift in two days, at 3 EXP each.
        assertExp(helper, totalExp(settler) - before, 66, 72, "Two days");

        int cap = SettlementRules.skillCap(1);
        Talent.gainExp(settler, ModJobs.ADMINISTRATOR.get(), 1_000_000, cap);
        before = totalExp(settler);
        settler.getWork().setCatchUp(dayStart - DAY, dayStart);
        CatchUp.runNow(level, List.of(settler));
        helper.assertValueEqual(totalExp(settler), before, "Nothing above the skill cap of the Center Block");
        cleanUp(helper, office);
        helper.succeed();
    }

    /** With a time window catch-up pays the shift inside it. */
    private static void expCatchUpWindow(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = office(helper, 1);
        Settler settler = office.administrator();
        helper.assertTrue(SettlementWorld.setJobWindow(level, settler, office.center(), Optional.of(new TimeWindow(8, 12))), "Window set");
        long dayStart = DayClock.day(level) * DAY;
        int before = totalExp(settler);
        settler.getWork().setCatchUp(dayStart - 2 * DAY, dayStart);
        CatchUp.runNow(level, List.of(settler));
        assertExp(helper, totalExp(settler) - before, 24, 24, "Twice four hours");
        cleanUp(helper, office);
        helper.succeed();
    }

    /** The hours it spends in a higher priority Job are not Administrator time. */
    private static void expCatchUpOtherJob(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = office(helper, 1);
        addTeacher(helper, office, true);
        Settler settler = office.administrator();
        long dayStart = DayClock.day(level) * DAY;
        int before = totalExp(settler);
        settler.getWork().setCatchUp(dayStart - 2 * DAY, dayStart);
        CatchUp.runNow(level, List.of(settler));
        // School is from 08:00 to 15:00. Left each day: 1.5 to 2 hours before it (up at 06:00 to 06:30) and 2.5 to 3 after it.
        assertExp(helper, totalExp(settler) - before, 24, 30, "The hours outside school");
        cleanUp(helper, office);
        helper.succeed();
    }
}
