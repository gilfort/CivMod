package com.gilfort.civmod.gametest;

import static com.gilfort.civmod.gametest.ResearcherGameTests.done;
import static com.gilfort.civmod.gametest.ResearcherGameTests.researcher;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.chronicle.DiaryEntry;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.improvement.SettlerImprovements.Progress;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Researcher's surprise (vault {@code Jobs/Researcher.md}, ticket #544). The test data adds a netherite
 * scrap that is always used up, always surprises and gives 1 EXP, a share of half a point. The other test materials never
 * surprise. The settlers are Researcher first and Teacher second.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ResearcherSurpriseGameTests {

    private static final BlockPos TEACHERS_DESK = new BlockPos(5, 1, 1);
    private static final long DAY = 24_000L;

    private ResearcherSurpriseGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "researcher_surprise_unchosen", ResearcherSurpriseGameTests::unchosen);
            register(helper, "researcher_surprise_fills_tiers", ResearcherSurpriseGameTests::fillsTiers);
            register(helper, "researcher_surprise_without_target", ResearcherSurpriseGameTests::withoutTarget);
            register(helper, "researcher_surprise_bubble", ResearcherSurpriseGameTests::bubble);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** 500 EXP go into an improvement the settler did not choose: tier I, and the rest is lost for want of the skill. */
    private static void unchosen(GameTestHelper helper) {
        study(helper, settler -> choose(helper, settler, ModJobs.TEACHER.get(), Improvements.BRISK_STEP), settler -> {
            Progress chosen = settler.getImprovements().progress(ModJobs.TEACHER.get(), Improvements.BRISK_STEP);
            helper.assertTrue(chosen.equals(new Progress(0, 0, 50)), "The chosen one gets only the share: " + chosen);
            List<Progress> gifted = progresses(settler).filter(progress -> progress.tier() > 0 || progress.exp() > 0).toList();
            helper.assertTrue(gifted.equals(List.of(new Progress(1, 0, 0))), "One other improvement: " + gifted);
            helper.assertTrue(diary(settler).equals(List.of("research_surprise")), "Written down: " + diary(settler));
            helper.assertFalse(hasBubble(settler), "No bubble while caught up: " + settler.getWork().recentThoughts());
        });
    }

    /** With the skill for tier II the 500 EXP go on: 200 for tier I, the other 300 towards tier II. */
    private static void fillsTiers(GameTestHelper helper) {
        study(helper, settler -> {
            settler.getSkills().set(ModJobs.TEACHER.get(), new SettlerSkills.Skill(20, 0));
            finishAllButBriskTeaching(settler);
        }, settler -> {
            Progress gifted = settler.getImprovements().progress(ModJobs.TEACHER.get(), Improvements.BRISK_STEP);
            helper.assertTrue(gifted.equals(new Progress(1, 300, 65)), "Share and surprise: " + gifted);
        });
    }

    /** The only open improvement is the chosen one: the surprise is lost. */
    private static void withoutTarget(GameTestHelper helper) {
        study(helper, settler -> {
            finishAllButBriskTeaching(settler);
            choose(helper, settler, ModJobs.TEACHER.get(), Improvements.BRISK_STEP);
        }, settler -> {
            Progress chosen = settler.getImprovements().progress(ModJobs.TEACHER.get(), Improvements.BRISK_STEP);
            helper.assertTrue(chosen.equals(new Progress(0, 0, 65)), "The share only: " + chosen);
            helper.assertTrue(diary(settler).isEmpty(), "Nothing written: " + diary(settler));
        });
    }

    /** At the desk the surprise shows a speech bubble. */
    private static void bubble(GameTestHelper helper) {
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = teachingResearcher(helper);
        settler.getWork().decideNow(helper.getLevel());
        helper.succeedWhen(() -> {
            helper.assertTrue(hasBubble(settler), "Bubble: " + settler.getWork().recentThoughts());
            helper.assertTrue(diary(settler).equals(List.of("research_surprise")), "Written down: " + diary(settler));
            done(helper, settler, forced);
        });
    }

    private static boolean hasBubble(Settler settler) {
        return settler.getWork().recentThoughts().stream().anyMatch(show -> show.bubble() == ThoughtBubble.RESEARCH_SURPRISE);
    }

    /** Deep Study is finished with the others, so the share is 65 %: 0.65 of the 1 EXP. */
    private static void finishAllButBriskTeaching(Settler settler) {
        for (Job job : List.of(ModJobs.RESEARCHER.get(), ModJobs.TEACHER.get())) {
            Improvements.forJob(job).entrySet().stream()
                    .filter(entry -> job != ModJobs.TEACHER.get() || !entry.getKey().equals(Improvements.BRISK_STEP))
                    .forEach(entry -> settler.getImprovements().set(job, entry.getKey(),
                            new Progress(entry.getValue().tiers().size(), 0, 0)));
        }
    }

    /** A Researcher that also teaches, set up, catches up a day with one surprising item in its desk. */
    private static void study(GameTestHelper helper, Consumer<Settler> setUp, Consumer<Settler> check) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = teachingResearcher(helper);
        setUp.accept(settler);
        long clock = level.getOverworldClockTime();
        settler.getWork().setCatchUp(clock - DAY, clock);
        CatchUp.runNow(level, List.of(settler));
        check.accept(settler);
        done(helper, settler, forced);
        helper.succeed();
    }

    private static Settler teachingResearcher(GameTestHelper helper) {
        Settler settler = researcher(helper, new ItemStack(Items.NETHERITE_SCRAP));
        TestSettlements.setBlock(helper, TEACHERS_DESK, ModBlocks.TEACHERS_DESK.get());
        helper.assertTrue(SettlementWorld.assign(helper.getLevel(), helper.absolutePos(TEACHERS_DESK), settler, ModJobs.TEACHER.get())
                == JobAssignments.AssignResult.OK, "Teacher assigned");
        return settler;
    }

    private static void choose(GameTestHelper helper, Settler settler, Job job, Identifier improvement) {
        helper.assertTrue(settler.getImprovements().choose(job, Optional.of(improvement)), "Chosen: " + improvement);
    }

    private static Stream<Progress> progresses(Settler settler) {
        return Stream.of(ModJobs.RESEARCHER.get(), ModJobs.TEACHER.get())
                .flatMap(job -> Improvements.forJob(job).keySet().stream().map(id -> settler.getImprovements().progress(job, id)));
    }

    /** The types of the research entries of the diary. */
    private static List<String> diary(Settler settler) {
        return settler.getPast().chronicle().entries().stream().map(DiaryEntry::type).map(Identifier::getPath)
                .filter(type -> type.startsWith("research")).toList();
    }
}
