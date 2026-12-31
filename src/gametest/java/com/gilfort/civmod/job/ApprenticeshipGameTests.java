package com.gilfort.civmod.job;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.ScanResult;
import com.gilfort.civmod.gametest.CatchUpGameTests;
import com.gilfort.civmod.gametest.LumberjackGameTests;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.improvement.SettlerImprovements.Progress;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.origin.Talent;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.AutoAssignment;
import com.gilfort.civmod.settlement.JobAssignments.AssignResult;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.JobPlaces;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for apprentice places and apprenticeship (vault {@code Systems/Job Improvements.md}). The class lives in the job
 * package because the work speed is package-private.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ApprenticeshipGameTests {

    private static final Identifier QUICK = Improvements.QUICK_WORK;
    private static final Identifier HEARTY = Improvements.HEARTY_WORKER;
    private static final BlockPos BLOCK = new BlockPos(2, 1, 2);

    private ApprenticeshipGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "apprentice_places", ApprenticeshipGameTests::places);
            register(helper, "apprentice_exp", ApprenticeshipGameTests::exp);
            register(helper, "administrator_bonus_apprentice", ApprenticeshipGameTests::noAdministratorBonus);
            register(helper, "apprentice_slows_master", ApprenticeshipGameTests::slowsMaster);
            register(helper, "apprentice_learns", ApprenticeshipGameTests::learns);
            register(helper, "apprentice_ends", ApprenticeshipGameTests::ends);
            register(helper, "apprentice_teacher", ApprenticeshipGameTests::teacher);
            register(helper, "apprentice_unloaded", ApprenticeshipGameTests::unloaded);
            register(helper, "apprentice_auto", ApprenticeshipGameTests::auto);
            register(helper, "apprentice_catch_up", ApprenticeshipGameTests::catchUp);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- fixtures

    private static Job job() {
        return ModJobs.LUMBERJACK.get();
    }

    private static Settlement settlement(GameTestHelper helper, int level) {
        BlockPos block = helper.absolutePos(BLOCK);
        TestSettlements.place(helper, block, job(), level);
        return SettlementData.get(helper.getLevel()).settlementAt(block).orElseThrow();
    }

    private static Settler settler(GameTestHelper helper, Settlement settlement, int x) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 spawn = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(x, 1, 4)));
        settler.snapTo(spawn.x, spawn.y, spawn.z, 0.0F, 0.0F);
        settler.setRace(Races.HUMAN);
        settler.setNoAi(true);
        level.addFreshEntity(settler);
        settler.joinSettlement(SettlementData.get(level), settlement);
        return settler;
    }

    /** A settler on a normal place, knowing Quick Work at that tier. */
    private static Settler master(GameTestHelper helper, Settlement settlement, int quickTier) {
        Settler master = settler(helper, settlement, 1);
        helper.assertValueEqual(SettlementWorld.assign(helper.getLevel(), helper.absolutePos(BLOCK), master, job()), AssignResult.OK, "master");
        master.getImprovements().set(job(), QUICK, new Progress(quickTier, 0, 0));
        return master;
    }

    private static AssignResult apprentice(GameTestHelper helper, Settler settler) {
        return SettlementWorld.apprentice(helper.getLevel(), helper.absolutePos(BLOCK), settler, job());
    }

    private static SettlementBlock block(GameTestHelper helper) {
        return JobBlockSite.blockAt(helper.getLevel(), helper.absolutePos(BLOCK)).orElseThrow();
    }

    private static void upgrade(GameTestHelper helper, BlockPos pos, int level) {
        SettlementManager.setLevel(SettlementData.get(helper.getLevel()), pos, level, SettlementManager.Listener.NONE);
    }

    private static void gain(Settler settler, int amount) {
        Talent.gainExp(settler, job(), amount, 100);
    }

    private static int skillExp(Settler settler) {
        return settler.getSkills().get(job()).exp();
    }

    private static int tier(Settler settler, Identifier improvement) {
        return settler.getImprovements().tier(job(), improvement);
    }

    private static double speed(GameTestHelper helper, Settler settler) {
        SettlerJob held = settler.jobAt(helper.absolutePos(BLOCK)).orElseThrow();
        return SettlerSpeed.speedFactor(settler.getWork(), helper.getLevel(), SimulatedSpan.LIVE, held)
                / SettlerSpeed.speedFactor(settler.getWork(), helper.getLevel());
    }

    // ---------------------------------------------------------------- tests

    /** One place at level 4, two at level 5, none below; the normal places are not apprentice places. */
    private static void places(GameTestHelper helper) {
        Settlement settlement = settlement(helper, 3);
        Settler master = master(helper, settlement, 2);
        Settler first = settler(helper, settlement, 2);
        Settler second = settler(helper, settlement, 3);
        helper.assertValueEqual(apprentice(helper, first), AssignResult.APPRENTICE_LEVEL, "level 3");
        upgrade(helper, helper.absolutePos(BLOCK), 4);
        int normal = JobPlaces.taken(block(helper), job());
        helper.assertValueEqual(apprentice(helper, first), AssignResult.OK, "level 4");
        helper.assertValueEqual(JobPlaces.taken(block(helper), job()), normal, "No normal place used");
        helper.assertTrue(first.jobAt(helper.absolutePos(BLOCK)).orElseThrow().apprentice(), "Held as apprentice");
        helper.assertValueEqual(apprentice(helper, second), AssignResult.APPRENTICE_FULL, "one place at level 4");
        helper.assertValueEqual(apprentice(helper, first), AssignResult.SAME_BLOCK, "twice");
        upgrade(helper, helper.absolutePos(BLOCK), 5);
        helper.assertValueEqual(apprentice(helper, second), AssignResult.OK, "two places at level 5");
        SettlementWorld.unassignAll(helper.getLevel(), second);
        helper.assertValueEqual(block(helper).apprentices().size(), 1, "Removing frees the place");
        master.discard();
        first.discard();
        second.discard();
        helper.succeed();
    }

    /** 50 % of the master's EXP, 100 % while the master is level 100; only the master's EXP counts. */
    private static void exp(GameTestHelper helper) {
        Settlement settlement = settlement(helper, 5);
        Settler master = master(helper, settlement, 2);
        Settler first = settler(helper, settlement, 2);
        helper.assertValueEqual(apprentice(helper, first), AssignResult.OK, "apprentice");
        gain(master, 10);
        helper.assertValueEqual(skillExp(first), 5, "half");
        gain(master, 1);
        gain(master, 1);
        helper.assertValueEqual(skillExp(first), 6, "halves add up");
        master.getSkills().set(job(), new SettlerSkills.Skill(100, 0));
        gain(master, 4);
        helper.assertValueEqual(skillExp(first), 10, "all of it at level 100");
        master.discard();
        first.discard();
        helper.succeed();
    }

    /** What an apprentice is paid from its master's work gets no Administrator bonus (spec #554, A4). */
    private static void noAdministratorBonus(GameTestHelper helper) {
        Settlement settlement = settlement(helper, 5);
        Settler master = master(helper, settlement, 2);
        Settler first = settler(helper, settlement, 2);
        Settler administrator = settler(helper, settlement, 3);
        administrator.addJob(new SettlerJob(ModJobs.ADMINISTRATOR.get(), helper.absolutePos(BLOCK)));
        Talent.gainExp(administrator, ModJobs.ADMINISTRATOR.get(), 10_000_000, 100);
        helper.assertValueEqual(apprentice(helper, first), AssignResult.OK, "apprentice");
        gain(master, 10);
        gain(master, 10);
        helper.assertValueEqual(skillExp(first), 10, "half of what the master did");
        master.discard();
        first.discard();
        administrator.discard();
        helper.succeed();
    }

    /** Each apprentice takes 10 % off the master's work speed; the apprentice itself does no work. */
    private static void slowsMaster(GameTestHelper helper) {
        Settlement settlement = settlement(helper, 5);
        Settler master = master(helper, settlement, 0);
        // Tier II waits for skill 20, so the apprentices stay.
        master.getImprovements().set(job(), HEARTY, new Progress(2, 0, 0));
        Settler first = settler(helper, settlement, 2);
        Settler second = settler(helper, settlement, 3);
        helper.assertValueEqual(speed(helper, master), 1.0, "alone");
        apprentice(helper, first);
        helper.assertTrue(Math.abs(speed(helper, master) - 0.9) < 1.0e-6, "one: " + speed(helper, master));
        apprentice(helper, second);
        helper.assertTrue(Math.abs(speed(helper, master) - 0.8) < 1.0e-6, "two: " + speed(helper, master));
        first.getWork().decideNow(helper.getLevel());
        helper.assertTrue(first.getWork().jobInProgress().isEmpty() && first.getWork().helping().isEmpty(), "No work, no Laborer help");
        helper.assertValueEqual(first.getWork().status(helper.absolutePos(BLOCK)), JobStatus.APPRENTICE, "status");
        master.discard();
        first.discard();
        second.discard();
        helper.succeed();
    }

    /** One tier at once, higher ones with the apprentice EXP, never a second one at once; the skill minimum applies. */
    private static void learns(GameTestHelper helper) {
        Settlement settlement = settlement(helper, 4);
        Settler master = master(helper, settlement, 2);
        master.getImprovements().set(job(), HEARTY, new Progress(1, 0, 0));
        Settler first = settler(helper, settlement, 2);
        helper.assertValueEqual(apprentice(helper, first), AssignResult.OK, "apprentice");
        helper.assertTrue(tier(first, QUICK) == 1 && tier(first, HEARTY) == 1, "One tier of each at once");
        gain(master, 100);
        helper.assertValueEqual(first.getImprovements().progress(job(), QUICK).exp(), 0, "Tier II waits for skill 20");
        first.getSkills().set(job(), new SettlerSkills.Skill(20, 0));
        master.getImprovements().set(job(), QUICK, new Progress(3, 0, 0));
        gain(master, 100);
        helper.assertValueEqual(first.getImprovements().progress(job(), QUICK), new Progress(1, 50, 0), "No second tier at once");
        master.discard();
        first.discard();
        helper.succeed();
    }

    /** The place is left once everything is passed on, or the master is gone; without either it is refused. */
    private static void ends(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = settlement(helper, 4);
        Settler first = settler(helper, settlement, 2);
        helper.assertValueEqual(apprentice(helper, first), AssignResult.NO_MASTER, "no master");
        Settler master = master(helper, settlement, 0);
        helper.assertValueEqual(apprentice(helper, first), AssignResult.NOTHING_TO_LEARN, "nothing to learn");
        master.getImprovements().set(job(), QUICK, new Progress(1, 0, 0));
        helper.assertValueEqual(apprentice(helper, first), AssignResult.OK, "apprentice");
        first.getWork().decideNow(level);
        helper.assertTrue(first.getJobs().isEmpty() && block(helper).apprentices().isEmpty(), "Everything passed on: " + first.getJobs() + " tier " + tier(first, QUICK) + " " + block(helper).apprentices());
        helper.assertValueEqual(tier(first, QUICK), 1, "It keeps the tier");
        helper.assertValueEqual(apprentice(helper, first), AssignResult.NOTHING_TO_LEARN, "nothing left");
        master.getImprovements().set(job(), QUICK, new Progress(2, 0, 0));
        helper.assertValueEqual(apprentice(helper, first), AssignResult.OK, "apprentice again");
        helper.assertValueEqual(tier(first, QUICK), 1, "No second tier at once");
        SettlementWorld.unassignAll(level, master);
        first.getWork().decideNow(level);
        helper.assertTrue(first.getJobs().isEmpty() && block(helper).apprentices().isEmpty(), "No master any more");
        master.discard();
        first.discard();
        helper.succeed();
    }

    /**
     * The master is the best holder that can still teach something, loaded or not; the apprenticeship ends only when nobody
     * can.
     */
    private static void teacher(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(BLOCK);
        TestSettlements.place(helper, pos, ModJobs.CLERK.get(), 4);
        Settlement settlement = SettlementData.get(level).settlementAt(pos).orElseThrow();
        Job carrying = ModJobs.DELIVERYMAN.get();
        Settler best = settler(helper, settlement, 1);
        Settler other = settler(helper, settlement, 2);
        helper.assertValueEqual(SettlementWorld.assign(level, pos, best, carrying), AssignResult.OK, "best");
        helper.assertValueEqual(SettlementWorld.assign(level, pos, other, carrying), AssignResult.OK, "other");
        best.getSkills().set(carrying, new SettlerSkills.Skill(50, 0));
        other.getImprovements().set(carrying, HEARTY, new Progress(3, 0, 0));
        Settler learner = settler(helper, settlement, 3);
        helper.assertValueEqual(SettlementWorld.apprentice(level, pos, learner, carrying), AssignResult.OK, "apprentice");
        Talent.gainExp(best, carrying, 10, 100);
        helper.assertValueEqual(learner.getSkills().get(carrying).exp(), 0, "The best has nothing to teach");
        Talent.gainExp(other, carrying, 10, 100);
        helper.assertValueEqual(learner.getSkills().get(carrying).exp(), 5, "The other teaches");
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        other.saveWithoutId(output);
        other.discard();
        learner.getWork().decideNow(level);
        helper.assertFalse(learner.getJobs().isEmpty(), "An unloaded holder can still teach");
        learner.getImprovements().set(carrying, HEARTY, new Progress(3, 0, 0));
        learner.getWork().decideNow(level);
        helper.assertTrue(learner.getJobs().isEmpty(), "Nobody can teach any more: " + learner.getJobs());
        best.discard();
        learner.discard();
        helper.succeed();
    }

    /** What the master earns while the apprentice is away is waiting for it; the apprenticeship is saved with both. */
    private static void unloaded(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = settlement(helper, 4);
        Settler master = master(helper, settlement, 3);
        Settler first = settler(helper, settlement, 2);
        apprentice(helper, first);
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        first.saveWithoutId(output);
        first.discard();
        gain(master, 30);
        Settler loaded = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.LOAD);
        loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
        level.addFreshEntity(loaded);
        helper.assertTrue(loaded.jobAt(helper.absolutePos(BLOCK)).orElseThrow().apprentice(), "Still an apprentice");
        loaded.getWork().decideNow(level);
        helper.assertValueEqual(skillExp(loaded), 15, "EXP received");
        master.discard();
        loaded.discard();
        helper.succeed();
    }

    /** The auto switch fills the normal places first, then the apprentice places. */
    private static void auto(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = settlement(helper, 4);
        Settler master = master(helper, settlement, 2);
        int free = JobPlaces.places(job(), job(), 4) - 1;
        Settler[] others = new Settler[free + 1];
        for (int i = 0; i < others.length; i++) {
            others[i] = settler(helper, settlement, 2 + i % 3);
        }
        AutoAssignment.setAuto(level, helper.absolutePos(BLOCK), job(), true);
        helper.assertValueEqual(JobPlaces.taken(block(helper), job()), free + 1, "normal places");
        helper.assertValueEqual(block(helper).apprentices().size(), 1, "apprentice place");
        master.discard();
        for (Settler other : others) {
            other.discard();
        }
        helper.succeed();
    }

    /** The master's catch-up passes EXP on like live work. */
    private static void catchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler master = CatchUpGameTests.lumberjack(helper, LumberjackGameTests.forceChunks(helper));
        BlockPos pos = master.getJobs().get(0).jobBlock();
        upgrade(helper, pos, 4);
        master.getImprovements().set(job(), QUICK, new Progress(3, 0, 0));
        Settler first = settler(helper, SettlementData.get(level).settlementAt(pos).orElseThrow(), 2);
        helper.assertValueEqual(SettlementWorld.apprentice(level, pos, first, job()), AssignResult.OK, "apprentice");
        boolean[] done = new boolean[1];
        helper.onEachTick(() -> {
            if (done[0] || master.getWork().scan(pos).map(ScanResult::isEmpty).orElse(true)) {
                return;
            }
            done[0] = true;
            int before = skillExp(first) + 1000 * first.getSkills().get(job()).level();
            long clock = level.getOverworldClockTime();
            master.getWork().setCatchUp(clock - 24000L, clock);
            CatchUp.runNow(level, List.of(master));
            helper.assertTrue(skillExp(first) + 1000 * first.getSkills().get(job()).level() > before, "EXP passed on");
            master.discard();
            first.discard();
            helper.succeed();
        });
    }
}
