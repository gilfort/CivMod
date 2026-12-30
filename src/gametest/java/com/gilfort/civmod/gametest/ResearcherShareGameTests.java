package com.gilfort.civmod.gametest;

import static com.gilfort.civmod.gametest.ResearcherGameTests.done;
import static com.gilfort.civmod.gametest.ResearcherGameTests.held;
import static com.gilfort.civmod.gametest.ResearcherGameTests.researcher;
import static com.gilfort.civmod.gametest.ResearcherGameTests.skill;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.improvement.SettlerImprovements.Progress;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.origin.Gender;
import com.gilfort.civmod.origin.Lineage;
import com.gilfort.civmod.origin.Place;
import com.gilfort.civmod.origin.SettlerOrigin;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.util.ProblemReporter;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Researcher's share (vault {@code Jobs/Researcher.md}, ticket #542), through catch-up: a nether brick is
 * always used up, so the bricks in the desk are the number of study actions. One brick gives 3 EXP, a share of 1.5. The
 * settlers are Researcher first and Teacher second.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ResearcherShareGameTests {

    private static final BlockPos TEACHERS_DESK = new BlockPos(5, 1, 1);
    private static final BlockPos SECOND_TEACHERS_DESK = new BlockPos(5, 1, 5);
    private static final long DAY = 24_000L;

    private ResearcherShareGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "researcher_share_chosen", ResearcherShareGameTests::chosenImprovement);
            register(helper, "researcher_share_random_choice", ResearcherShareGameTests::randomChoice);
            register(helper, "researcher_share_keeps_target", ResearcherShareGameTests::keepsDrawnTarget);
            register(helper, "researcher_share_blocked_choice", ResearcherShareGameTests::blockedChoice);
            register(helper, "researcher_share_surplus_next_target", ResearcherShareGameTests::surplusToNextTarget);
            register(helper, "researcher_share_surplus_carries_on", ResearcherShareGameTests::surplusCarriesOn);
            register(helper, "researcher_share_master", ResearcherShareGameTests::masterShare);
            register(helper, "researcher_share_talent", ResearcherShareGameTests::talentOfImprovedJob);
            register(helper, "researcher_share_joint", ResearcherShareGameTests::jointResearch);
            register(helper, "researcher_share_nothing_left", ResearcherShareGameTests::nothingLeft);
            register(helper, "researcher_share_last_tier", ResearcherShareGameTests::lastTier);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** The share goes into the chosen improvement of another job, which gets no skill EXP. */
    private static void chosenImprovement(GameTestHelper helper) {
        study(helper, 4, settler -> choose(helper, settler, ModJobs.TEACHER.get(), Improvements.BRISK_STEP), settler -> {
            helper.assertTrue(teacher(settler, Improvements.BRISK_STEP).exp() == 6, "Share: " + teacher(settler, Improvements.BRISK_STEP));
            helper.assertTrue(settler.getSkills().get(ModJobs.TEACHER.get()).equals(SettlerSkills.Skill.START), "No Teacher EXP");
            helper.assertTrue(skill(settler).exp() == 12, "The Researcher gets the full 4 x 3 EXP: " + skill(settler));
            helper.assertTrue(shared(settler) == 6, "Nowhere else: " + shared(settler));
        });
    }

    /** With several choices each action draws one of them. */
    private static void randomChoice(GameTestHelper helper) {
        study(helper, 40, settler -> {
            choose(helper, settler, ModJobs.RESEARCHER.get(), Improvements.HEARTY_WORKER);
            choose(helper, settler, ModJobs.TEACHER.get(), Improvements.BRISK_STEP);
        }, settler -> {
            int own = own(settler, Improvements.HEARTY_WORKER).exp();
            int teaching = teacher(settler, Improvements.BRISK_STEP).exp();
            helper.assertTrue(own > 0 && teaching > 0, "Both choices: " + own + " and " + teaching);
            helper.assertTrue(shared(settler) == own + teaching, "Only the choices: " + shared(settler));
        });
    }

    /** Without a choice one improvement is drawn and kept, also through a save. */
    private static void keepsDrawnTarget(GameTestHelper helper) {
        study(helper, 8, settler -> { }, settler -> {
            helper.assertTrue(shared(settler) == 12 && targets(settler) == 1, "One target takes all: " + shared(settler));
            Object drawn = settler.getImprovements().drawn();
            ServerLevel level = helper.getLevel();
            TagValueOutput saved = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            settler.saveWithoutId(saved);
            settler.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved.buildResult()));
            helper.assertTrue(settler.getImprovements().drawn().equals(drawn), "Kept through a save: " + drawn);
        });
    }

    /** A choice that needs more job skill is kept while another improvement is drawn. */
    private static void blockedChoice(GameTestHelper helper) {
        study(helper, 4, settler -> {
            settler.getImprovements().set(ModJobs.TEACHER.get(), Improvements.BRISK_STEP, new Progress(1, 0, 0));
            choose(helper, settler, ModJobs.TEACHER.get(), Improvements.BRISK_STEP);
        }, settler -> {
            helper.assertTrue(teacher(settler, Improvements.BRISK_STEP).exp() == 0, "The blocked choice gets nothing");
            helper.assertTrue(shared(settler) == 6 && targets(settler) == 1, "One other improvement: " + shared(settler));
            helper.assertTrue(settler.getImprovements().research(ModJobs.TEACHER.get()).equals(Optional.of(Improvements.BRISK_STEP)),
                    "The choice stays");
        });
    }

    /** What a finished tier cannot take on goes to the next target. */
    private static void surplusToNextTarget(GameTestHelper helper) {
        study(helper, 4, settler -> {
            settler.getImprovements().set(ModJobs.TEACHER.get(), Improvements.BRISK_STEP, new Progress(0, 199, 0));
            choose(helper, settler, ModJobs.TEACHER.get(), Improvements.BRISK_STEP);
        }, settler -> {
            helper.assertTrue(teacher(settler, Improvements.BRISK_STEP).equals(new Progress(1, 0, 0)),
                    "The tier: " + teacher(settler, Improvements.BRISK_STEP));
            helper.assertTrue(shared(settler) == 5, "The other 5 of 6 go on: " + shared(settler));
        });
    }

    /** With the skill for the next tier the surplus stays in the improvement. */
    private static void surplusCarriesOn(GameTestHelper helper) {
        study(helper, 4, settler -> {
            settler.getSkills().set(ModJobs.TEACHER.get(), new SettlerSkills.Skill(20, 0));
            settler.getImprovements().set(ModJobs.TEACHER.get(), Improvements.BRISK_STEP, new Progress(0, 199, 0));
            choose(helper, settler, ModJobs.TEACHER.get(), Improvements.BRISK_STEP);
        }, settler -> helper.assertTrue(teacher(settler, Improvements.BRISK_STEP).equals(new Progress(1, 5, 0)),
                "Carried on: " + teacher(settler, Improvements.BRISK_STEP)));
    }

    /** At level 100 the share is 75 %: 2.25 per brick. */
    private static void masterShare(GameTestHelper helper) {
        study(helper, 4, settler -> {
            ResearcherGameTests.setDeskLevel(helper, 5);
            settler.getSkills().set(ModJobs.RESEARCHER.get(), new SettlerSkills.Skill(100, 0));
            choose(helper, settler, ModJobs.TEACHER.get(), Improvements.BRISK_STEP);
        }, settler -> helper.assertTrue(teacher(settler, Improvements.BRISK_STEP).exp() == 9,
                "75 %: " + teacher(settler, Improvements.BRISK_STEP)));
    }

    /** The talent of the job that is advanced and the education add to the share: 1.5 x (100 + 25 + 10) % per brick. */
    private static void talentOfImprovedJob(GameTestHelper helper) {
        study(helper, 8, settler -> {
            settler.getPast().setOrigin(new SettlerOrigin(Gender.MALE, Optional.empty(), Place.somewhere(CivMod.id("plains")),
                    Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(new Lineage(Component.literal("Home"),
                            Component.literal("Eva"), Component.literal("Bo"), 2, 1, Optional.of(ModJobs.TEACHER.get().id())))));
            settler.getPast().setEducation(1);
            choose(helper, settler, ModJobs.TEACHER.get(), Improvements.BRISK_STEP);
        }, settler -> helper.assertTrue(teacher(settler, Improvements.BRISK_STEP).exp() == 16,
                "8 x 2.025: " + teacher(settler, Improvements.BRISK_STEP)));
    }

    /** Another settler that chose the same tier makes the share 20 % faster: 1.8 per brick. */
    private static void jointResearch(GameTestHelper helper) {
        study(helper, 5, settler -> {
            TestSettlements.setBlock(helper, SECOND_TEACHERS_DESK, ModBlocks.TEACHERS_DESK.get());
            Settler partner = GathererGameTests.settler(helper, helper.absolutePos(SECOND_TEACHERS_DESK), new BlockPos(4, 1, 5), "Partner");
            assignTeacher(helper, partner, SECOND_TEACHERS_DESK);
            choose(helper, partner, ModJobs.TEACHER.get(), Improvements.BRISK_STEP);
            choose(helper, settler, ModJobs.TEACHER.get(), Improvements.BRISK_STEP);
        }, settler -> helper.assertTrue(teacher(settler, Improvements.BRISK_STEP).exp() == 9,
                "5 x 1.8: " + teacher(settler, Improvements.BRISK_STEP)));
    }

    /** With every next tier out of reach the settler teaches instead and uses no material. */
    private static void nothingLeft(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        study(helper, 2, settler -> {
            for (Job job : List.of(ModJobs.RESEARCHER.get(), ModJobs.TEACHER.get())) {
                Improvements.forJob(job).keySet()
                        .forEach(id -> settler.getImprovements().set(job, id, new Progress(1, 0, 0)));
            }
        }, settler -> {
            helper.assertTrue(held(helper, Items.NETHER_BRICK) == 2, "No material used");
            helper.assertTrue(skill(settler).equals(SettlerSkills.Skill.START), "Nothing studied");
            settler.getWork().decideNow(level);
            JobStatus status = settler.getWork().status(helper.absolutePos(new BlockPos(1, 1, 1)));
            helper.assertTrue(status == JobStatus.NOTHING_TO_RESEARCH, "Researcher status: " + status);
            helper.assertTrue(settler.getWork().status(helper.absolutePos(TEACHERS_DESK)) == JobStatus.TEACHING, "Teaches instead");
        });
    }

    /** Once the last reachable tier is done, the rest of the material stays. */
    private static void lastTier(GameTestHelper helper) {
        study(helper, 5, settler -> {
            for (Job job : List.of(ModJobs.RESEARCHER.get(), ModJobs.TEACHER.get())) {
                Improvements.forJob(job).keySet()
                        .forEach(id -> settler.getImprovements().set(job, id, new Progress(1, 0, 0)));
            }
            settler.getImprovements().set(ModJobs.TEACHER.get(), Improvements.BRISK_STEP, new Progress(0, 199, 0));
        }, settler -> {
            helper.assertTrue(teacher(settler, Improvements.BRISK_STEP).tier() == 1, "The last tier in reach");
            helper.assertTrue(held(helper, Items.NETHER_BRICK) == 4, "The rest stays: " + held(helper, Items.NETHER_BRICK));
        });
    }

    /** A Researcher that also teaches, set up, catches up a day with that many bricks in its desk. */
    static void study(GameTestHelper helper, int bricks, Consumer<Settler> setUp, Consumer<Settler> check) {
        study(helper, new ItemStack(Items.NETHER_BRICK, bricks), setUp, check);
    }

    /** {@link #study(GameTestHelper, int, Consumer, Consumer)} with another material in the desk. */
    static void study(GameTestHelper helper, ItemStack material, Consumer<Settler> setUp, Consumer<Settler> check) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = teachingResearcher(helper, material);
        setUp.accept(settler);
        long clock = level.getOverworldClockTime();
        settler.getWork().setCatchUp(clock - DAY, clock);
        CatchUp.runNow(level, List.of(settler));
        check.accept(settler);
        done(helper, settler, forced);
        helper.succeed();
    }

    /** A Researcher that is also the Teacher of the desk beside it, with the material in its own desk. */
    static Settler teachingResearcher(GameTestHelper helper, ItemStack material) {
        Settler settler = researcher(helper, material);
        TestSettlements.setBlock(helper, TEACHERS_DESK, ModBlocks.TEACHERS_DESK.get());
        assignTeacher(helper, settler, TEACHERS_DESK);
        return settler;
    }

    private static void assignTeacher(GameTestHelper helper, Settler settler, BlockPos desk) {
        helper.assertTrue(SettlementWorld.assign(helper.getLevel(), helper.absolutePos(desk), settler, ModJobs.TEACHER.get())
                == JobAssignments.AssignResult.OK, "Teacher assigned");
    }

    static void choose(GameTestHelper helper, Settler settler, Job job, Identifier improvement) {
        helper.assertTrue(settler.getImprovements().choose(job, Optional.of(improvement)), "Chosen: " + improvement);
    }

    static Progress own(Settler settler, Identifier improvement) {
        return settler.getImprovements().progress(ModJobs.RESEARCHER.get(), improvement);
    }

    static Progress teacher(Settler settler, Identifier improvement) {
        return settler.getImprovements().progress(ModJobs.TEACHER.get(), improvement);
    }

    /** The EXP towards next tiers over both jobs. */
    private static int shared(Settler settler) {
        return progresses(settler).mapToInt(Progress::exp).sum();
    }

    private static long targets(Settler settler) {
        return progresses(settler).filter(progress -> progress.exp() > 0).count();
    }

    static java.util.stream.Stream<Progress> progresses(Settler settler) {
        return java.util.stream.Stream.of(ModJobs.RESEARCHER.get(), ModJobs.TEACHER.get())
                .flatMap(job -> Improvements.forJob(job).keySet().stream().map(id -> settler.getImprovements().progress(job, id)));
    }
}
