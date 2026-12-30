package com.gilfort.civmod.gametest;

import static com.gilfort.civmod.gametest.ResearcherGameTests.skill;
import static com.gilfort.civmod.gametest.ResearcherShareGameTests.choose;
import static com.gilfort.civmod.gametest.ResearcherShareGameTests.own;
import static com.gilfort.civmod.gametest.ResearcherShareGameTests.study;
import static com.gilfort.civmod.gametest.ResearcherShareGameTests.teacher;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.improvement.Improvement;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.improvement.SettlerImprovements.Progress;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModJobs;

import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for Deep Study (vault {@code Jobs/Researcher.md}, ticket #543), set up as in {@link ResearcherShareGameTests}:
 * one nether brick gives 3 EXP and a share of 1.5 without Deep Study.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ResearcherDeepStudyGameTests {

    private ResearcherDeepStudyGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "researcher_deep_study_share", ResearcherDeepStudyGameTests::largerShare);
            register(helper, "researcher_deep_study_master", ResearcherDeepStudyGameTests::masterShare);
            register(helper, "researcher_deep_study_researched", ResearcherDeepStudyGameTests::researched);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** Two tiers make the share 60 %: 1.8 per brick. */
    private static void largerShare(GameTestHelper helper) {
        study(helper, 20, settler -> {
            deepStudy(settler, 2);
            choose(helper, settler, ModJobs.TEACHER.get(), Improvements.BRISK_STEP);
        }, settler -> helper.assertTrue(teacher(settler, Improvements.BRISK_STEP).exp() == 36,
                "20 x 1.8: " + teacher(settler, Improvements.BRISK_STEP)));
    }

    /** At level 100 all three tiers make it 90 %: 2.7 per brick. */
    private static void masterShare(GameTestHelper helper) {
        study(helper, 10, settler -> {
            ResearcherGameTests.setDeskLevel(helper, 5);
            settler.getSkills().set(ModJobs.RESEARCHER.get(), new SettlerSkills.Skill(100, 0));
            deepStudy(settler, 3);
            choose(helper, settler, ModJobs.TEACHER.get(), Improvements.BRISK_STEP);
        }, settler -> helper.assertTrue(teacher(settler, Improvements.BRISK_STEP).exp() == 27,
                "10 x 2.7: " + teacher(settler, Improvements.BRISK_STEP)));
    }

    /** Deep Study is chosen for the Researcher job like any improvement and takes the share, not the skill EXP. */
    private static void researched(GameTestHelper helper) {
        helper.assertTrue(Improvements.get(Improvements.DEEP_STUDY).map(Improvement::tiers).equals(Optional.of(List.of(
                new Improvement.Tier(200, 0), new Improvement.Tier(500, 20), new Improvement.Tier(1000, 40)))), "Three tiers");
        helper.assertTrue(Improvements.get(Improvements.DEEP_STUDY, ModJobs.TEACHER.get()).isEmpty(), "Only for the Researcher");
        study(helper, 4, settler -> choose(helper, settler, ModJobs.RESEARCHER.get(), Improvements.DEEP_STUDY), settler -> {
            helper.assertTrue(own(settler, Improvements.DEEP_STUDY).exp() == 6, "Share: " + own(settler, Improvements.DEEP_STUDY));
            helper.assertTrue(skill(settler).exp() == 12, "The skill gets the full 4 x 3 EXP: " + skill(settler));
        });
    }

    private static void deepStudy(Settler settler, int tier) {
        settler.getImprovements().set(ModJobs.RESEARCHER.get(), Improvements.DEEP_STUDY, new Progress(tier, 0, 0));
    }
}
