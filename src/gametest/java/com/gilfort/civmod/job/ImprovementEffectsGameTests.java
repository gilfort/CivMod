package com.gilfort.civmod.job;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.ScanResult;
import com.gilfort.civmod.gametest.CatchUpGameTests;
import com.gilfort.civmod.gametest.LumberjackGameTests;
import com.gilfort.civmod.improvement.Improvement;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.improvement.SettlerImprovements.Progress;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModJobs;

import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the tool care, hunger and walking speed improvements (vault {@code Systems/Job Improvements.md}). The class
 * lives in the job package because tool wear and hunger are package-private.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ImprovementEffectsGameTests {

    private static final int WEARS = 1000;

    private ImprovementEffectsGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "improvement_effect_data", ImprovementEffectsGameTests::data);
            register(helper, "improvement_effects", ImprovementEffectsGameTests::effects);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    private static void data(GameTestHelper helper) {
        check(helper, Improvements.CAREFUL_HANDS, 8);
        check(helper, Improvements.HEARTY_WORKER, 6);
        check(helper, Improvements.BRISK_STEP, 3);
        Improvement careful = Improvements.get(Improvements.CAREFUL_HANDS).orElseThrow();
        for (Job job : List.of(ModJobs.LUMBERJACK.get(), ModJobs.GUARD.get(), ModJobs.ARCHER.get(), ModJobs.FLETCHER.get(),
                ModJobs.COMPOSTER.get(), ModJobs.SIFTER.get())) {
            helper.assertTrue(careful.isFor(job), "Wears tools: " + job.id());
        }
        helper.assertFalse(careful.isFor(ModJobs.CLERK.get()) || careful.isFor(ModJobs.BAKER.get()), "No tools");
        for (Identifier id : List.of(Improvements.HEARTY_WORKER, Improvements.BRISK_STEP)) {
            Improvement all = Improvements.get(id).orElseThrow();
            helper.assertTrue(all.isFor(ModJobs.CLERK.get()) && all.isFor(ModJobs.ADVENTURER.get()) && all.isFor(ModJobs.BARD.get())
                    && all.isFor(ModJobs.GUARD.get()) && all.isFor(ModJobs.MINER.get()) && all.isFor(ModJobs.COOK.get()), "Every Job: " + id);
        }
        helper.succeed();
    }

    private static void check(GameTestHelper helper, Identifier id, int percent) {
        Improvement improvement = Improvements.get(id).orElseThrow();
        helper.assertValueEqual(improvement.percentPerTier(), percent, id + " percent");
        helper.assertValueEqual(improvement.tiers(), Improvements.get(Improvements.QUICK_WORK).orElseThrow().tiers(), id + " tiers");
    }

    /** Tier V of each on a working Lumberjack: 40 % less wear, 30 % less hunger at work, 15 % faster walking, only in the job. */
    private static void effects(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = CatchUpGameTests.lumberjack(helper, forced);
        boolean[] done = new boolean[1];
        helper.onEachTick(() -> {
            if (done[0] || settler.getWork().scan(settler.getJobs().get(0).jobBlock()).map(ScanResult::isEmpty).orElse(true)) {
                return;
            }
            SettlerJob job = settler.getJobs().get(0);
            double plainSpeed = settler.getAttributeValue(Attributes.MOVEMENT_SPEED);
            settler.getWork().decideNow(level);
            if (settler.getWork().activeJob().isEmpty()) {
                return;
            }
            done[0] = true;
            helper.assertValueEqual(settler.getAttributeValue(Attributes.MOVEMENT_SPEED), plainSpeed, "No tier, no stride");
            helper.assertValueEqual(wear(level, settler, job), WEARS, "No tier: every use wears");
            double hunger = SettlerMeals.hungerFactor(settler, job);
            helper.assertValueEqual(hunger, job.jobType().hungerFactor(), "No tier: full hunger");

            for (Identifier id : List.of(Improvements.CAREFUL_HANDS, Improvements.HEARTY_WORKER, Improvements.BRISK_STEP)) {
                settler.getImprovements().set(job.jobType(), id, new Progress(5, 0, 0));
            }
            int worn = wear(level, settler, job);
            helper.assertTrue(Math.abs(worn - WEARS * 0.6) < 80, "40 % less wear: " + worn);
            helper.assertTrue(Math.abs(SettlerMeals.hungerFactor(settler, job) - hunger * 0.7) < 1.0E-9, "30 % less hunger");
            settler.getWork().decideNow(level);
            helper.assertTrue(Math.abs(settler.getAttributeValue(Attributes.MOVEMENT_SPEED) - plainSpeed * 1.15) < 1.0E-9,
                    "15 % faster: " + settler.getAttributeValue(Attributes.MOVEMENT_SPEED));

            settler.removeJob(job.jobBlock());
            helper.assertValueEqual(settler.getAttributeValue(Attributes.MOVEMENT_SPEED), plainSpeed, "No stride without the job");
            helper.assertValueEqual(wear(level, settler, job), WEARS, "No care without the job");
            helper.assertValueEqual(SettlerMeals.hungerFactor(settler, job), hunger, "No saving without the job");
            settler.discard();
            helper.succeed();
        });
    }

    /** @return the durability a netherite axe loses to {@value #WEARS} uses in that job */
    private static int wear(ServerLevel level, Settler settler, SettlerJob job) {
        ItemStack axe = new ItemStack(Items.NETHERITE_AXE);
        SettlerTools.wear(level, settler, job, axe, WEARS);
        return axe.getDamageValue();
    }
}
