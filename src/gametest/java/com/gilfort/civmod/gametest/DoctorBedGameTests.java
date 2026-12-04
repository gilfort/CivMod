package com.gilfort.civmod.gametest;

import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.InfirmaryBeds;
import com.gilfort.civmod.job.TestDoctor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.DayClock;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the treatment in bed and for severe injuries (vault {@code Jobs/Doctor.md}, spec #368, ticket #375). The
 * scene is the one of {@link DoctorTreatmentGameTests}: the stock lies in the Infirmary itself.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class DoctorBedGameTests {

    private static final BlockPos BED = new BlockPos(4, 1, 6);
    private static final BlockPos NEAR_INFIRMARY = new BlockPos(6, 1, 4);
    /** Longer than a treatment takes at skill 1. */
    private static final int MORE_THAN_A_TREATMENT = 260;

    private DoctorBedGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "doctor_bed_hourly_doses", DoctorBedGameTests::hourlyDoses);
            register(helper, "doctor_bed_severe_up_to_six", DoctorBedGameTests::severeUpToSix);
            register(helper, "doctor_bed_severe_before_normal", DoctorBedGameTests::severeBeforeNormal);
            register(helper, "doctor_bed_rest_without_material", DoctorBedGameTests::restWithoutMaterial);
            register(helper, "doctor_bed_own_bed_without_potion", DoctorBedGameTests::ownBedWithoutPotion);
            register(helper, "doctor_bed_severe_without_doctor", DoctorBedGameTests::severeWithoutDoctor);
            register(helper, "doctor_bed_hit_in_bed", DoctorBedGameTests::hitInBed);
            register(helper, "doctor_bed_doctor_rests_without_material", DoctorBedGameTests::doctorRests);
            register(helper, "doctor_bed_doctor_without_a_bed", DoctorBedGameTests::doctorWithoutABed);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- helpers

    /** A bed with its head at the position, bound to the Infirmary of the scene. */
    static BlockPos infirmaryBed(GameTestHelper helper, BlockPos at) {
        BlockPos bed = VillagerConversionGameTests.bed(helper, at);
        helper.assertTrue(InfirmaryBeds.toggle(helper.getLevel(), helper.absolutePos(ServiceGameTests.JOB_BLOCK), bed)
                == InfirmaryBeds.Result.BOUND, "The bed is bound");
        return bed;
    }

    private static void stock(GameTestHelper helper, ItemStack... stacks) {
        for (int slot = 0; slot < stacks.length; slot++) {
            DoctorTreatmentGameTests.inventory(helper).setItem(slot, stacks[slot]);
        }
    }

    private static ItemStack water() {
        return PotionContents.createItemStack(Items.POTION, Potions.WATER);
    }

    /** Instant Health II, worth 8 points. */
    private static ItemStack healing() {
        return PotionContents.createItemStack(Items.POTION, Potions.STRONG_HEALING);
    }

    private static Settler patient(GameTestHelper helper, ServiceGameTests.Scene scene, float health) {
        return DoctorTreatmentGameTests.patient(helper, scene, NEAR_INFIRMARY, "Patient", health);
    }

    private static Optional<BlockPos> givenBed(GameTestHelper helper, ServiceGameTests.Scene scene, Settler settler) {
        return InfirmaryBeds.bedOf(helper.getLevel(), scene.settlement(), settler.getUUID());
    }

    private static boolean liesIn(Settler settler, BlockPos bed) {
        return settler.isSleeping() && settler.getSleepingPos().equals(Optional.of(bed));
    }

    private static String where(GameTestHelper helper, Settler settler) {
        return settler.statusText().getString() + " at " + helper.relativePos(settler.blockPosition()) + ", health " + settler.getHealth();
    }

    /** Waits until the patient lies in the bed; it decides again and again meanwhile, so the test need not wait 5 seconds. */
    private static void assertLiesAfterDeciding(GameTestHelper helper, Settler settler, BlockPos bed) {
        if (!liesIn(settler, bed)) {
            settler.getWork().decideNow(helper.getLevel());
        }
        helper.assertTrue(liesIn(settler, bed), "In the bed: " + where(helper, settler));
    }

    // ---------------------------------------------------------------- treatment in bed

    /**
     * A normal patient with a free bed and water and kelp lies down and gets one dose per in-game hour on top of the doubled
     * healing of the bed: 8 of 20 has 12, 16 and 20 after three hours. Full, it gets up and its bed is free.
     */
    private static void hourlyDoses(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        BlockPos bed = infirmaryBed(helper, BED);
        stock(helper, water(), water(), water(), new ItemStack(Items.KELP, 3));
        Settler patient = patient(helper, scene, 8.0F);
        long day = DayClock.day(helper.getLevel());
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, scene.performer(), patient))
                .thenWaitUntil(() -> assertLiesAfterDeciding(helper, patient, bed))
                .thenIdle(MORE_THAN_A_TREATMENT)
                .thenExecute(() -> {
                    helper.assertTrue(patient.getHealth() == 8.0F, "No dose within the first hour: " + where(helper, patient));
                    helper.assertValueEqual(DoctorTreatmentGameTests.stocked(helper, Items.KELP), 3, "Nothing used yet");
                    atHour(helper, day, 5, patient);
                })
                .thenWaitUntil(() -> helper.assertTrue(patient.getHealth() == 12.0F, "After one hour: " + where(helper, patient)))
                .thenExecute(() -> atHour(helper, day, 6, patient))
                .thenWaitUntil(() -> helper.assertTrue(patient.getHealth() == 16.0F, "After two hours: " + where(helper, patient)))
                .thenExecute(() -> atHour(helper, day, 7, patient))
                .thenWaitUntil(() -> helper.assertTrue(patient.getHealth() == 20.0F, "After three hours: " + where(helper, patient)))
                .thenExecute(() -> {
                    helper.assertValueEqual(DoctorTreatmentGameTests.stocked(helper, Items.KELP), 0, "Three doses");
                    helper.assertValueEqual(DoctorTreatmentGameTests.totalExp(scene.performer(), scene.job()), 6, "6 healed points");
                    patient.getWork().decideNow(helper.getLevel());
                    helper.assertFalse(patient.isSleeping(), "Up: " + where(helper, patient));
                    helper.assertTrue(givenBed(helper, scene, patient).isEmpty(), "Its bed is free");
                    InnGameTests.setClock(helper.getLevel(), day, 4 * DayClock.HOUR_TICKS);
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
                })
                .thenSucceed();
    }

    /**
     * A severe patient with 1 of 20 gets the free bed and is treated there from the pool: at skill 1 treatments of 2, 2 and
     * 1 points up to 6. From there it is a normal patient and waits for its hourly dose of water and kelp.
     */
    private static void severeUpToSix(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        BlockPos bed = infirmaryBed(helper, BED);
        stock(helper, water(), new ItemStack(Items.KELP), healing());
        Settler patient = patient(helper, scene, 1.0F);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, scene.performer(), patient))
                .thenWaitUntil(() -> assertLiesAfterDeciding(helper, patient, bed))
                .thenExecute(() -> helper.assertTrue(patient.getHealth() == 1.0F, "Treated in bed only: " + where(helper, patient)))
                .thenWaitUntil(() -> helper.assertTrue(patient.getHealth() == 6.0F, "Up to 6: " + where(helper, patient)))
                .thenIdle(MORE_THAN_A_TREATMENT)
                .thenExecute(() -> {
                    helper.assertTrue(patient.getHealth() == 6.0F, "No further points from the pool: " + where(helper, patient));
                    helper.assertValueEqual(DoctorTreatmentGameTests.totalExp(scene.performer(), scene.job()), 5, "5 healed points");
                    helper.assertValueEqual(DoctorTreatmentGameTests.stocked(helper, Items.KELP), 1, "The dose waits for the hour");
                    helper.assertTrue(liesIn(patient, bed), "Stays in bed: " + where(helper, patient));
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
                })
                .thenSucceed();
    }

    /**
     * One bed, a normal patient that arrived first and a severe one behind it: the bed goes to the severe patient, and the
     * normal one is treated standing from the pool.
     */
    private static void severeBeforeNormal(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        BlockPos bed = infirmaryBed(helper, BED);
        stock(helper, water(), new ItemStack(Items.KELP), healing());
        Settler normal = DoctorTreatmentGameTests.patient(helper, scene, new BlockPos(3, 1, 1), "Normal", 10.0F);
        Settler severe = DoctorTreatmentGameTests.patient(helper, scene, new BlockPos(1, 1, 3), "Severe", 3.0F);
        Settler doctor = scene.performer();
        helper.startSequence()
                .thenExecute(() -> {
                    DoctorTreatmentGameTests.decide(helper, doctor);
                    // The Doctor must not take anyone before both wait.
                    doctor.setNoAi(true);
                    DoctorTreatmentGameTests.decide(helper, normal);
                })
                .thenIdle(40)
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, severe))
                .thenIdle(40)
                .thenExecute(() -> doctor.setNoAi(false))
                .thenWaitUntil(() -> helper.assertTrue(normal.getHealth() > 10.0F, "Treated standing: " + where(helper, normal)))
                .thenExecute(() -> {
                    helper.assertTrue(givenBed(helper, scene, severe).equals(Optional.of(bed)), "The severe patient has the bed");
                    helper.assertTrue(givenBed(helper, scene, normal).isEmpty(), "The normal one has none");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, normal, severe);
                })
                .thenSucceed();
    }

    /**
     * Without water, kelp and potions a normal patient with a free bed lies there for rest, and one for whom no bed is left
     * goes home.
     */
    private static void restWithoutMaterial(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        BlockPos bed = infirmaryBed(helper, BED);
        Settler first = DoctorTreatmentGameTests.patient(helper, scene, NEAR_INFIRMARY, "First", 10.0F);
        Settler second = DoctorTreatmentGameTests.patient(helper, scene, new BlockPos(3, 1, 3), "Second", 10.0F);
        // The bed goes by arrival order: a decision of its own would let the second, which stands nearer, get there first.
        second.setNoAi(true);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, scene.performer(), first))
                .thenWaitUntil(() -> assertLiesAfterDeciding(helper, first, bed))
                .thenExecute(() -> {
                    second.setNoAi(false);
                    DoctorTreatmentGameTests.decide(helper, second);
                })
                .thenWaitUntil(() -> {
                    DoctorTreatmentGameTests.decide(helper, second);
                    helper.assertTrue(ServiceGameTests.horizontalDistance(helper, second, ServiceGameTests.JOB_BLOCK) < 3.0
                            && !TestDoctor.visits(second), "Sent home from the Infirmary: " + where(helper, second));
                })
                .thenIdle(MORE_THAN_A_TREATMENT)
                .thenExecute(() -> {
                    helper.assertTrue(liesIn(first, bed), "Rests: " + where(helper, first));
                    helper.assertTrue(givenBed(helper, scene, second).isEmpty(), "No bed for the second");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, first, second);
                })
                .thenSucceed();
    }

    /**
     * A severe patient for whom the Doctor has neither a bed nor a potion goes to its own bed and lies there, also by day.
     * As soon as the Infirmary has a free bed it gets up, walks over and is given it.
     */
    private static void ownBedWithoutPotion(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        BlockPos own = VillagerConversionGameTests.bed(helper, new BlockPos(9, 1, 3));
        Settler patient = patient(helper, scene, 3.0F);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, scene.performer(), patient))
                .thenExecute(() -> helper.assertTrue(TestDoctor.visits(patient), "Asks the Doctor first: " + where(helper, patient)))
                .thenWaitUntil(() -> assertLiesAfterDeciding(helper, patient, own))
                .thenIdle(MORE_THAN_A_TREATMENT)
                .thenExecute(() -> {
                    DoctorTreatmentGameTests.decide(helper, patient);
                    helper.assertTrue(liesIn(patient, own), "Lies by day: " + where(helper, patient));
                    helper.assertTrue(patient.getHealth() == 3.0F, "Not treated: " + patient.getHealth());
                    infirmaryBed(helper, BED);
                    DoctorTreatmentGameTests.decide(helper, patient);
                    helper.assertTrue(TestDoctor.visits(patient), "Walks to the Infirmary: " + where(helper, patient));
                })
                .thenWaitUntil(() -> assertLiesAfterDeciding(helper, patient, helper.absolutePos(BED)))
                .thenExecute(() -> ServiceGameTests.cleanUp(helper.getLevel(), scene, patient))
                .thenSucceed();
    }

    /**
     * Without any Doctor a severe civilian lies down by day, in its own bed or at the camp without one, and eats from its
     * pockets there. A severe Guard waits at its post. Healed above the severe line, the civilian gets up.
     */
    private static void severeWithoutDoctor(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        Settler guard = scene.performer();
        DoctorTreatmentGameTests.fed(helper, guard);
        BlockPos own = VillagerConversionGameTests.bed(helper, new BlockPos(9, 1, 3));
        Settler bedOwner = DoctorTreatmentGameTests.patient(helper, scene, NEAR_INFIRMARY, "Owner", 3.0F);
        bedOwner.getWork().decideNow(helper.getLevel());
        Settler camper = DoctorTreatmentGameTests.patient(helper, scene, new BlockPos(3, 1, 5), "Camper", 3.0F);
        helper.startSequence()
                .thenExecute(() -> guard.setHealth(3.0F))
                .thenWaitUntil(() -> {
                    assertLiesAfterDeciding(helper, bedOwner, own);
                    if (!camper.isSleeping()) {
                        camper.getWork().decideNow(helper.getLevel());
                    }
                    helper.assertTrue(camper.isSleeping(), "At the camp: " + where(helper, camper));
                })
                .thenWaitUntil(() -> helper.assertTrue(GuardRetreatGameTests.atPost(helper, guard)
                        && GuardRetreatGameTests.says(guard, GuardRetreatGameTests.RECOVERING), "Waits at its post: " + where(helper, guard)))
                .thenExecute(() -> {
                    DoctorTreatmentGameTests.decide(helper, guard, bedOwner, camper);
                    helper.assertFalse(guard.isSleeping(), "A Guard does not lie down: " + where(helper, guard));
                    helper.assertTrue(liesIn(bedOwner, own) && camper.isSleeping(), "Both stay in bed");

                    bedOwner.getFood().setLevel(3);
                    DoctorTreatmentGameTests.decide(helper, bedOwner);
                    helper.assertTrue(liesIn(bedOwner, own), "Eats where it lies: " + where(helper, bedOwner));
                    helper.assertTrue(bedOwner.getFood().level() > 3, "It has eaten: " + bedOwner.getFood().level());

                    bedOwner.setHealth(6.0F);
                    camper.setHealth(6.0F);
                    DoctorTreatmentGameTests.decide(helper, bedOwner, camper);
                    helper.assertFalse(bedOwner.isSleeping() || camper.isSleeping(), "No longer severe: up again");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, bedOwner, camper);
                })
                .thenSucceed();
    }

    /** A patient hit in its bed wakes and flees, and lies down again once the mob is gone and it is calm. */
    private static void hitInBed(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        BlockPos bed = infirmaryBed(helper, BED);
        Settler patient = patient(helper, scene, 12.0F);
        Zombie[] zombie = new Zombie[1];
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, scene.performer(), patient))
                .thenWaitUntil(() -> assertLiesAfterDeciding(helper, patient, bed))
                .thenExecute(() -> {
                    zombie[0] = GuardRetreatGameTests.zombie(helper, new BlockPos(6, 1, 6));
                    zombie[0].setTarget(patient);
                    patient.hurtServer(helper.getLevel(), helper.getLevel().damageSources().mobAttack(zombie[0]), 1.0F);
                    helper.assertFalse(patient.isSleeping(), "Awake at once");
                    DoctorTreatmentGameTests.decide(helper, patient);
                    helper.assertTrue(patient.getFlight().holdsSettler(helper.getLevel().getGameTime()),
                            "Flees: " + where(helper, patient));
                    helper.assertTrue(givenBed(helper, scene, patient).equals(Optional.of(bed)), "Keeps its bed");
                })
                .thenExecuteAfter(20, () -> zombie[0].discard())
                .thenWaitUntil(() -> assertLiesAfterDeciding(helper, patient, bed))
                .thenExecute(() -> ServiceGameTests.cleanUp(helper.getLevel(), scene, patient))
                .thenSucceed();
    }

    /**
     * A severe Doctor without material takes a free bed of its Infirmary and is no longer on shift, so nobody comes. When a
     * potion is there again it gets up and treats itself standing.
     */
    private static void doctorRests(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        BlockPos bed = infirmaryBed(helper, BED);
        Settler doctor = scene.performer();
        doctor.setHealth(3.0F);
        Settler other = patient(helper, scene, 20.0F);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, doctor))
                .thenWaitUntil(() -> assertLiesAfterDeciding(helper, doctor, bed))
                .thenExecute(() -> {
                    other.setHealth(18.0F);
                    DoctorTreatmentGameTests.decide(helper, other);
                    helper.assertFalse(TestDoctor.visits(other), "No Doctor on shift: " + where(helper, other));
                    other.setHealth(20.0F);
                    stock(helper, healing());
                    DoctorTreatmentGameTests.decide(helper, doctor);
                    helper.assertTrue(givenBed(helper, scene, doctor).isEmpty() && !doctor.isSleeping(),
                            "Up to treat itself: " + where(helper, doctor));
                })
                .thenWaitUntil(() -> helper.assertTrue(doctor.getHealth() > 3.0F, "Treated: " + where(helper, doctor)))
                .thenExecute(() -> ServiceGameTests.cleanUp(helper.getLevel(), scene, other))
                .thenSucceed();
    }

    /** A severe Doctor without material and without an Infirmary bed lies in its own bed until there is material. */
    private static void doctorWithoutABed(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        BlockPos own = VillagerConversionGameTests.bed(helper, new BlockPos(9, 1, 3));
        Settler doctor = scene.performer();
        doctor.setHealth(3.0F);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, doctor))
                .thenWaitUntil(() -> assertLiesAfterDeciding(helper, doctor, own))
                .thenIdle(40)
                .thenExecute(() -> {
                    DoctorTreatmentGameTests.decide(helper, doctor);
                    helper.assertTrue(liesIn(doctor, own), "Lies: " + where(helper, doctor));
                    stock(helper, healing());
                    DoctorTreatmentGameTests.decide(helper, doctor);
                    helper.assertFalse(doctor.isSleeping(), "Up to treat itself: " + where(helper, doctor));
                })
                .thenWaitUntil(() -> helper.assertTrue(doctor.getHealth() > 3.0F, "Treated: " + where(helper, doctor)))
                .thenExecute(() -> ServiceGameTests.cleanUp(helper.getLevel(), scene))
                .thenSucceed();
    }

    /** Moves the clock to the start of an hour of the day; the patient heals what the hour gives at its decision. */
    private static void atHour(GameTestHelper helper, long day, int hour, Settler patient) {
        InnGameTests.setClock(helper.getLevel(), day, hour * DayClock.HOUR_TICKS);
        patient.getWork().decideNow(helper.getLevel());
    }
}
