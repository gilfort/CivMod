package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.block.JobBlockSettlers;
import com.gilfort.civmod.job.DoctorNumbers;
import com.gilfort.civmod.job.JobBalancing;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.menu.JobBlockTabs;
import com.gilfort.civmod.menu.StorageTab;
import com.gilfort.civmod.menu.WorkersTab;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.SettlementWorld;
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
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Infirmary and the Doctor job (vault {@code Jobs/Doctor.md}, spec #368, ticket #369): the block and the
 * job, its recipe and drop, a settler taking the job and standing at the block, and the datapack numbers. The treatments
 * are in {@link DoctorTreatmentGameTests}.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class DoctorGameTests {

    /** How far from the middle of its Infirmary a Doctor that arrived stands at most: the shell's reach of 2.5 and a bit. */
    private static final double AT_BLOCK = 3.0;

    private DoctorGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "doctor_registry_and_block", DoctorGameTests::registryAndBlock);
            register(helper, "doctor_stands_at_infirmary", DoctorGameTests::standsAtInfirmary);
            register(helper, "doctor_datapack_numbers", DoctorGameTests::datapackNumbers);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /**
     * The Doctor is a Service Job offered by the Infirmary, which holds 1 / 1 / 2 / 2 / 3 Doctors, crafts from planks, a
     * golden apple and a barrel, has the Workers and Storage tabs, and drops as an item that keeps its level.
     */
    private static void registryAndBlock(GameTestHelper helper) {
        helper.assertTrue(ModJobs.DOCTOR.get().category() == JobCategory.SERVICE, "The Doctor is a Service Job");
        helper.assertTrue(ModJobs.DOCTOR.get().id().equals(CivMod.id("doctor")), "Registered as civmod:doctor");
        helper.assertTrue(ModBlocks.INFIRMARY.get().getJobType() == ModJobs.DOCTOR.get(), "The Infirmary offers the Doctor");
        int[] expected = {1, 1, 2, 2, 3};
        for (int level = 1; level <= expected.length; level++) {
            helper.assertTrue(JobBlockSettlers.settlers(ModJobs.DOCTOR.get(), level) == expected[level - 1],
                    "Doctors at level " + level + ": " + JobBlockSettlers.settlers(ModJobs.DOCTOR.get(), level));
        }
        helper.assertTrue(JobBlockTabs.of(ModJobs.DOCTOR.get()).stream().map(Object::getClass).toList()
                .equals(List.of(WorkersTab.class, StorageTab.class)), "Workers and Storage tabs only: " + JobBlockTabs.of(ModJobs.DOCTOR.get()));
        assertRecipe(helper);
        assertDropKeepsLevel(helper);
        helper.succeed();
    }

    private static void assertRecipe(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ItemStack planks = new ItemStack(Items.OAK_PLANKS);
        CraftingInput input = CraftingInput.of(3, 2,
                List.of(planks, new ItemStack(Items.GOLDEN_APPLE), planks, planks, new ItemStack(Items.BARREL), planks));
        Item infirmary = ModItems.INFIRMARY.get();
        helper.assertTrue(level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, input, level)
                .filter(recipe -> recipe.value().assemble(input).is(infirmary)).isPresent(), "Planks, golden apple and barrel craft the Infirmary");
    }

    private static void assertDropKeepsLevel(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, ModBlocks.INFIRMARY.get());
        BlockEntity entity = level.getBlockEntity(helper.absolutePos(pos));
        ItemStack source = new ItemStack(ModItems.INFIRMARY.get());
        source.set(ModDataComponents.JOB_LEVEL.get(), 3);
        entity.applyComponentsFromItemStack(source);
        List<ItemStack> drops = Block.getDrops(helper.getBlockState(pos), level, helper.absolutePos(pos), entity);
        helper.assertTrue(drops.size() == 1 && drops.get(0).is(ModItems.INFIRMARY.get())
                && drops.get(0).getOrDefault(ModDataComponents.JOB_LEVEL.get(), 1) == 3, "Drops itself with its level: " + drops);
    }

    /** A settler takes the job at a level 1 Infirmary, which has no second place, walks to the block and stays there. */
    private static void standsAtInfirmary(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("infirmary"), CivMod.id("doctor"));
        Settler doctor = scene.performer();
        Vec3 away = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(9, 1, 6)));
        doctor.snapTo(away.x, away.y, away.z, 0.0F, 0.0F);
        BlockPos infirmary = helper.absolutePos(ServiceGameTests.JOB_BLOCK);
        Settler second = ServiceGameTests.settler(helper, scene.settlement(), away, "Second", true);
        second.setNoAi(true);
        helper.assertTrue(SettlementWorld.assign(level, infirmary, second, scene.job()) != JobAssignments.AssignResult.OK,
                "A level 1 Infirmary takes one Doctor");
        helper.startSequence()
                .thenExecute(() -> doctor.getWork().decideNow(level))
                .thenWaitUntil(() -> helper.assertTrue(ServiceGameTests.horizontalDistance(helper, doctor, ServiceGameTests.JOB_BLOCK) < AT_BLOCK,
                        "The Doctor walks to its Infirmary, status " + doctor.getWork().status(infirmary)))
                .thenIdle(100)
                .thenExecute(() -> {
                    ShownJobGameTests.assertShows(helper, doctor, ModJobs.DOCTOR.get());
                    helper.assertTrue(ServiceGameTests.works(doctor, scene.job()), "Works as Doctor: " + doctor.getWork().activeJob());
                    helper.assertTrue(doctor.getWork().status(infirmary) == JobStatus.SERVING, "Status " + doctor.getWork().status(infirmary));
                    helper.assertTrue(ServiceGameTests.horizontalDistance(helper, doctor, ServiceGameTests.JOB_BLOCK) < AT_BLOCK, "Stays at the block");
                    helper.assertTrue(ServiceGameTests.exp(doctor, scene.job()) == 0, "No EXP for standing there");
                    ServiceGameTests.cleanUp(level, scene, second);
                })
                .thenSucceed();
    }

    /**
     * The shipped {@code civmod_jobs/doctor.json} loads with the numbers of the spec, a later file changes only what it
     * names and a number out of range is refused.
     */
    private static void datapackNumbers(GameTestHelper helper) {
        Job doctor = ModJobs.DOCTOR.get();
        JobBalancing loaded = JobBalancing.of(doctor);
        helper.assertTrue(loaded.baseExp().equals(Optional.of(1)), "base_exp in the file: " + loaded.baseExp());
        helper.assertTrue(doctor.hungerFactor() == 0.5, "Hunger factor " + doctor.hungerFactor());
        DoctorNumbers expected = new DoctorNumbers(Optional.of(new DoctorNumbers.TreatmentSeconds(10, 2)), Optional.of(2), Optional.of(2),
                Optional.of(12), Optional.of(shippedStock()));
        helper.assertTrue(loaded.doctor().equals(Optional.of(expected)), "The file names every Doctor number: " + loaded.doctor());
        DoctorNumbers merged = JobBalancing.merge(List.<JsonElement>of(
                JsonParser.parseString("{\"doctor\": {\"points_per_dose\": 3, \"beds_per_level\": 4}}"),
                JsonParser.parseString("{\"doctor\": {\"beds_per_level\": 1}}"))).doctor().orElseThrow();
        helper.assertTrue(merged.pointsPerDoseOrDefault() == 3 && merged.bedsPerLevelOrDefault() == 1, "Merged per field: " + merged);
        helper.assertTrue(merged.treatmentSecondsOrDefault().equals(new DoctorNumbers.TreatmentSeconds(10, 2))
                && merged.stockByLevelOrDefault().equals(shippedStock()), "What no file names keeps its default: " + merged);
        helper.assertTrue(refused("{\"doctor\": {\"points_per_dose\": 0}}"), "A dose of nothing is refused");
        helper.assertTrue(refused("{\"doctor\": {\"bed_radius\": 65}}"), "A bed radius beyond 64 blocks is refused");
        helper.assertTrue(refused("{\"doctor\": {\"treatment_seconds\": {\"at_skill_1\": 0, \"at_skill_100\": 2}}}"),
                "A treatment of no time is refused");
        helper.assertTrue(refused("{\"doctor\": {\"stock_by_level\": {\"water_bottles\": [2, 3, 4, 6], \"kelp\": [64, 64, 64, 64, 64], "
                + "\"healing_potions\": [2, 3, 4, 6, 8], \"regeneration_potions\": [2, 3, 4, 6, 8]}}}"), "A level without a number is refused");
        helper.succeed();
    }

    private static DoctorNumbers.Stock shippedStock() {
        List<Integer> bottles = List.of(2, 3, 4, 6, 8);
        return new DoctorNumbers.Stock(bottles, List.of(64, 64, 64, 64, 64), bottles, bottles);
    }

    private static boolean refused(String file) {
        try {
            JobBalancing.merge(List.<JsonElement>of(JsonParser.parseString(file)));
            return false;
        } catch (IllegalStateException e) {
            return true;
        }
    }
}
