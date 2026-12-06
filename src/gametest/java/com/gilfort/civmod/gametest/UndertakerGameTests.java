package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.block.JobBlockSettlers;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.JobBalancing;
import com.gilfort.civmod.job.TestUndertaker;
import com.gilfort.civmod.job.UndertakerNumbers;
import com.gilfort.civmod.menu.DeadTab;
import com.gilfort.civmod.menu.JobBlockTabs;
import com.gilfort.civmod.menu.StorageTab;
import com.gilfort.civmod.menu.WorkersTab;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Mortuary and the Undertaker job (vault {@code Jobs/Undertaker.md}, spec #400, ticket #402): the block
 * and the job, its recipe and drop, the datapack numbers, a settler that takes the job and has no work yet, and the loss
 * of the Mortuary. The pure level numbers are in {@code UndertakerRulesGameTests}.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class UndertakerGameTests {

    /** The simulated hours of {@link #catchUpPassesTimeOn}. */
    private static final int HOURS = 6;
    private static final double WORK_TICKS = 1000.0;

    private UndertakerGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "undertaker_job_registry_and_block", UndertakerGameTests::registryAndBlock);
            register(helper, "undertaker_job_datapack_numbers", UndertakerGameTests::datapackNumbers);
            register(helper, "undertaker_job_skipped_without_work", UndertakerGameTests::skippedWithoutWork);
            register(helper, "undertaker_job_next_job_runs", UndertakerGameTests::nextJobRuns);
            register(helper, "undertaker_job_lost_mortuary_laborer", UndertakerGameTests::lostMortuary);
            register(helper, "undertaker_job_catch_up_passes_time_on", UndertakerGameTests::catchUpPassesTimeOn);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /**
     * The Undertaker is a Service Job with a hunger factor of 0.5, offered by the Mortuary, which holds one Undertaker on
     * every level, crafts from planks, a bone and a barrel, has the Workers and Storage tabs, and drops as an item that
     * keeps its level.
     */
    private static void registryAndBlock(GameTestHelper helper) {
        Job undertaker = ModJobs.UNDERTAKER.get();
        helper.assertTrue(undertaker.category() == JobCategory.SERVICE, "The Undertaker is a Service Job");
        helper.assertTrue(undertaker.id().equals(CivMod.id("undertaker")), "Registered as civmod:undertaker");
        helper.assertTrue(undertaker.hungerFactor() == 0.5, "Hunger factor " + undertaker.hungerFactor());
        helper.assertTrue(ModBlocks.MORTUARY.get().getJobType() == undertaker, "The Mortuary offers the Undertaker");
        for (int level = 1; level <= 5; level++) {
            helper.assertTrue(JobBlockSettlers.settlers(undertaker, level) == 1,
                    "Undertakers at level " + level + ": " + JobBlockSettlers.settlers(undertaker, level));
        }
        helper.assertTrue(JobBlockTabs.of(undertaker).stream().map(Object::getClass).toList().equals(List.of(WorkersTab.class, StorageTab.class, DeadTab.class)),
                "Workers, Storage and Dead tabs: " + JobBlockTabs.of(undertaker));
        assertRecipe(helper);
        assertDropKeepsLevel(helper);
        helper.succeed();
    }

    private static void assertRecipe(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ItemStack planks = new ItemStack(Items.OAK_PLANKS);
        CraftingInput input = CraftingInput.of(3, 2,
                List.of(planks, new ItemStack(Items.BONE), planks, planks, new ItemStack(Items.BARREL), planks));
        Item mortuary = ModItems.MORTUARY.get();
        helper.assertTrue(level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, input, level)
                .filter(recipe -> recipe.value().assemble(input).is(mortuary)).isPresent(), "Planks, a bone and a barrel craft the Mortuary");
    }

    private static void assertDropKeepsLevel(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, ModBlocks.MORTUARY.get());
        BlockEntity entity = level.getBlockEntity(helper.absolutePos(pos));
        ItemStack source = new ItemStack(ModItems.MORTUARY.get());
        source.set(ModDataComponents.JOB_LEVEL.get(), 4);
        entity.applyComponentsFromItemStack(source);
        List<ItemStack> drops = Block.getDrops(helper.getBlockState(pos), level, helper.absolutePos(pos), entity);
        helper.assertTrue(drops.size() == 1 && drops.get(0).is(ModItems.MORTUARY.get())
                && drops.get(0).getOrDefault(ModDataComponents.JOB_LEVEL.get(), 1) == 4, "Drops itself with its level: " + drops);
    }

    /**
     * The shipped {@code civmod_jobs/undertaker.json} loads with the numbers of the spec, a later file changes only what it
     * names and a number out of range is refused.
     */
    private static void datapackNumbers(GameTestHelper helper) {
        Job undertaker = ModJobs.UNDERTAKER.get();
        JobBalancing loaded = JobBalancing.of(undertaker);
        helper.assertTrue(loaded.baseExp().equals(Optional.of(100)), "base_exp in the file: " + loaded.baseExp());
        UndertakerNumbers expected = new UndertakerNumbers(Optional.of(30), Optional.of(new UndertakerNumbers.KeepChance(0.25, 25.0)),
                Optional.of(new UndertakerNumbers.BySkill(10.0, 40.0)), Optional.of(new UndertakerNumbers.BySkill(4.0, 10.0)), Optional.of(2));
        helper.assertTrue(loaded.undertaker().equals(Optional.of(expected)), "The file names every Undertaker number: " + loaded.undertaker());
        UndertakerNumbers merged = JobBalancing.merge(List.<JsonElement>of(
                JsonParser.parseString("{\"undertaker\": {\"ceremony_seconds\": 10, \"gravestone_stock\": 5}}"),
                JsonParser.parseString("{\"undertaker\": {\"gravestone_stock\": 3}}"))).undertaker().orElseThrow();
        helper.assertTrue(merged.ceremonySecondsOrDefault() == 10 && merged.gravestoneStockOrDefault() == 3, "Merged per field: " + merged);
        helper.assertTrue(merged.keepChanceOrDefault().equals(new UndertakerNumbers.KeepChance(0.25, 25.0))
                && merged.extraHeartsOrDefault().equals(new UndertakerNumbers.BySkill(4.0, 10.0)), "What no file names keeps its default: " + merged);
        helper.assertTrue(refused("{\"undertaker\": {\"ceremony_seconds\": 0}}"), "A ceremony of no time is refused");
        helper.assertTrue(refused("{\"undertaker\": {\"keep_chance\": {\"percent_per_level\": 0.25, \"max_percent\": 101}}}"),
                "A keep chance above 100 percent is refused");
        helper.assertTrue(refused("{\"undertaker\": {\"extra_hearts\": {\"at_skill_1\": -1, \"at_skill_100\": 10}}}"), "Negative hearts are refused");
        helper.assertTrue(refused("{\"undertaker\": {\"gravestone_stock\": 65}}"), "A stock beyond a stack is refused");
        helper.succeed();
    }

    private static boolean refused(String file) {
        try {
            JobBalancing.merge(List.<JsonElement>of(JsonParser.parseString(file)));
            return false;
        } catch (IllegalStateException e) {
            return true;
        }
    }

    /** A settler takes the job at a Mortuary, has no work without a death and stays idle: no EXP, not at the block. */
    private static void skippedWithoutWork(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("mortuary"), CivMod.id("undertaker"));
        Settler undertaker = scene.performer();
        helper.assertTrue(undertaker.getJobs().size() == 1 && undertaker.getJobs().get(0).jobType() == scene.job(), "Took the job");
        helper.startSequence()
                .thenExecute(() -> undertaker.getWork().decideNow(level))
                .thenIdle(60)
                .thenExecute(() -> {
                    helper.assertFalse(ServiceGameTests.works(undertaker, scene.job()), "The job is skipped: " + undertaker.getWork().activeJob());
                    helper.assertTrue(ServiceGameTests.exp(undertaker, scene.job()) == 0, "No EXP without work");
                    ServiceGameTests.cleanUp(level, scene);
                })
                .thenSucceed();
    }

    /** With a job after the Undertaker's, the settler works that one while the Undertaker has nothing to do. */
    private static void nextJobRuns(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("mortuary"), CivMod.id("undertaker"));
        Settler undertaker = scene.performer();
        CorpseGameTests.workplace(helper, new BlockPos(5, 1, 1), ModBlocks.INFIRMARY.get(), undertaker, ModJobs.DOCTOR.get());
        helper.assertTrue(undertaker.getJobs().get(0).jobType() == scene.job(), "The Undertaker job comes first: " + undertaker.getJobs());
        helper.startSequence()
                .thenExecute(() -> undertaker.getWork().decideNow(level))
                .thenWaitUntil(() -> helper.assertTrue(ServiceGameTests.works(undertaker, ModJobs.DOCTOR.get()),
                        "The next job runs: " + undertaker.getWork().activeJob()))
                .thenExecute(() -> {
                    helper.assertTrue(ServiceGameTests.exp(undertaker, scene.job()) == 0, "No EXP as Undertaker");
                    ServiceGameTests.cleanUp(level, scene);
                })
                .thenSucceed();
    }

    /** A Mortuary that is broken takes the job from its Undertaker, which then has no job of its own and works as a Laborer. */
    private static void lostMortuary(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("mortuary"), CivMod.id("undertaker"));
        Settler undertaker = scene.performer();
        level.destroyBlock(helper.absolutePos(ServiceGameTests.JOB_BLOCK), false);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(undertaker.getJobs().isEmpty(), "The job is gone: " + undertaker.getJobs()))
                .thenExecute(() -> undertaker.getWork().decideNow(level))
                .thenIdle(20)
                .thenExecute(() -> {
                    helper.assertFalse(ServiceGameTests.works(undertaker, scene.job()), "Not working as Undertaker: " + undertaker.getWork().activeJob());
                    ServiceGameTests.cleanUp(level, scene);
                })
                .thenSucceed();
    }

    /** Catch-up simulates nothing for the Undertaker, earns no EXP and leaves all of the work time for the next job. */
    private static void catchUpPassesTimeOn(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("mortuary"), CivMod.id("undertaker"));
        Settler undertaker = scene.performer();
        helper.assertTrue(TestUndertaker.passesTimeOn(level, undertaker, WORK_TICKS), "The loop passes all work time on");
        long from = level.getOverworldClockTime() - DayClock.DAY_TICKS;
        undertaker.getWork().setCatchUp(from, from + HOURS * DayClock.HOUR_TICKS);
        CatchUp.runNow(level, List.of(undertaker));
        helper.assertTrue(ServiceGameTests.exp(undertaker, scene.job()) == 0, "No EXP from missed time");
        ServiceGameTests.cleanUp(level, scene);
        helper.succeed();
    }
}
