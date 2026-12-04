package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.TestDoctor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.InfirmaryState;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the heal pool (vault {@code Jobs/Doctor.md}, spec #368, ticket #374): the Doctor uses up potions, keeps
 * their value as points of its Infirmary and hands them out to patients standing, within the limit of its skill. The
 * stock lies in the Infirmary itself, as in {@link DoctorTreatmentGameTests}.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class DoctorPoolGameTests {

    private static final BlockPos NEAR_INFIRMARY = new BlockPos(6, 1, 4);

    private DoctorPoolGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "doctor_pool_two_per_treatment", DoctorPoolGameTests::twoPerTreatment);
            register(helper, "doctor_pool_serves_minor_patients", DoctorPoolGameTests::servesMinorPatients);
            register(helper, "doctor_pool_full_after_six", DoctorPoolGameTests::fullAfterSix);
            register(helper, "doctor_pool_cheapest_first", DoctorPoolGameTests::cheapestFirst);
            register(helper, "doctor_pool_severe_up_to_six", DoctorPoolGameTests::severeUpToSix);
            register(helper, "doctor_pool_doctor_itself", DoctorPoolGameTests::doctorItself);
            register(helper, "doctor_pool_several_potions", DoctorPoolGameTests::severalPotions);
            register(helper, "doctor_pool_dose_gone", DoctorPoolGameTests::doseGone);
            register(helper, "doctor_pool_saved", DoctorPoolGameTests::saved);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- helpers

    /** A drinkable potion with exactly this effect, for strengths vanilla has no potion of. */
    private static ItemStack potion(MobEffectInstance effect) {
        ItemStack stack = new ItemStack(Items.POTION);
        stack.set(DataComponents.POTION_CONTENTS, new PotionContents(Optional.empty(), Optional.empty(), List.of(effect), Optional.empty()));
        return stack;
    }

    /** Instant Health IV, worth 32 points. */
    private static ItemStack healingFour() {
        return potion(new MobEffectInstance(MobEffects.INSTANT_HEALTH, 1, 3));
    }

    private static ItemStack water() {
        return PotionContents.createItemStack(Items.POTION, Potions.WATER);
    }

    /** Puts the stacks into the first slots of the Infirmary. */
    private static void stock(GameTestHelper helper, ItemStack... stacks) {
        for (int slot = 0; slot < stacks.length; slot++) {
            DoctorTreatmentGameTests.inventory(helper).setItem(slot, stacks[slot]);
        }
    }

    /** How many of exactly this thing lie in the Infirmary. */
    private static int count(GameTestHelper helper, ItemStack item) {
        Container chest = DoctorTreatmentGameTests.inventory(helper);
        int count = 0;
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            if (ItemStack.isSameItemSameComponents(chest.getItem(slot), item)) {
                count += chest.getItem(slot).getCount();
            }
        }
        return count;
    }

    private static SettlementBlock infirmaryBlock(GameTestHelper helper) {
        return JobBlockSite.blockAt(helper.getLevel(), helper.absolutePos(ServiceGameTests.JOB_BLOCK)).orElseThrow();
    }

    private static int pool(GameTestHelper helper) {
        return infirmaryBlock(helper).infirmary().pool();
    }

    /**
     * The points of every treatment from now on, one entry each, read from the Doctor's EXP: 1 per point on a level 1
     * Infirmary.
     */
    private static List<Integer> treatments(GameTestHelper helper, ServiceGameTests.Scene scene) {
        List<Integer> handed = new ArrayList<>();
        int[] before = {DoctorTreatmentGameTests.totalExp(scene.performer(), scene.job())};
        helper.onEachTick(() -> {
            int exp = DoctorTreatmentGameTests.totalExp(scene.performer(), scene.job());
            if (exp != before[0]) {
                handed.add(exp - before[0]);
                before[0] = exp;
            }
        });
        return handed;
    }

    private static int sum(List<Integer> points) {
        return points.stream().mapToInt(Integer::intValue).sum();
    }

    private static Settler patient(GameTestHelper helper, ServiceGameTests.Scene scene, float health) {
        return DoctorTreatmentGameTests.patient(helper, scene, NEAR_INFIRMARY, "Patient", health);
    }

    // ---------------------------------------------------------------- tests

    /**
     * A Doctor of skill 1 hands out 2 points of a Healing IV in one treatment: the potion is used up, 30 points stay in
     * the pool, the empty bottle goes to the drop-off point (the Infirmary) and the Doctor earns 2 EXP.
     */
    private static void twoPerTreatment(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        stock(helper, healingFour());
        Settler patient = patient(helper, scene, 12.0F);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, scene.performer(), patient))
                .thenWaitUntil(() -> helper.assertTrue(pool(helper) > 0, "A potion went into the pool"))
                .thenExecute(() -> {
                    helper.assertValueEqual(pool(helper), 30, "32 points less one treatment of 2");
                    helper.assertValueEqual(DoctorTreatmentGameTests.totalExp(scene.performer(), scene.job()), 2, "2 points moved");
                    helper.assertTrue(patient.getHealth() >= 14.0F && patient.getHealth() <= 15.0F, "Healed by 2: " + patient.getHealth());
                    helper.assertValueEqual(DoctorTreatmentGameTests.stocked(helper, Items.POTION), 0, "The potion is used up");
                })
                .thenWaitUntil(() -> helper.assertValueEqual(DoctorTreatmentGameTests.stocked(helper, Items.GLASS_BOTTLE), 1,
                        "The empty bottle at the drop-off point"))
                .thenExecute(() -> ServiceGameTests.cleanUp(helper.getLevel(), scene, patient))
                .thenSucceed();
    }

    /**
     * Without water and kelp three minor patients are treated from one Potion of Regeneration II (18 points); the second
     * potion stays closed and what nobody needed stays in the pool.
     */
    private static void servesMinorPatients(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        ItemStack regeneration = PotionContents.createItemStack(Items.POTION, Potions.STRONG_REGENERATION);
        stock(helper, regeneration.copy(), regeneration.copy());
        Settler first = DoctorTreatmentGameTests.patient(helper, scene, new BlockPos(3, 1, 1), "First", 17.0F);
        Settler second = DoctorTreatmentGameTests.patient(helper, scene, new BlockPos(1, 1, 3), "Second", 19.0F);
        Settler third = DoctorTreatmentGameTests.patient(helper, scene, new BlockPos(3, 1, 3), "Third", 19.0F);
        List<Integer> handed = treatments(helper, scene);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, scene.performer(), first, second, third))
                .thenWaitUntil(() -> helper.assertTrue(
                        first.getHealth() == 20.0F && second.getHealth() == 20.0F && third.getHealth() == 20.0F,
                        "All full: " + first.getHealth() + ", " + second.getHealth() + ", " + third.getHealth()))
                .thenIdle(2)
                .thenExecute(() -> {
                    helper.assertValueEqual(count(helper, regeneration), 1, "One potion serves them all");
                    helper.assertValueEqual(pool(helper), 18 - sum(handed), "The rest stays in the pool after " + handed);
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, first, second, third);
                })
                .thenSucceed();
    }

    /**
     * A normal patient with 8 of 20 and no bed is treated standing from the pool: at skill 1 six treatments of at most 2
     * points, also when natural healing adds a point in between. The second Potion of Healing II is only opened when the
     * first one is used up.
     */
    private static void fullAfterSix(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        ItemStack healing = PotionContents.createItemStack(Items.POTION, Potions.STRONG_HEALING);
        stock(helper, healing.copy(), healing.copy());
        Settler patient = patient(helper, scene, 8.0F);
        List<Integer> handed = treatments(helper, scene);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, scene.performer(), patient))
                .thenWaitUntil(() -> helper.assertTrue(handed.size() == 1, "One treatment: " + handed))
                .thenExecute(() -> helper.assertValueEqual(count(helper, healing), 1, "One potion opened for it"))
                .thenWaitUntil(() -> helper.assertTrue(patient.getHealth() == 20.0F, "Full: " + patient.getHealth()))
                .thenIdle(2)
                .thenExecute(() -> {
                    helper.assertValueEqual(handed.size(), 6, "Treatments " + handed);
                    helper.assertTrue(handed.stream().allMatch(points -> points <= 2), "At most 2 points each: " + handed);
                    helper.assertValueEqual(count(helper, healing), 0, "Both potions opened");
                    helper.assertValueEqual(pool(helper), 16 - sum(handed), "The rest of 16 points");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
                })
                .thenSucceed();
    }

    /**
     * A minor patient gets water and kelp although a potion is there. A normal patient without a bed gets the pool and
     * leaves water and kelp alone.
     */
    private static void cheapestFirst(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        ItemStack healing = PotionContents.createItemStack(Items.POTION, Potions.STRONG_HEALING);
        stock(helper, water(), water(), new ItemStack(Items.KELP, 2), healing.copy());
        Settler minor = DoctorTreatmentGameTests.patient(helper, scene, new BlockPos(3, 1, 1), "Minor", 18.0F);
        Settler normal = DoctorTreatmentGameTests.patient(helper, scene, new BlockPos(6, 1, 4), "Normal", 20.0F);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, scene.performer(), minor))
                .thenWaitUntil(() -> helper.assertTrue(minor.getHealth() == 20.0F, "Full: " + minor.getHealth()))
                .thenExecute(() -> {
                    helper.assertValueEqual(count(helper, water()), 1, "A water bottle used for the minor patient");
                    helper.assertValueEqual(count(helper, healing), 1, "The potion stays closed");
                    helper.assertValueEqual(pool(helper), 0, "Nothing in the pool");
                    normal.setHealth(10.0F);
                    DoctorTreatmentGameTests.decide(helper, normal);
                })
                .thenWaitUntil(() -> helper.assertTrue(pool(helper) > 0, "The potion went into the pool"))
                .thenExecute(() -> {
                    helper.assertValueEqual(pool(helper), 6, "8 points less one treatment");
                    helper.assertValueEqual(count(helper, water()), 1, "No water for the normal patient");
                    helper.assertValueEqual(DoctorTreatmentGameTests.stocked(helper, Items.KELP), 1, "No kelp for it");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, minor, normal);
                })
                .thenSucceed();
    }

    /**
     * A severe patient without a bed gets points only until it is no longer severe (3 of 20: 2 points, then 1) and goes on
     * as a normal patient.
     */
    private static void severeUpToSix(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        stock(helper, healingFour());
        Settler patient = patient(helper, scene, 3.0F);
        List<Integer> handed = treatments(helper, scene);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, scene.performer(), patient))
                .thenWaitUntil(() -> helper.assertTrue(handed.size() >= 3, "Three treatments: " + handed))
                .thenExecute(() -> {
                    helper.assertTrue(handed.equals(List.of(2, 1, 2)), "Up to 6, then as normal: " + handed);
                    helper.assertValueEqual(pool(helper), 27, "32 less 5 points");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
                })
                .thenSucceed();
    }

    /** A severely hurt Doctor treats itself standing from the pool, with the full points of its skill. */
    private static void doctorItself(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        stock(helper, healingFour());
        Settler doctor = scene.performer();
        doctor.setHealth(5.0F);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, doctor))
                .thenWaitUntil(() -> helper.assertTrue(doctor.getHealth() > 5.0F, "Treated: " + doctor.getHealth()))
                .thenExecute(() -> {
                    helper.assertTrue(doctor.getHealth() == 7.0F, "2 points, not only up to 6: " + doctor.getHealth());
                    helper.assertValueEqual(pool(helper), 30, "Out of the pool");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene);
                })
                .thenSucceed();
    }

    /**
     * One treatment opens as many potions as it needs (two weak ones of 1 point each); a splash potion is left alone. With
     * pool and stock empty the patient is sent home.
     */
    private static void severalPotions(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        ItemStack weak = potion(new MobEffectInstance(MobEffects.REGENERATION, 50, 0));
        ItemStack splash = PotionContents.createItemStack(Items.SPLASH_POTION, Potions.STRONG_HEALING);
        stock(helper, splash.copy(), weak.copy(), weak.copy());
        Settler patient = patient(helper, scene, 12.0F);
        List<Integer> handed = treatments(helper, scene);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, scene.performer(), patient))
                .thenWaitUntil(() -> helper.assertTrue(handed.size() == 1, "One treatment: " + handed))
                .thenExecute(() -> {
                    helper.assertTrue(handed.equals(List.of(2)), "2 points: " + handed);
                    helper.assertValueEqual(count(helper, weak), 0, "Both opened");
                    helper.assertValueEqual(pool(helper), 0, "Nothing left over");
                })
                .thenWaitUntil(() -> {
                    DoctorTreatmentGameTests.decide(helper, patient);
                    helper.assertFalse(TestDoctor.visits(patient), "Sent home");
                })
                .thenWaitUntil(() -> helper.assertValueEqual(DoctorTreatmentGameTests.stocked(helper, Items.GLASS_BOTTLE), 2,
                        "Both bottles at the drop-off point"))
                .thenExecute(() -> {
                    helper.assertValueEqual(count(helper, splash), 1, "The splash potion stays");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
                })
                .thenSucceed();
    }

    /** Kelp that is gone before a dose is done does not send the patient home: the pool takes over. */
    private static void doseGone(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        stock(helper, water(), healingFour(), new ItemStack(Items.KELP));
        Settler patient = patient(helper, scene, 18.0F);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, scene.performer(), patient))
                // The patient has arrived and the dose is under way.
                .thenIdle(120)
                .thenExecute(() -> {
                    helper.assertTrue(patient.getHealth() == 18.0F, "Not done yet: " + patient.getHealth());
                    DoctorTreatmentGameTests.inventory(helper).setItem(2, ItemStack.EMPTY);
                })
                .thenWaitUntil(() -> helper.assertTrue(patient.getHealth() == 20.0F, "Full: " + patient.getHealth()))
                .thenExecute(() -> {
                    helper.assertValueEqual(pool(helper), 30, "From the pool");
                    helper.assertValueEqual(count(helper, water()), 1, "The water bottle stays");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
                })
                .thenSucceed();
    }

    /** The pool loads back with the world; a save from before the pool loads with an empty one. */
    private static void saved(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        BlockPos infirmary = helper.absolutePos(ServiceGameTests.JOB_BLOCK);
        SettlementData data = SettlementData.get(level);
        data.updateInfirmary(infirmaryBlock(helper), state -> state.withPool(17).withBed(infirmary.east(3)));

        var ops = level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        JsonElement written = SettlementData.CODEC.encodeStart(ops, data).getOrThrow();
        InfirmaryState loaded = InfirmaryBedGameTests.infirmaryOf(SettlementData.CODEC.parse(ops, written).getOrThrow(), infirmary);
        helper.assertValueEqual(loaded.pool(), 17, "The pool loads back");

        helper.assertTrue(InfirmaryBedGameTests.removeKey(written, "pool") > 0, "The save holds the pool: " + written);
        InfirmaryState old = InfirmaryBedGameTests.infirmaryOf(SettlementData.CODEC.parse(ops, written).getOrThrow(), infirmary);
        helper.assertValueEqual(old.pool(), 0, "An older save has an empty pool");
        helper.assertValueEqual(old.heads().size(), 1, "And keeps its beds");
        ServiceGameTests.cleanUp(level, scene);
        helper.succeed();
    }
}
