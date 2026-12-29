package com.gilfort.civmod.job;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.ResourceCollectionProfile;
import com.gilfort.civmod.api.ScanResult;
import com.gilfort.civmod.gametest.CatchUpGameTests;
import com.gilfort.civmod.gametest.LumberjackGameTests;
import com.gilfort.civmod.improvement.Improvement;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.improvement.Learning;
import com.gilfort.civmod.improvement.SettlerImprovements.Progress;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.origin.Talent;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for job improvements (vault {@code Systems/Job Improvements.md}): the shipped data, research instead of skill EXP,
 * joint research, the work speed of Quick Work, saving and catch-up. The class lives in the job package
 * because the work rules are package-private.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ImprovementGameTests {

    private static final Identifier QUICK = Improvements.QUICK_WORK;
    private static final BlockPos BLOCK = new BlockPos(2, 1, 2);
    private static final long DAY = 24000L;
    private static final int CAP = 20;

    private ImprovementGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "improvement_data", ImprovementGameTests::data);
            register(helper, "improvement_research_takes_exp", ImprovementGameTests::researchTakesExp);
            register(helper, "improvement_tiers", ImprovementGameTests::tiers);
            register(helper, "improvement_joint", ImprovementGameTests::joint);
            register(helper, "improvement_saved", ImprovementGameTests::saved);
            register(helper, "improvement_speed", ImprovementGameTests::speed);
            register(helper, "improvement_catch_up", ImprovementGameTests::catchUp);
            register(helper, "improvement_lump", ImprovementGameTests::lump);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- fixtures

    private static Settlement settlement(GameTestHelper helper) {
        BlockPos block = helper.absolutePos(BLOCK);
        TestSettlements.place(helper, block, ModJobs.LUMBERJACK.get(), 1);
        return SettlementData.get(helper.getLevel()).settlementAt(block).orElseThrow();
    }

    private static Settler lumberjack(GameTestHelper helper, Settlement settlement, BlockPos at) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 spawn = Vec3.atBottomCenterOf(helper.absolutePos(at));
        settler.snapTo(spawn.x, spawn.y, spawn.z, 0.0F, 0.0F);
        settler.setRace(Races.HUMAN);
        settler.setNoAi(true);
        level.addFreshEntity(settler);
        settler.joinSettlement(SettlementData.get(level), settlement);
        settler.addJob(new SettlerJob(ModJobs.LUMBERJACK.get(), helper.absolutePos(BLOCK)));
        return settler;
    }

    private static Job lumberjackJob() {
        return ModJobs.LUMBERJACK.get();
    }

    private static void gain(Settler settler, int amount) {
        Talent.gainExp(settler, lumberjackJob(), amount, CAP);
    }

    private static Progress progress(Settler settler) {
        return settler.getImprovements().progress(lumberjackJob(), QUICK);
    }

    private static int skillExp(Settler settler) {
        return settler.getSkills().get(lumberjackJob()).exp();
    }

    private static void research(GameTestHelper helper, Settler settler) {
        helper.assertTrue(settler.getImprovements().choose(lumberjackJob(), Optional.of(QUICK)), "The research is chosen");
    }

    private static void skill(Settler settler, int level) {
        settler.getSkills().set(lumberjackJob(), new SettlerSkills.Skill(level, 0));
    }

    // ---------------------------------------------------------------- tests

    private static void data(GameTestHelper helper) {
        Improvement quick = Improvements.get(QUICK).orElseThrow();
        helper.assertValueEqual(quick.percentPerTier(), 4, "percent per tier");
        helper.assertValueEqual(quick.tiers().stream().map(Improvement.Tier::cost).toList(), List.of(200, 500, 1000, 1800, 3000), "costs");
        helper.assertValueEqual(quick.tiers().stream().map(Improvement.Tier::minSkill).toList(), List.of(0, 20, 40, 60, 100), "skill minimums");
        helper.assertTrue(quick.isFor(ModJobs.LUMBERJACK.get()) && quick.isFor(ModJobs.CARPENTER.get()), "Collecting and producing Jobs");
        helper.assertFalse(quick.isFor(ModJobs.GUARD.get()) || quick.isFor(ModJobs.CLERK.get()), "Not the others");
        helper.assertTrue(parses(20) && !parses(21), "Five tiers change at most 100 % together");
        helper.succeed();
    }

    private static boolean parses(int percentPerTier) {
        String tier = "{\"cost\": 1}";
        return Improvement.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"percent_per_tier\": " + percentPerTier
                + ", \"tiers\": [" + String.join(",", Collections.nCopies(5, tier)) + "]}")).isSuccess();
    }

    /** Without a choice the skill gets the EXP; with one the research does, at the skill cap too. */
    private static void researchTakesExp(GameTestHelper helper) {
        Settler settler = lumberjack(helper, settlement(helper), new BlockPos(2, 1, 4));
        gain(settler, 10);
        helper.assertTrue(skillExp(settler) == 10 && progress(settler).equals(Progress.NONE), "No choice: skill EXP");
        research(helper, settler);
        gain(settler, 50);
        helper.assertTrue(skillExp(settler) == 10 && progress(settler).exp() == 50, "Research takes it: " + progress(settler));
        skill(settler, CAP);
        gain(settler, 5);
        helper.assertValueEqual(progress(settler).exp(), 55, "At the skill cap EXP still counts");
        settler.getImprovements().choose(lumberjackJob(), Optional.empty());
        skill(settler, 1);
        gain(settler, 5);
        helper.assertTrue(skillExp(settler) == 5 && progress(settler).exp() == 55, "The progress is kept, the skill gains again");
        settler.discard();
        helper.succeed();
    }

    /** Overflow carries into the next tier, which waits for its skill; after tier V the choice is dropped. */
    private static void tiers(GameTestHelper helper) {
        Settler settler = lumberjack(helper, settlement(helper), new BlockPos(2, 1, 4));
        research(helper, settler);
        // Skill 10 takes more EXP for a level than the test gives.
        skill(settler, 10);
        gain(settler, 230);
        helper.assertTrue(progress(settler).tier() == 1 && progress(settler).exp() == 0, "Tier I: " + progress(settler));
        helper.assertValueEqual(skillExp(settler), 30, "Tier II waits for skill 20, so the rest goes to the skill");
        gain(settler, 7);
        helper.assertTrue(progress(settler).exp() == 0 && skillExp(settler) == 37, "Below skill 20 the skill gets the EXP");
        skill(settler, 20);
        gain(settler, 500);
        helper.assertTrue(progress(settler).tier() == 2 && progress(settler).exp() == 0, "Tier II: " + progress(settler));
        settler.getImprovements().set(lumberjackJob(), QUICK, new Progress(4, 2999, 0));
        skill(settler, 100);
        gain(settler, 10);
        helper.assertValueEqual(progress(settler), new Progress(5, 0, 0), "Tier V");
        helper.assertTrue(settler.getImprovements().research(lumberjackJob()).isEmpty(), "The choice is dropped");
        helper.assertFalse(settler.getImprovements().choose(lumberjackJob(), Optional.of(QUICK)), "Nothing left to research");
        settler.discard();
        helper.succeed();
    }

    /** EXP paid in one lump lands where the same EXP paid action by action would. */
    private static void lump(GameTestHelper helper) {
        Settlement settlement = settlement(helper);
        Settler researcher = lumberjack(helper, settlement, new BlockPos(2, 1, 4));
        research(helper, researcher);
        skill(researcher, 10);
        gain(researcher, 300);
        helper.assertValueEqual(progress(researcher), new Progress(1, 0, 0), "Tier I");
        Settler twin = lumberjack(helper, settlement, new BlockPos(3, 1, 4));
        skill(twin, 10);
        gain(twin, 100);
        helper.assertValueEqual(researcher.getSkills().get(lumberjackJob()), twin.getSkills().get(lumberjackJob()), "Beyond the skill minimum");
        Settler learner = lumberjack(helper, settlement, new BlockPos(4, 1, 4));
        skill(learner, 20);
        Learning.teach(learner, lumberjackJob(), QUICK, 2);
        Learning.teach(learner, lumberjackJob(), Improvements.HEARTY_WORKER, 2);
        gain(learner, 600);
        helper.assertValueEqual(learner.getImprovements().tier(lumberjackJob(), Improvements.HEARTY_WORKER), 2, "One lesson");
        helper.assertValueEqual(progress(learner), new Progress(1, 100, 0), "The other gets the rest");
        researcher.discard();
        twin.discard();
        learner.discard();
        helper.succeed();
    }

    /** +20 % for both while two loaded settlers of the settlement research the same tier of it. */
    private static void joint(GameTestHelper helper) {
        Settlement settlement = settlement(helper);
        Settler ada = lumberjack(helper, settlement, new BlockPos(2, 1, 4));
        Settler bob = lumberjack(helper, settlement, new BlockPos(4, 1, 4));
        research(helper, ada);
        gain(ada, 10);
        helper.assertValueEqual(progress(ada).exp(), 10, "Alone");
        research(helper, bob);
        gain(ada, 10);
        gain(bob, 10);
        helper.assertTrue(progress(ada).exp() == 22 && progress(bob).exp() == 12, "Both faster: " + progress(ada) + " " + progress(bob));
        bob.getImprovements().set(lumberjackJob(), QUICK, new Progress(1, 0, 0));
        gain(ada, 10);
        helper.assertValueEqual(progress(ada).exp(), 32, "Another tier does not count");
        bob.getImprovements().set(lumberjackJob(), QUICK, Progress.NONE);
        bob.discard();
        gain(ada, 10);
        helper.assertValueEqual(progress(ada).exp(), 42, "A settler that is not loaded does not count");
        ada.discard();
        helper.succeed();
    }

    /** Improvements stay through a job change and a save and load (which death and revival use too). */
    private static void saved(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = lumberjack(helper, settlement(helper), new BlockPos(2, 1, 4));
        settler.getImprovements().set(lumberjackJob(), QUICK, new Progress(1, 40, 25));
        research(helper, settler);
        SettlerJob job = settler.getJobs().get(0);
        helper.assertValueEqual(Improvements.share(settler, job, QUICK), 0.04, "Holding the job");
        settler.removeJob(job.jobBlock());
        helper.assertValueEqual(Improvements.share(settler, job, QUICK), 0.0, "No effect without the job");
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        settler.saveWithoutId(output);
        settler.discard();
        Settler loaded = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.LOAD);
        loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
        helper.assertValueEqual(progress(loaded), new Progress(1, 40, 25), "Loaded");
        helper.assertValueEqual(loaded.getImprovements().research(lumberjackJob()), Optional.of(QUICK), "The choice too");
        Settler fresh = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        helper.assertTrue(fresh.getImprovements().snapshot().isEmpty(), "A new settler has none");
        helper.succeed();
    }

    /** Runs a batch of Lumberjack rolls of a fixed length through the rules. */
    private static int rolls(GameTestHelper helper, Settler settler, SettlerJob job) {
        ServerLevel level = helper.getLevel();
        settler.getInventory().setItem(Settler.BELT_START, new ItemStack(net.minecraft.world.item.Items.STONE_AXE));
        WorkRules.Output output = new WorkRules.Output() {
            @Override
            public boolean hasRoom() {
                return true;
            }

            @Override
            public boolean accept(List<ItemStack> stacks) {
                return true;
            }
        };
        WorkRules.Setup setup = new WorkRules.Setup(level, settler, job, job.jobType().profile(ResourceCollectionProfile.class).orElseThrow(),
                JobBlockSite.at(level, job.jobBlock()).orElseThrow(), settler.getWork().workplace(job.jobBlock()), WorkRules.ToolSupply.BELT);
        return WorkRules.work(setup, helper.absolutePos(new BlockPos(4, 1, 1)), 4000.0, SimulatedSpan.LIVE, output).rolls();
    }

    /** Waits until the Lumberjack has scanned its trees, then calls the check once; the check finishes the test. */
    private static void whenScanned(GameTestHelper helper, Consumer<Settler> check) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = CatchUpGameTests.lumberjack(helper, forced);
        boolean[] done = new boolean[1];
        helper.onEachTick(() -> {
            if (done[0] || settler.getWork().scan(settler.getJobs().get(0).jobBlock()).map(ScanResult::isEmpty).orElse(true)) {
                return;
            }
            done[0] = true;
            check.accept(settler);
            settler.discard();
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
            helper.succeed();
        });
    }

    /** Tier V rolls 20 % more often than none. */
    private static void speed(GameTestHelper helper) {
        whenScanned(helper, settler -> {
            SettlerJob job = settler.getJobs().get(0);
            int plain = rolls(helper, settler, job);
            settler.getImprovements().set(job.jobType(), QUICK, new Progress(5, 0, 0));
            int quick = rolls(helper, settler, job);
            helper.assertTrue(plain >= 20 && Math.abs(quick - plain * 1.2) <= 2.0, "20 % faster: " + plain + " rolls, with Quick Work " + quick);
        });
    }

    /** A missed day fills the research like live work. */
    private static void catchUp(GameTestHelper helper) {
        whenScanned(helper, settler -> {
            ServerLevel level = helper.getLevel();
            Job job = settler.getJobs().get(0).jobType();
            research(helper, settler);
            long clock = level.getOverworldClockTime();
            settler.getWork().setCatchUp(clock - DAY, clock);
            CatchUp.runNow(level, List.of(settler));
            Progress after = progress(settler);
            helper.assertTrue(after.exp() > 0 || after.tier() > 0, "Research progress from the missed day: " + after);
            helper.assertTrue(after.tier() > 0 || settler.getSkills().get(job).level() == 1 && skillExp(settler) == 0,
                    "No skill EXP while researching: " + settler.getSkills().get(job));
        });
    }
}
