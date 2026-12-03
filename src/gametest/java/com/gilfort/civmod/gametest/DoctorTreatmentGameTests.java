package com.gilfort.civmod.gametest;

import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.job.SkillRules;
import com.gilfort.civmod.job.TestDoctor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementWorld;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the treatment of a minor injury (vault {@code Jobs/Doctor.md}, spec #368, ticket #373): a hurt settler
 * walks to the Infirmary, waits its turn and is treated standing with doses of water bottle and kelp. The stock lies in
 * the Infirmary itself, which has no Home Clerk, so nothing is ordered.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class DoctorTreatmentGameTests {

    /** A treatment takes 10 seconds at skill 1; the Doctor gains a level or two here, which takes off a few ticks. */
    private static final int ABOUT_ONE_TREATMENT = 190;

    private DoctorTreatmentGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "doctor_treat_scratch_in_two_doses", DoctorTreatmentGameTests::scratchInTwoDoses);
            register(helper, "doctor_treat_one_point_in_one_dose", DoctorTreatmentGameTests::onePointInOneDose);
            register(helper, "doctor_treat_order_of_arrival", DoctorTreatmentGameTests::orderOfArrival);
            register(helper, "doctor_treat_without_doctor", DoctorTreatmentGameTests::withoutDoctor);
            register(helper, "doctor_treat_without_material", DoctorTreatmentGameTests::withoutMaterial);
            register(helper, "doctor_treat_itself", DoctorTreatmentGameTests::treatsItself);
            register(helper, "doctor_treat_after_hours", DoctorTreatmentGameTests::afterHours);
            register(helper, "doctor_treat_meal_first", DoctorTreatmentGameTests::mealFirst);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** An Infirmary on a stone floor with its Doctor next to it. */
    private static ServiceGameTests.Scene infirmary(GameTestHelper helper) {
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("infirmary"), CivMod.id("doctor"));
        fed(helper, scene.performer());
        return scene;
    }

    /** A hurt settler of the settlement, some blocks from the Infirmary. */
    private static Settler patient(GameTestHelper helper, ServiceGameTests.Scene scene, BlockPos at, String name, float health) {
        Settler patient = ServiceGameTests.settler(helper, scene.settlement(), Vec3.atBottomCenterOf(helper.absolutePos(at)), name, true);
        fed(helper, patient);
        patient.setHealth(health);
        return patient;
    }

    /** Full, with the morning plan made, so no meal comes in between. */
    private static void fed(GameTestHelper helper, Settler settler) {
        settler.getFood().setLevel(20);
        settler.getFood().setMorningDay(DayClock.day(helper.getLevel()));
    }

    /** Puts water bottles and kelp into the Infirmary. */
    private static void stock(GameTestHelper helper, int water, int kelp) {
        Container chest = inventory(helper);
        int slot = 0;
        for (int i = 0; i < water; i++) {
            chest.setItem(slot++, PotionContents.createItemStack(Items.POTION, Potions.WATER));
        }
        if (kelp > 0) {
            chest.setItem(slot, new ItemStack(Items.KELP, kelp));
        }
    }

    private static Container inventory(GameTestHelper helper) {
        return (Container) helper.getLevel().getBlockEntity(helper.absolutePos(ServiceGameTests.JOB_BLOCK));
    }

    private static int stocked(GameTestHelper helper, Item item) {
        return inventory(helper).countItem(item);
    }

    private static void setInfirmaryLevel(GameTestHelper helper, int level) {
        helper.getBlockEntity(ServiceGameTests.JOB_BLOCK, JobBlockEntity.class).setJobLevel(level);
        SettlementManager.setLevel(SettlementData.get(helper.getLevel()), helper.absolutePos(ServiceGameTests.JOB_BLOCK), level,
                SettlementManager.Listener.NONE);
    }

    private static int totalExp(Settler settler, Job job) {
        var skill = settler.getSkills().get(job);
        int total = skill.exp();
        for (int level = 1; level < skill.level(); level++) {
            total += SkillRules.get().expToNext(level);
        }
        return total;
    }

    /** Lets the Doctor start its shift, then the patient decide. */
    private static void decide(GameTestHelper helper, Settler... settlers) {
        for (Settler settler : settlers) {
            settler.getWork().decideNow(helper.getLevel());
        }
    }

    // ---------------------------------------------------------------- tests

    /**
     * A settler with 17 of 20 walks to the Infirmary and gets two doses of 2 health, one treatment time apart. Each uses a
     * water bottle and kelp; the Doctor of the level 3 Infirmary earns 3 EXP for each of the 3 points it healed.
     */
    private static void scratchInTwoDoses(GameTestHelper helper) {
        ServiceGameTests.Scene scene = infirmary(helper);
        setInfirmaryLevel(helper, 3);
        stock(helper, 2, 2);
        Settler patient = patient(helper, scene, new BlockPos(9, 1, 6), "Patient", 17.0F);
        long[] firstDose = new long[1];
        helper.startSequence()
                .thenExecute(() -> decide(helper, scene.performer(), patient))
                .thenWaitUntil(() -> helper.assertTrue(patient.getHealth() == 19.0F, "One dose: " + patient.getHealth()))
                .thenExecute(() -> {
                    firstDose[0] = helper.getLevel().getGameTime();
                    helper.assertTrue(ServiceGameTests.horizontalDistance(helper, patient, ServiceGameTests.JOB_BLOCK) < 3.0,
                            "Treated at the Infirmary");
                    helper.assertValueEqual(stocked(helper, Items.POTION), 1, "Water bottles after one dose");
                    helper.assertValueEqual(stocked(helper, Items.KELP), 1, "Kelp after one dose");
                })
                .thenWaitUntil(() -> helper.assertTrue(patient.getHealth() == 20.0F, "Full: " + patient.getHealth()))
                .thenExecute(() -> {
                    long between = helper.getLevel().getGameTime() - firstDose[0];
                    helper.assertTrue(between >= ABOUT_ONE_TREATMENT, "The second dose takes its own treatment time: " + between);
                    helper.assertValueEqual(totalExp(scene.performer(), scene.job()), 9, "3 healed points on level 3");
                })
                .thenWaitUntil(() -> {
                    helper.assertValueEqual(stocked(helper, Items.POTION), 0, "No water bottle left");
                    helper.assertValueEqual(stocked(helper, Items.KELP), 0, "No kelp left");
                    helper.assertValueEqual(stocked(helper, Items.GLASS_BOTTLE), 2, "The empty bottles at the drop-off point");
                })
                .thenWaitUntil(() -> helper.assertFalse(TestDoctor.visits(patient), "Back to its day"))
                .thenExecute(() -> ServiceGameTests.cleanUp(helper.getLevel(), scene, patient))
                .thenSucceed();
    }

    /** A settler with 19 of 20 gets one dose: 1 point, 1 EXP, one water bottle and kelp. */
    private static void onePointInOneDose(GameTestHelper helper) {
        ServiceGameTests.Scene scene = infirmary(helper);
        stock(helper, 2, 2);
        Settler patient = patient(helper, scene, new BlockPos(9, 1, 6), "Patient", 19.0F);
        helper.startSequence()
                .thenExecute(() -> {
                    decide(helper, scene.performer(), patient);
                    helper.assertTrue(TestDoctor.visits(patient), "Walks to the Infirmary");
                })
                .thenWaitUntil(() -> helper.assertTrue(patient.getHealth() == 20.0F, "Full: " + patient.getHealth()))
                // Time for a second dose, which nobody needs.
                .thenIdle(250)
                .thenExecute(() -> {
                    helper.assertValueEqual(stocked(helper, Items.POTION), 1, "One water bottle used");
                    helper.assertValueEqual(stocked(helper, Items.KELP), 1, "One kelp used");
                    helper.assertValueEqual(totalExp(scene.performer(), scene.job()), 1, "1 healed point");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
                })
                .thenSucceed();
    }

    /**
     * The patient that arrived first gets all its doses before the next one, although the second one has only a point to
     * heal.
     */
    private static void orderOfArrival(GameTestHelper helper) {
        ServiceGameTests.Scene scene = infirmary(helper);
        stock(helper, 3, 3);
        Settler first = patient(helper, scene, new BlockPos(3, 1, 1), "First", 17.0F);
        Settler second = patient(helper, scene, new BlockPos(1, 1, 3), "Second", 20.0F);
        helper.startSequence()
                .thenExecute(() -> decide(helper, scene.performer(), first))
                .thenIdle(40)
                .thenExecute(() -> {
                    second.setHealth(19.0F);
                    decide(helper, second);
                    helper.assertTrue(TestDoctor.visits(first) && TestDoctor.visits(second), "Both visit");
                })
                .thenWaitUntil(() -> helper.assertTrue(second.getHealth() == 20.0F, "The second is full: " + second.getHealth()))
                .thenExecute(() -> {
                    // Looked at in the tick the second one is healed: the first one is done by then.
                    helper.assertTrue(first.getHealth() == 20.0F, "The first was served first: " + first.getHealth());
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, first, second);
                })
                .thenSucceed();
    }

    /** An Infirmary without a Doctor draws nobody, whatever lies in it. */
    private static void withoutDoctor(GameTestHelper helper) {
        ServiceGameTests.Scene scene = infirmary(helper);
        stock(helper, 2, 2);
        SettlementWorld.unassign(helper.getLevel(), helper.absolutePos(ServiceGameTests.JOB_BLOCK), scene.performer());
        Settler patient = patient(helper, scene, new BlockPos(6, 1, 4), "Patient", 17.0F);
        helper.startSequence()
                .thenExecute(() -> {
                    decide(helper, scene.performer(), patient);
                    helper.assertFalse(TestDoctor.visits(patient), "No Doctor, no visit");
                })
                .thenIdle(250)
                .thenExecute(() -> {
                    helper.assertFalse(TestDoctor.visits(patient), "Still no visit");
                    helper.assertTrue(patient.getHealth() == 17.0F, "Not treated: " + patient.getHealth());
                    helper.assertValueEqual(stocked(helper, Items.KELP), 2, "Nothing used");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
                })
                .thenSucceed();
    }

    /**
     * With kelp but no water bottle the Doctor sends the patient home, and it does not come again for an hour, also when
     * water is there again.
     */
    private static void withoutMaterial(GameTestHelper helper) {
        ServiceGameTests.Scene scene = infirmary(helper);
        stock(helper, 0, 2);
        Settler patient = patient(helper, scene, new BlockPos(6, 1, 4), "Patient", 17.0F);
        helper.startSequence()
                .thenExecute(() -> {
                    decide(helper, scene.performer(), patient);
                    helper.assertTrue(TestDoctor.visits(patient), "Walks to the Infirmary");
                })
                .thenWaitUntil(() -> {
                    decide(helper, patient);
                    helper.assertFalse(TestDoctor.visits(patient), "Sent home");
                })
                .thenExecute(() -> {
                    helper.assertTrue(ServiceGameTests.horizontalDistance(helper, patient, ServiceGameTests.JOB_BLOCK) < 3.0,
                            "Sent home at the Infirmary, not before");
                    stock(helper, 2, 2);
                    decide(helper, patient);
                    helper.assertFalse(TestDoctor.visits(patient), "Does not come again right away");
                })
                .thenIdle(250)
                .thenExecute(() -> {
                    helper.assertTrue(patient.getHealth() == 17.0F, "Not treated: " + patient.getHealth());
                    helper.assertValueEqual(stocked(helper, Items.KELP), 2, "Nothing used");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
                })
                .thenSucceed();
    }

    /** A hurt Doctor treats itself at its block, also when it is hurt too badly for a standing treatment of others. */
    private static void treatsItself(GameTestHelper helper) {
        ServiceGameTests.Scene scene = infirmary(helper);
        stock(helper, 2, 2);
        Settler doctor = scene.performer();
        doctor.setHealth(12.0F);
        helper.startSequence()
                .thenExecute(() -> {
                    decide(helper, doctor);
                    helper.assertFalse(TestDoctor.visits(doctor), "Works as Doctor, no visit");
                })
                .thenWaitUntil(() -> helper.assertTrue(doctor.getHealth() == 16.0F, "Two doses: " + doctor.getHealth()))
                .thenExecute(() -> {
                    helper.assertValueEqual(totalExp(doctor, scene.job()), 4, "4 healed points");
                    helper.assertValueEqual(stocked(helper, Items.KELP), 0, "Both doses used");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene);
                })
                .thenSucceed();
    }

    /** A hungry patient eats before it goes to the Doctor. */
    private static void mealFirst(GameTestHelper helper) {
        ServiceGameTests.Scene scene = infirmary(helper);
        stock(helper, 2, 2);
        Settler patient = patient(helper, scene, new BlockPos(6, 1, 4), "Patient", 19.0F);
        patient.getFood().setLevel(2);
        helper.startSequence()
                .thenExecute(() -> {
                    decide(helper, scene.performer(), patient);
                    helper.assertFalse(TestDoctor.visits(patient), "Eats first");
                })
                .thenWaitUntil(() -> helper.assertTrue(patient.getHealth() == 20.0F, "Treated after its meal: " + patient.getHealth()))
                .thenExecute(() -> {
                    helper.assertTrue(patient.getFood().level() > 2, "It has eaten: " + patient.getFood().level());
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
                })
                .thenSucceed();
    }

    /** After the Doctor's work hours a hurt settler waits for the next morning. */
    private static void afterHours(GameTestHelper helper) {
        ServiceGameTests.Scene scene = infirmary(helper);
        stock(helper, 2, 2);
        Settler patient = patient(helper, scene, new BlockPos(6, 1, 4), "Patient", 17.0F);
        helper.startSequence()
                .thenExecute(() -> {
                    decide(helper, scene.performer(), patient);
                    helper.assertFalse(TestDoctor.visits(patient), "No visit after hours");
                })
                .thenIdle(250)
                .thenExecute(() -> {
                    helper.assertTrue(patient.getHealth() == 17.0F, "Not treated: " + patient.getHealth());
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
                })
                .thenSucceed();
    }
}
