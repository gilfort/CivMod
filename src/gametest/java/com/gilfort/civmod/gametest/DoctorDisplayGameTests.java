package com.gilfort.civmod.gametest;

import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.registry.ModJobs;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for what the player sees of a treatment (vault {@code Jobs/Doctor.md}, spec #368, ticket #378): the status of
 * the patients and of the Doctor and its missing-material bubble. The scene is the one of
 * {@link DoctorTreatmentGameTests}: the stock lies in the Infirmary itself.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class DoctorDisplayGameTests {

    private static final BlockPos NEAR_INFIRMARY = new BlockPos(6, 1, 4);

    private static final String WAITING = "civmod.settler.status.waiting_for_doctor";
    private static final String TREATED = "civmod.settler.status.being_treated";
    private static final String RESTING = "civmod.settler.status.resting_at_infirmary";
    private static final BlockPos BED = new BlockPos(4, 1, 6);
    /** Day times in ticks, 0 is 06:00. */
    private static final long AFTER_WORK = 12100L;
    private static final long WORK_HOURS = 4000L;

    private DoctorDisplayGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "doctor_display_treating", DoctorDisplayGameTests::treating);
            register(helper, "doctor_display_missing_material", DoctorDisplayGameTests::missingMaterial);
            register(helper, "doctor_display_missing_potion", DoctorDisplayGameTests::missingPotion);
            register(helper, "doctor_display_in_bed", DoctorDisplayGameTests::inBed);
            register(helper, "doctor_display_doctor_in_bed", DoctorDisplayGameTests::doctorInBed);
            register(helper, "doctor_display_try_again", DoctorDisplayGameTests::tryAgain);
            register(helper, "doctor_display_day_end", DoctorDisplayGameTests::dayEnd);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- helpers

    private static void stock(GameTestHelper helper, ItemStack... stacks) {
        Container chest = DoctorTreatmentGameTests.inventory(helper);
        for (int slot = 0; slot < stacks.length; slot++) {
            chest.setItem(slot, stacks[slot]);
        }
    }

    private static ItemStack water() {
        return PotionContents.createItemStack(Items.POTION, Potions.WATER);
    }

    private static boolean says(Settler settler, String key) {
        return settler.statusText().equals(Component.translatable(key));
    }

    private static Component jobStatus(GameTestHelper helper, Settler settler) {
        return settler.getWork().statusText(helper.absolutePos(ServiceGameTests.JOB_BLOCK));
    }

    private static Component jobStatus(String id) {
        return Component.translatable("civmod.job.status." + id);
    }

    /** Whether the last the clients heard of the bubble is "on". */
    private static boolean shows(Settler settler, ThoughtBubble bubble) {
        return settler.getWork().recentThoughts().stream().filter(show -> show.bubble() == bubble)
                .reduce((earlier, later) -> later).map(ThoughtBubble.Show::on).orElse(false);
    }

    private static String where(GameTestHelper helper, Settler settler) {
        return settler.statusText().getString() + " at " + helper.relativePos(settler.blockPosition()) + ", health " + settler.getHealth();
    }

    // ---------------------------------------------------------------- tests

    /**
     * The patient waits for the Doctor on its way and is being treated from the first treatment on; the Doctor reads
     * "Treating" with its name, also after a decision in the middle of a treatment. Full, both are back to their day.
     */
    private static void treating(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        // On level 3 one empty bottle is not worth a trip yet, so the Doctor stays with its patient.
        DoctorTreatmentGameTests.setInfirmaryLevel(helper, 3);
        stock(helper, water(), water(), new ItemStack(Items.KELP, 2));
        Settler doctor = scene.performer();
        Settler patient = DoctorTreatmentGameTests.patient(helper, scene, new BlockPos(9, 1, 6), "Patient", 17.0F);
        Component treatingPatient = Component.translatable("civmod.job.status.treating.of", patient.getName());
        helper.startSequence()
                .thenExecute(() -> {
                    DoctorTreatmentGameTests.decide(helper, doctor, patient);
                    helper.assertTrue(says(patient, WAITING), "On its way: " + where(helper, patient));
                    helper.assertValueEqual(jobStatus(helper, doctor), Component.translatable("civmod.job.status.serving"),
                            "Nobody there yet");
                })
                .thenWaitUntil(() -> helper.assertTrue(says(patient, TREATED), "Treated: " + where(helper, patient)))
                .thenExecute(() -> {
                    helper.assertValueEqual(jobStatus(helper, doctor), treatingPatient, "The Doctor names its patient");
                    helper.assertValueEqual(doctor.statusText(),
                            Component.translatable("civmod.settler.status.job", treatingPatient, ModJobs.DOCTOR.get().displayName()),
                            "The top line of its window names the patient too");
                    DoctorTreatmentGameTests.decide(helper, doctor);
                    helper.assertValueEqual(jobStatus(helper, doctor), treatingPatient, "Also after a decision");
                })
                // Between its two doses the patient stays the Doctor's.
                .thenWaitUntil(() -> helper.assertTrue(patient.getHealth() == 19.0F, "One dose: " + patient.getHealth()))
                .thenExecute(() -> {
                    helper.assertTrue(says(patient, TREATED), "Still treated: " + where(helper, patient));
                    helper.assertValueEqual(jobStatus(helper, doctor), treatingPatient, "Still treating");
                })
                .thenWaitUntil(() -> helper.assertTrue(patient.getHealth() == 20.0F, "Full: " + patient.getHealth()))
                .thenIdle(5)
                .thenExecute(() -> {
                    patient.getWork().decideNow(helper.getLevel());
                    helper.assertFalse(says(patient, WAITING) || says(patient, TREATED), "Back to its day: " + where(helper, patient));
                    helper.assertFalse(jobStatus(helper, doctor).equals(treatingPatient), "Nobody to treat");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
                })
                .thenSucceed();
    }

    /**
     * A patient sent home for lack of material leaves the Doctor at "Missing materials" with its bubble, also over the next
     * decisions. With water and kelp there again the next decision clears both.
     */
    private static void missingMaterial(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        Settler doctor = scene.performer();
        Settler patient = DoctorTreatmentGameTests.patient(helper, scene, NEAR_INFIRMARY, "Patient", 17.0F);
        helper.startSequence()
                .thenExecute(() -> {
                    DoctorTreatmentGameTests.decide(helper, doctor, patient);
                    helper.assertValueEqual(jobStatus(helper, doctor), jobStatus("serving"), "Nothing missing before anyone asks");
                })
                .thenWaitUntil(() -> helper.assertValueEqual(jobStatus(helper, doctor), jobStatus("missing_inputs"), "Doctor"))
                .thenExecute(() -> {
                    // Bubbles follow at the settler's decisions.
                    DoctorTreatmentGameTests.decide(helper, doctor);
                    helper.assertTrue(shows(doctor, ThoughtBubble.MISSING_INPUTS), "The bubble shows");
                    helper.assertTrue(doctor.getWork().recentThoughts()
                            .contains(new ThoughtBubble.Show(doctor.getId(), ThoughtBubble.MISSING_INPUTS, Items.POTION, true)),
                            "With a potion: " + doctor.getWork().recentThoughts());
                    helper.assertValueEqual(jobStatus(helper, doctor), jobStatus("missing_inputs"), "Still after a decision");
                    stock(helper, water(), new ItemStack(Items.KELP));
                    DoctorTreatmentGameTests.decide(helper, doctor);
                    helper.assertValueEqual(jobStatus(helper, doctor), jobStatus("serving"), "The material is there");
                    helper.assertFalse(shows(doctor, ThoughtBubble.MISSING_INPUTS), "The bubble is gone");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
                })
                .thenSucceed();
    }

    /**
     * A severe patient needs a potion: without one and without a free bed the Doctor misses material although water and kelp
     * lie there, and the patient waits for the Doctor in its own bed with the crossed-out bone. A potion clears the Doctor's
     * status; the bone and the severe line stay below 6 health and go at 6.
     */
    private static void missingPotion(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        BlockPos own = VillagerConversionGameTests.bed(helper, new BlockPos(9, 1, 3));
        stock(helper, water(), new ItemStack(Items.KELP));
        Settler doctor = scene.performer();
        Settler patient = DoctorTreatmentGameTests.patient(helper, scene, NEAR_INFIRMARY, "Patient", 3.0F);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, doctor, patient))
                .thenWaitUntil(() -> {
                    if (!patient.isSleeping()) {
                        patient.getWork().decideNow(helper.getLevel());
                    }
                    helper.assertTrue(patient.getSleepingPos().equals(Optional.of(own)), "In its own bed: " + where(helper, patient));
                })
                .thenIdle(5)
                .thenExecute(() -> {
                    helper.assertTrue(says(patient, WAITING), "Waits for the Doctor: " + where(helper, patient));
                    helper.assertTrue(shows(patient, ThoughtBubble.SEVERELY_INJURED), "The crossed-out bone");
                    DoctorTreatmentGameTests.decide(helper, doctor);
                    helper.assertValueEqual(jobStatus(helper, doctor), jobStatus("missing_inputs"), "No potion");
                    // The Doctor must not take the patient before its health is looked at.
                    doctor.setNoAi(true);
                    stock(helper, water(), new ItemStack(Items.KELP), PotionContents.createItemStack(Items.POTION, Potions.HEALING));
                    DoctorTreatmentGameTests.decide(helper, doctor);
                    helper.assertValueEqual(jobStatus(helper, doctor), jobStatus("serving"), "A potion is there");
                    patient.setHealth(5.0F);
                })
                .thenExecute(() -> {
                    DoctorTreatmentGameTests.decide(helper, patient);
                    helper.assertTrue(shows(patient, ThoughtBubble.SEVERELY_INJURED) && SettlerInfo.of(patient).health().severe(),
                            "Bone and line stay at 5");
                    patient.setHealth(6.0F);
                    DoctorTreatmentGameTests.decide(helper, patient);
                    helper.assertFalse(shows(patient, ThoughtBubble.SEVERELY_INJURED) || SettlerInfo.of(patient).health().severe(),
                            "Both go at 6");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
                })
                .thenSucceed();
    }

    /**
     * A patient in an Infirmary bed rests there while the Doctor has nothing for it, and the Doctor misses material. With a
     * potion there it is treated where it lies.
     */
    private static void inBed(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        BlockPos bed = DoctorBedGameTests.infirmaryBed(helper, BED);
        Settler doctor = scene.performer();
        Settler patient = DoctorTreatmentGameTests.patient(helper, scene, NEAR_INFIRMARY, "Patient", 10.0F);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, doctor, patient))
                .thenWaitUntil(() -> {
                    if (!patient.isSleeping()) {
                        patient.getWork().decideNow(helper.getLevel());
                    }
                    helper.assertTrue(patient.getSleepingPos().equals(Optional.of(bed)), "In the bed: " + where(helper, patient));
                })
                .thenIdle(5)
                .thenExecute(() -> {
                    helper.assertTrue(says(patient, RESTING), "Rests: " + where(helper, patient));
                    helper.assertValueEqual(jobStatus(helper, doctor), jobStatus("missing_inputs"), "Rest only, no material");
                    stock(helper, PotionContents.createItemStack(Items.POTION, Potions.HEALING));
                    DoctorTreatmentGameTests.decide(helper, doctor);
                    helper.assertValueEqual(jobStatus(helper, doctor), jobStatus("serving"), "A potion is there");
                })
                .thenWaitUntil(() -> helper.assertTrue(says(patient, TREATED), "Treated: " + where(helper, patient)))
                .thenExecute(() -> {
                    helper.assertTrue(patient.isSleeping(), "Where it lies");
                    helper.assertValueEqual(jobStatus(helper, doctor),
                            Component.translatable("civmod.job.status.treating.of", patient.getName()), "Doctor");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
                })
                .thenSucceed();
    }

    /** A Doctor that lies in a bed because it has nothing to treat itself with still shows what it misses. */
    private static void doctorInBed(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        BlockPos bed = DoctorBedGameTests.infirmaryBed(helper, BED);
        Settler doctor = scene.performer();
        doctor.setHealth(3.0F);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, doctor))
                .thenWaitUntil(() -> {
                    if (!doctor.isSleeping()) {
                        doctor.getWork().decideNow(helper.getLevel());
                    }
                    helper.assertTrue(doctor.getSleepingPos().equals(Optional.of(bed)), "In the bed: " + where(helper, doctor));
                })
                .thenIdle(40)
                .thenExecute(() -> {
                    DoctorTreatmentGameTests.decide(helper, doctor);
                    helper.assertTrue(says(doctor, RESTING), "Rests: " + where(helper, doctor));
                    helper.assertValueEqual(jobStatus(helper, doctor), jobStatus("missing_inputs"), "Job status");
                    helper.assertTrue(shows(doctor, ThoughtBubble.MISSING_INPUTS), "The bubble shows");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene);
                })
                .thenSucceed();
    }

    /** "Try again" ends "Missing materials": it shows again only when a patient finds the material still missing. */
    private static void tryAgain(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        Settler doctor = scene.performer();
        Settler patient = DoctorTreatmentGameTests.patient(helper, scene, NEAR_INFIRMARY, "Patient", 17.0F);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, doctor, patient))
                .thenWaitUntil(() -> helper.assertValueEqual(jobStatus(helper, doctor), jobStatus("missing_inputs"), "Doctor"))
                .thenExecute(() -> {
                    helper.assertTrue(doctor.getWork().tryAgain(helper.absolutePos(ServiceGameTests.JOB_BLOCK)), "The click is taken");
                    DoctorTreatmentGameTests.decide(helper, doctor);
                    helper.assertValueEqual(jobStatus(helper, doctor), jobStatus("serving"), "Nobody waits");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
                })
                .thenSucceed();
    }

    /** "Missing materials" ends with the work day. */
    private static void dayEnd(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        Settler doctor = scene.performer();
        Settler patient = DoctorTreatmentGameTests.patient(helper, scene, NEAR_INFIRMARY, "Patient", 17.0F);
        helper.startSequence()
                .thenExecute(() -> DoctorTreatmentGameTests.decide(helper, doctor, patient))
                .thenWaitUntil(() -> helper.assertValueEqual(jobStatus(helper, doctor), jobStatus("missing_inputs"), "Doctor"))
                .thenExecute(() -> {
                    ServiceGameTests.setDayTime(helper.getLevel(), AFTER_WORK);
                    DoctorTreatmentGameTests.decide(helper, doctor);
                    helper.assertValueEqual(jobStatus(helper, doctor), jobStatus("idle"), "After work");
                    ServiceGameTests.setDayTime(helper.getLevel(), WORK_HOURS);
                    DoctorTreatmentGameTests.decide(helper, doctor);
                    helper.assertValueEqual(jobStatus(helper, doctor), jobStatus("serving"), "A new start");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
                })
                .thenSucceed();
    }
}
