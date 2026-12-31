package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.improvement.Knowledge;
import com.gilfort.civmod.job.AdministratorBonus;
import com.gilfort.civmod.job.InfirmaryBeds;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.TalkJobStatus;
import com.gilfort.civmod.item.BookOfKnowledgeItem;
import com.gilfort.civmod.job.BookOffer;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.job.SkillRules;
import com.gilfort.civmod.menu.AdministratorMenu;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.origin.Talent;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.RosterEntry;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;
import com.gilfort.civmod.settlement.TimeWindow;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the settlement's work EXP bonus of the Administrator (vault {@code Jobs/Administrator.md}, spec #554, ticket
 * #556): the EXP grant, catch-up and the Settlement tab.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class AdministratorBonusGameTests {

    private static final BlockPos CENTER = ServiceGameTests.JOB_BLOCK;
    private static final BlockPos DESK = new BlockPos(6, 1, 6);
    private static final long HOUR = DayClock.HOUR_TICKS;
    /** Day time 08:00. */
    private static final long MORNING = 2 * HOUR;
    /** Day time 19:00. */
    private static final long EVENING = 13 * HOUR;
    /** Large enough to reach any skill cap. */
    private static final int PLENTY = 10_000_000;

    private AdministratorBonusGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "administrator_bonus_live", AdministratorBonusGameTests::live);
            register(helper, "administrator_bonus_highest", AdministratorBonusGameTests::highestUntilGone);
            register(helper, "administrator_bonus_away", AdministratorBonusGameTests::notAtOtherThings);
            register(helper, "administrator_bonus_unloaded", AdministratorBonusGameTests::unloaded);
            register(helper, "administrator_bonus_catch_up", AdministratorBonusGameTests::catchUp);
            register(helper, "administrator_bonus_catch_up_guard", AdministratorBonusGameTests::catchUpGuard);
            register(helper, "administrator_bonus_job_lost", AdministratorBonusGameTests::jobLostUnloaded);
            register(helper, "administrator_bonus_patient", AdministratorBonusGameTests::notAsPatient);
            register(helper, "administrator_bonus_idle", AdministratorBonusGameTests::notStarvingOrBlocked);
            register(helper, "administrator_bonus_tab", AdministratorBonusGameTests::settlementTab);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        TestFunctions.register(helper, name, test);
    }

    // ---------------------------------------------------------------- setup

    private record Office(Settlement settlement, Settler administrator, Settler worker, BlockPos center, List<long[]> forced) {
    }

    /** A Center Block on a stone floor, its Administrator and a settler without a Job. */
    private static Office office(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 8; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(8, 0, 8));
        BlockPos center = helper.absolutePos(CENTER);
        TestSettlements.centerAt(level, center);
        Settlement settlement = SettlementData.get(level).settlementAt(center).orElseThrow();
        Settler administrator = settler(helper, settlement, new BlockPos(2, 1, 2), "Ada");
        helper.assertTrue(SettlementWorld.assign(level, center, administrator, ModJobs.ADMINISTRATOR.get()) == JobAssignments.AssignResult.OK,
                "Assigned at the Center Block");
        Settler worker = settler(helper, settlement, new BlockPos(4, 1, 4), "Bob");
        return new Office(settlement, administrator, worker, center, forced);
    }

    private static Settler settler(GameTestHelper helper, Settlement settlement, BlockPos at, String name) {
        Settler settler = ServiceGameTests.settler(helper, settlement, Vec3.atBottomCenterOf(helper.absolutePos(at)), name, true);
        settler.setNoAi(true);
        return settler;
    }

    private static void cleanUp(GameTestHelper helper, Office office) {
        ServerLevel level = helper.getLevel();
        for (Settler settler : List.of(office.administrator(), office.worker())) {
            SettlementWorld.unassignAll(level, settler);
            settler.discard();
        }
        office.forced().forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
    }

    /** Lets the Administrator reach a skill level. */
    private static void train(Settler administrator, int skillLevel) {
        Talent.gainExp(administrator, ModJobs.ADMINISTRATOR.get(), PLENTY, skillLevel);
    }

    private static void decideAt(ServerLevel level, Settler settler, long dayTime) {
        ServiceGameTests.setDayTime(level, dayTime);
        settler.getWork().decideNow(level);
    }

    /** The percent on top of 100 EXP of work that a settler gets at a day time, without its talent and education. */
    private static int bonusAt(GameTestHelper helper, Settler settler, long dayTime) {
        ServiceGameTests.setDayTime(helper.getLevel(), dayTime);
        Job job = ModJobs.LUMBERJACK.get();
        return Talent.gainExp(settler, job, 100, 100).exp() - 100 - Talent.bonusPercent(settler, job);
    }

    // ---------------------------------------------------------------- the grant, live

    /** Skill level / 10 percent more work EXP during the shift, none after it and none for study. */
    private static void live(GameTestHelper helper) {
        Office office = office(helper);
        Settler worker = office.worker();
        decideAt(helper.getLevel(), office.administrator(), MORNING);
        train(office.administrator(), 39);
        helper.assertValueEqual(bonusAt(helper, worker, MORNING), 3, "Level 39, rounded down");
        train(office.administrator(), 100);
        helper.assertValueEqual(bonusAt(helper, worker, MORNING), 10, "Level 100");
        helper.assertValueEqual(bonusAt(helper, worker, EVENING), 0, "After the shift");
        ServiceGameTests.setDayTime(helper.getLevel(), MORNING);
        Job job = ModJobs.LUMBERJACK.get();
        helper.assertValueEqual(Talent.gainStudyExp(worker, job, 100, 100).exp() - 100 - Talent.bonusPercent(worker, job), 0, "Study");
        helper.assertTrue(worker.getImprovements().choose(job, Optional.of(Improvements.QUICK_WORK)), "Research chosen");
        helper.assertValueEqual(bonusAt(helper, worker, MORNING), 10, "Into an improvement as well");
        cleanUp(helper, office);
        helper.succeed();
    }

    // ---------------------------------------------------------------- who counts

    /** The best Administrator counts alone; it stops counting with the Job or its death. */
    private static void highestUntilGone(GameTestHelper helper) {
        Office office = office(helper);
        Settler second = settler(helper, office.settlement(), new BlockPos(6, 1, 2), "Cid");
        second.addJob(new SettlerJob(ModJobs.ADMINISTRATOR.get(), office.center()));
        train(office.administrator(), 40);
        train(second, 70);
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING), 7, "The highest level, no sum");
        second.removeJob(office.center());
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING), 4, "Without the second");
        office.administrator().kill(helper.getLevel());
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING), 0, "Dead");
        second.discard();
        cleanUp(helper, office);
        helper.succeed();
    }

    /** Another Job, a Book of Knowledge, foraging and hours outside its window end the bonus. */
    private static void notAtOtherThings(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = office(helper);
        Settler administrator = office.administrator();
        TestSettlements.setBlock(helper, DESK, ModBlocks.TEACHERS_DESK.get());
        helper.assertTrue(SettlementWorld.assign(level, helper.absolutePos(DESK), administrator, ModJobs.TEACHER.get())
                == JobAssignments.AssignResult.OK, "Assigned as Teacher");
        List<SettlerJob> jobs = new ArrayList<>(administrator.getJobs());
        Collections.reverse(jobs);
        SettlementWorld.setJobs(level, administrator, jobs);
        train(administrator, 100);
        // School is from 08:00 to 15:00.
        decideAt(level, administrator, MORNING + HOUR);
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING + HOUR), 0, "Teaching");
        decideAt(level, administrator, 10 * HOUR);
        helper.assertValueEqual(bonusAt(helper, office.worker(), 10 * HOUR), 10, "Back at the Center Block");

        SettlementWorld.setJobs(level, administrator, administrator.getJobs().stream()
                .filter(job -> job.jobType() == ModJobs.ADMINISTRATOR.get()).toList());
        helper.assertTrue(SettlementWorld.setJobWindow(level, administrator, office.center(), Optional.of(new TimeWindow(8, 12))),
                "Window set");
        helper.assertValueEqual(bonusAt(helper, office.worker(), HOUR), 0, "Before its hours");
        helper.assertValueEqual(bonusAt(helper, office.worker(), 3 * HOUR), 10, "Inside its hours");
        helper.assertValueEqual(bonusAt(helper, office.worker(), 7 * HOUR), 0, "After its hours");
        SettlementWorld.setJobWindow(level, administrator, office.center(), Optional.empty());

        decideAt(level, administrator, MORNING);
        ItemStack book = new ItemStack(ModItems.BOOK_OF_KNOWLEDGE.get());
        BookOfKnowledgeItem.write(book, new Knowledge(Map.of(ModJobs.LUMBERJACK.get(), Map.of(Improvements.QUICK_WORK, 1))));
        helper.assertValueEqual(administrator.getWork().offerBook(book), BookOffer.TAKEN, "Taken");
        decideAt(level, administrator, MORNING + HOUR / 2);
        helper.assertFalse(administrator.getWork().administratorOnDuty(), "A book ends the duty it had begun");
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING + HOUR / 2), 0, "Reading");
        cleanUp(helper, office);
        helper.succeed();
    }

    /** An unloaded Administrator counts as it was last seen, also after saving. */
    private static void unloaded(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = office(helper);
        Settler administrator = office.administrator();
        train(administrator, 100);
        decideAt(level, administrator, MORNING);
        administrator.getFood().startForaging(DayClock.day(level));
        decideAt(level, administrator, MORNING + HOUR);
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING + HOUR), 0, "Foraging");
        administrator.getFood().endForaging();
        administrator.setInvisible(false);
        decideAt(level, administrator, MORNING + 2 * HOUR);
        decideAt(level, administrator, MORNING + 2 * HOUR + 100);
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING + 3 * HOUR), 10, "Back");
        administrator.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING + 3 * HOUR), 10, "Unloaded");

        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        SettlementData data = SettlementData.get(level);
        SettlementData loaded = SettlementData.CODEC.parse(ops, SettlementData.CODEC.encodeStart(ops, data).getOrThrow()).getOrThrow();
        helper.assertValueEqual(loaded.settlement(office.settlement().id()).orElseThrow().rosterEntry(administrator.getUUID()),
                data.settlement(office.settlement().id()).orElseThrow().rosterEntry(administrator.getUUID()), "Saved");
        helper.assertTrue(loaded.settlement(office.settlement().id()).orElseThrow().rosterEntry(administrator.getUUID())
                .flatMap(RosterEntry::administration).isPresent(), "With its post");
        SettlementData.get(level).removeMember(office.settlement(), administrator.getUUID());
        cleanUp(helper, office);
        helper.succeed();
    }

    /** A Job taken from an Administrator that is not loaded ends its bonus at once. */
    private static void jobLostUnloaded(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = office(helper);
        Settler administrator = office.administrator();
        train(administrator, 100);
        decideAt(level, administrator, MORNING);
        administrator.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING), 10, "Unloaded");
        helper.assertTrue(SettlementWorld.unassign(level, office.center(), administrator.getUUID()), "Removed in the Workers tab");
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING), 0, "No Administrator any more");
        helper.assertValueEqual(AdministratorBonus.percentOf(office.settlement()), 0, "Nor in the Settlement tab");

        Settler second = settler(helper, office.settlement(), new BlockPos(6, 1, 2), "Cid");
        helper.assertTrue(SettlementWorld.assign(level, office.center(), second, ModJobs.ADMINISTRATOR.get())
                == JobAssignments.AssignResult.OK, "A new one");
        train(second, 100);
        second.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
        SettlementWorld.unassign(level, office.center());
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING), 0, "The whole block freed");

        Settler third = settler(helper, office.settlement(), new BlockPos(6, 1, 4), "Dot");
        helper.assertTrue(SettlementWorld.assign(level, office.center(), third, ModJobs.ADMINISTRATOR.get())
                == JobAssignments.AssignResult.OK, "A third one");
        train(third, 100);
        third.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
        helper.setBlock(CENTER, Blocks.AIR);
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING), 0, "The Center Block broken");
        SettlementData.get(level).removeMember(office.settlement(), third.getUUID());
        SettlementData.get(level).removeMember(office.settlement(), administrator.getUUID());
        SettlementData.get(level).removeMember(office.settlement(), second.getUUID());
        cleanUp(helper, office);
        helper.succeed();
    }

    /** A patient in bed adds nothing: admitted by an Infirmary, also outside the shift, or severely injured at home. */
    private static void notAsPatient(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = office(helper);
        Settler administrator = office.administrator();
        train(administrator, 100);
        TestSettlements.setBlock(helper, DESK, ModBlocks.INFIRMARY.get());
        BlockPos infirmary = helper.absolutePos(DESK);
        BlockPos bed = VillagerConversionGameTests.bed(helper, new BlockPos(4, 1, 6));
        helper.assertTrue(InfirmaryBeds.toggle(level, infirmary, bed) == InfirmaryBeds.Result.BOUND, "The bed is bound");
        decideAt(level, administrator, MORNING);
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING), 10, "On duty");

        decideAt(level, administrator, EVENING);
        administrator.setHealth(10.0F);
        helper.assertTrue(InfirmaryBeds.assign(level, infirmary, administrator.getUUID()).isPresent(), "Given the bed");
        decideAt(level, administrator, EVENING);
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING), 0, "Admitted in the evening");

        InfirmaryBeds.release(level, office.settlement(), administrator.getUUID());
        administrator.setHealth(administrator.getMaxHealth());
        decideAt(level, administrator, MORNING);
        decideAt(level, administrator, MORNING + 100);
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING + 100), 10, "Back at work");

        administrator.setHealth(2.0F);
        decideAt(level, administrator, MORNING + HOUR);
        helper.assertTrue(administrator.getWork().status(office.center()) == JobStatus.IDLE, "Laid up");
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING + HOUR), 0, "In its own bed");
        cleanUp(helper, office);
        helper.succeed();
    }

    /** An Administrator that stands around for lack of food or a blocked Job adds nothing. */
    private static void notStarvingOrBlocked(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = office(helper);
        Settler administrator = office.administrator();
        train(administrator, 100);
        decideAt(level, administrator, MORNING);
        administrator.getFood().setMorningDay(DayClock.day(level));
        administrator.getInventory().setItem(Settler.POCKETS_START, ItemStack.EMPTY);
        administrator.getFood().setLevel(0);
        decideAt(level, administrator, MORNING + HOUR);
        helper.assertFalse(administrator.getWork().administratorOnDuty(), "Starving, no duty");
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING + HOUR), 0, "Starving");

        administrator.getFood().setLevel(20);
        decideAt(level, administrator, MORNING + 2 * HOUR);
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING + 2 * HOUR), 10, "Fed");

        TalkJobStatus.block(level, administrator, office.center());
        decideAt(level, administrator, MORNING + 2 * HOUR + 100);
        helper.assertFalse(administrator.getWork().administratorOnDuty(), "Blocked, no duty");
        helper.assertValueEqual(bonusAt(helper, office.worker(), MORNING + 2 * HOUR + 100), 0, "Blocked");
        cleanUp(helper, office);
        helper.succeed();
    }

    // ---------------------------------------------------------------- catch-up

    /** Missed work is paid by the simulated hour, whatever the time is when it is made up. */
    private static void catchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler lumberjack = CatchUpGameTests.lumberjack(helper, forced);
        Settlement settlement = SettlementData.get(level).settlement(lumberjack.getSettlementId()).orElseThrow();
        Settler administrator = settler(helper, settlement, new BlockPos(2, 1, 6), "Ada");
        Job job = ModJobs.LUMBERJACK.get();
        BlockPos jobBlock = lumberjack.getJobs().get(0).jobBlock();
        // Level 5 allows the skill to grow far enough to count.
        SettlementManager.setLevel(SettlementData.get(level), jobBlock, 5, SettlementManager.Listener.NONE);
        boolean[] done = new boolean[1];
        helper.onEachTick(() -> {
            if (done[0] || LumberjackGameTests.foundNothing(lumberjack, lumberjack.getJobs().get(0))) {
                return;
            }
            done[0] = true;
            ServiceGameTests.setDayTime(level, EVENING);
            long dayStart = DayClock.day(level) * DayClock.DAY_TICKS;
            int without = missedMorning(level, lumberjack, job, dayStart);
            administrator.addJob(new SettlerJob(ModJobs.ADMINISTRATOR.get(), jobBlock));
            train(administrator, 100);
            int with = missedMorning(level, lumberjack, job, dayStart);
            helper.assertTrue(without >= 20 && with >= without * 1.05 && with <= without * 1.2,
                    "A tenth more: " + without + " without, " + with + " with");
            administrator.discard();
            lumberjack.discard();
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
            helper.succeed();
        });
    }

    /** The EXP a missed morning brings. Skill and axe start over, so that both runs work alike. */
    private static int missedMorning(ServerLevel level, Settler settler, Job job, long dayStart) {
        settler.getSkills().set(job, new SettlerSkills.Skill(1, 0));
        settler.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.STONE_AXE));
        long from = dayStart - DayClock.DAY_TICKS;
        settler.getWork().setCatchUp(from, from + 4 * HOUR);
        CatchUp.runNow(level, List.of(settler));
        int gained = settler.getSkills().get(job).exp();
        for (int skillLevel = 1; skillLevel < settler.getSkills().get(job).level(); skillLevel++) {
            gained += SkillRules.get().expToNext(skillLevel);
        }
        return gained;
    }

    /** Guard duty is paid day and night; only its share in the shift gets the bonus. */
    private static void catchUpGuard(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = office(helper);
        Settler guard = office.worker();
        TestSettlements.setBlock(helper, DESK, ModBlocks.GUARD_POST.get());
        BlockPos post = helper.absolutePos(DESK);
        helper.getBlockEntity(DESK, JobBlockEntity.class).setJobLevel(5);
        SettlementManager.setLevel(SettlementData.get(level), post, 5, SettlementManager.Listener.NONE);
        helper.assertTrue(SettlementWorld.assign(level, post, guard, ModJobs.GUARD.get()) == JobAssignments.AssignResult.OK, "Guard");
        train(office.administrator(), 100);
        ServiceGameTests.setDayTime(level, EVENING);
        long dayStart = DayClock.day(level) * DayClock.DAY_TICKS;
        Job job = ModJobs.GUARD.get();
        guard.getSkills().set(job, new SettlerSkills.Skill(1, 0));
        guard.getWork().setCatchUp(dayStart - 2 * DayClock.DAY_TICKS, dayStart);
        CatchUp.runNow(level, List.of(guard));
        int gained = guard.getSkills().get(job).exp();
        for (int skillLevel = 1; skillLevel < guard.getSkills().get(job).level(); skillLevel++) {
            gained += SkillRules.get().expToNext(skillLevel);
        }
        // 48 hours at level 5 are 240 EXP; 24 of those hours lie in the shift and add a tenth of 120.
        int expected = 240 * (100 + Talent.bonusPercent(guard, job)) / 100 + 12;
        helper.assertTrue(Math.abs(gained - expected) <= 1, "Expected " + expected + ": " + gained);
        cleanUp(helper, office);
        helper.succeed();
    }

    // ---------------------------------------------------------------- the Settlement tab

    /** The tab shows the bonus in full percent. */
    private static void settlementTab(GameTestHelper helper) {
        Office office = office(helper);
        ServerPlayer player = TestPlayers.addDeaf(helper, office.administrator().position());
        helper.assertTrue(AdministratorMenu.open(player, office.administrator(), Optional.empty()), "The window opens");
        AdministratorMenu menu = (AdministratorMenu) player.containerMenu;
        train(office.administrator(), 39);
        helper.assertValueEqual(menu.settlementReport(player).orElseThrow().bonus(), 3, "Level 39");
        TestPlayers.remove(player);
        cleanUp(helper, office);
        helper.succeed();
    }
}
