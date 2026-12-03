package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.InfirmaryBeds;
import com.gilfort.civmod.job.TestDoctor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerBeds;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.InfirmaryState;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the ends of an Infirmary, unloaded time and saving (vault {@code Jobs/Doctor.md}, spec #368, ticket #377).
 * The scene is the one of {@link DoctorTreatmentGameTests}.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class DoctorEndGameTests {

    private static final BlockPos BED = new BlockPos(4, 1, 6);
    private static final BlockPos DROP_CHEST = new BlockPos(6, 1, 1);
    private static final BlockPos OWN_BED = new BlockPos(9, 1, 3);
    private static final BlockPos PATIENT_SPOT = new BlockPos(6, 1, 4);
    private static final int POOL = 7;

    private DoctorEndGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "doctor_end_dismissed", DoctorEndGameTests::dismissed);
            register(helper, "doctor_end_infirmary_broken", DoctorEndGameTests::infirmaryBroken);
            register(helper, "doctor_end_infirmary_was_drop_off", DoctorEndGameTests::infirmaryWasDropOff);
            register(helper, "doctor_end_doctor_dies", DoctorEndGameTests::doctorDies);
            register(helper, "doctor_end_last_of_two_doctors", DoctorEndGameTests::lastOfTwoDoctors);
            register(helper, "doctor_end_doctor_in_bed_dismissed", DoctorEndGameTests::doctorInBedDismissed);
            register(helper, "doctor_end_patient_reloads", DoctorEndGameTests::patientReloads);
            register(helper, "doctor_end_guard_reloads", DoctorEndGameTests::guardReloads);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- setup

    /**
     * A level 5 Infirmary with heal points in its pool, a drop-off chest, one bound bed and a patient that is given it. The
     * Doctor stands still, so it treats nobody and carries nothing away by itself.
     */
    private record Ward(GameTestHelper helper, ServiceGameTests.Scene scene, BlockPos infirmary, BlockPos bed, Settler patient) {

        Settler doctor() {
            return scene.performer();
        }

        boolean patientLies() {
            return patient.isSleeping() && patient.getSleepingPos().equals(Optional.of(bed));
        }

        void layDown() {
            if (!patientLies()) {
                patient.getWork().decideNow(helper.getLevel());
            }
            helper.assertTrue(patientLies(), "In its bed: " + where(helper, patient));
        }

        boolean patientHasBed() {
            return InfirmaryBeds.bedOf(helper.getLevel(), scene.settlement(), patient.getUUID()).isPresent();
        }

        InfirmaryState state() {
            return JobBlockSite.blockAt(helper.getLevel(), infirmary).orElseThrow().infirmary();
        }

        /** One empty glass bottle in the Doctor's buffer, from a dose out of the Infirmary's own stock. */
        void emptyBottleInBuffer() {
            Container stock = DoctorTreatmentGameTests.inventory(helper);
            stock.setItem(0, PotionContents.createItemStack(Items.POTION, Potions.WATER));
            stock.setItem(1, new ItemStack(Items.KELP));
            helper.assertTrue(TestDoctor.useDose(helper.getLevel(), doctor(), infirmary), "A dose is used");
            helper.assertValueEqual(buffered(), 1, "The empty bottle in the buffer");
        }

        int buffered() {
            return doctor().getWork().buffer(infirmary).count();
        }

        int bottlesInDropChest() {
            return helper.getBlockEntity(DROP_CHEST, net.minecraft.world.level.block.entity.ChestBlockEntity.class)
                    .countItem(Items.GLASS_BOTTLE);
        }

        void close() {
            ServiceGameTests.cleanUp(helper.getLevel(), scene, patient);
        }
    }

    private static Ward ward(GameTestHelper helper, float health) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        DoctorTreatmentGameTests.setInfirmaryLevel(helper, 5);
        BlockPos infirmary = helper.absolutePos(ServiceGameTests.JOB_BLOCK);
        BlockPos bed = VillagerConversionGameTests.bed(helper, BED);
        helper.assertTrue(InfirmaryBeds.toggle(helper.getLevel(), infirmary, bed) == InfirmaryBeds.Result.BOUND, "The bed is bound");
        SettlementData data = SettlementData.get(helper.getLevel());
        helper.setBlock(DROP_CHEST, Blocks.CHEST);
        BlockPos chest = helper.absolutePos(DROP_CHEST);
        JobAssignments.cyclePoint(data, infirmary, chest, false, true);
        helper.assertTrue(JobAssignments.cyclePoint(data, infirmary, chest, false, true) == JobAssignments.PointResult.DROP_OFF,
                "The chest is the drop-off point");
        data.updateInfirmary(JobBlockSite.blockAt(helper.getLevel(), infirmary).orElseThrow(), state -> state.withPool(POOL));
        scene.performer().setNoAi(true);
        Settler patient = DoctorTreatmentGameTests.patient(helper, scene, PATIENT_SPOT, "Patient", health);
        helper.assertTrue(InfirmaryBeds.assign(helper.getLevel(), infirmary, patient.getUUID()).equals(Optional.of(bed)),
                "The patient gets the bed");
        return new Ward(helper, scene, infirmary, bed, patient);
    }

    private static String where(GameTestHelper helper, Settler settler) {
        return settler.statusText().getString() + " at " + helper.relativePos(settler.blockPosition()) + ", health " + settler.getHealth();
    }

    // ---------------------------------------------------------------- the Doctor leaves

    /**
     * A dismissed Doctor leaves nobody to treat: its empty bottles are at the drop-off point and the patient gets up. The bed
     * stays bound and the heal pool stays, for the next Doctor.
     */
    private static void dismissed(GameTestHelper helper) {
        Ward ward = ward(helper, 10.0F);
        helper.startSequence()
                .thenWaitUntil(ward::layDown)
                .thenExecute(() -> {
                    ward.emptyBottleInBuffer();
                    SettlementWorld.unassign(helper.getLevel(), ward.infirmary(), ward.doctor());
                    helper.assertValueEqual(ward.bottlesInDropChest(), 1, "The empty bottle at the drop-off point");
                    helper.assertTrue(ward.doctor().getJobs().isEmpty(), "The Doctor is a Laborer");
                    helper.assertFalse(ward.patientHasBed(), "The bed is free");
                    ward.patient().getWork().decideNow(helper.getLevel());
                    helper.assertFalse(ward.patient().isSleeping(), "Up: " + where(helper, ward.patient()));
                    helper.assertTrue(ward.state().heads().equals(List.of(ward.bed())), "The bed stays bound: " + ward.state());
                    helper.assertValueEqual(ward.state().pool(), POOL, "The heal pool stays");
                    ward.close();
                })
                .thenSucceed();
    }

    /** A Doctor that dies leaves its patient and its empty bottles like a dismissed one. */
    private static void doctorDies(GameTestHelper helper) {
        Ward ward = ward(helper, 10.0F);
        helper.startSequence()
                .thenWaitUntil(ward::layDown)
                .thenExecute(() -> {
                    ward.emptyBottleInBuffer();
                    ward.doctor().kill(helper.getLevel());
                    helper.assertValueEqual(ward.bottlesInDropChest(), 1, "The empty bottle at the drop-off point");
                    helper.assertFalse(ward.patientHasBed(), "The bed is free");
                    ward.patient().getWork().decideNow(helper.getLevel());
                    helper.assertFalse(ward.patient().isSleeping(), "Up: " + where(helper, ward.patient()));
                    ward.close();
                })
                .thenSucceed();
    }

    /**
     * With two Doctors on one Infirmary the patient stays in bed while one of them is left. It gets up when the second one
     * goes too, also if that one is not loaded and only its UUID is known.
     */
    private static void lastOfTwoDoctors(GameTestHelper helper) {
        Ward ward = ward(helper, 10.0F);
        Settler second = DoctorTreatmentGameTests.patient(helper, ward.scene(), new BlockPos(3, 1, 1), "Second", 20.0F);
        second.setNoAi(true);
        helper.assertTrue(SettlementWorld.assign(helper.getLevel(), ward.infirmary(), second, ModJobs.DOCTOR.get())
                == JobAssignments.AssignResult.OK, "A second Doctor");
        helper.startSequence()
                .thenWaitUntil(ward::layDown)
                .thenExecute(() -> {
                    SettlementWorld.unassign(helper.getLevel(), ward.infirmary(), ward.doctor());
                    ward.patient().getWork().decideNow(helper.getLevel());
                    helper.assertTrue(ward.patientLies() && ward.patientHasBed(), "Stays: " + where(helper, ward.patient()));
                    UUID id = second.getUUID();
                    second.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
                    SettlementWorld.unassign(helper.getLevel(), ward.infirmary(), id);
                    ward.patient().getWork().decideNow(helper.getLevel());
                    helper.assertFalse(ward.patientHasBed(), "The bed is free");
                    helper.assertFalse(ward.patient().isSleeping(), "Up: " + where(helper, ward.patient()));
                    ward.close();
                })
                .thenSucceed();
    }

    /**
     * A severe Doctor without material lies in a bed of its own Infirmary. Dismissed there, it gets up, the bed is free and
     * it goes to its own bed like any severe settler without a Doctor.
     */
    private static void doctorInBedDismissed(GameTestHelper helper) {
        Ward ward = ward(helper, 20.0F);
        Settler doctor = ward.doctor();
        InfirmaryBeds.release(helper.getLevel(), ward.scene().settlement(), ward.patient().getUUID());
        BlockPos own = VillagerConversionGameTests.bed(helper, OWN_BED);
        helper.assertTrue(SettlerBeds.assign(helper.getLevel(), SettlementData.get(helper.getLevel()), Optional.of(ward.scene().settlement()),
                doctor.getUUID(), own) == SettlerBeds.AssignResult.ASSIGNED, "The Doctor has a bed of its own");
        // Nothing to treat itself with.
        SettlementData.get(helper.getLevel()).updateInfirmary(JobBlockSite.blockAt(helper.getLevel(), ward.infirmary()).orElseThrow(),
                state -> state.withPool(0));
        doctor.setHealth(3.0F);
        doctor.setNoAi(false);
        helper.startSequence()
                .thenWaitUntil(() -> {
                    if (!doctor.getSleepingPos().equals(Optional.of(ward.bed()))) {
                        doctor.getWork().decideNow(helper.getLevel());
                    }
                    helper.assertTrue(doctor.getSleepingPos().equals(Optional.of(ward.bed())), "In the Infirmary: " + where(helper, doctor));
                })
                .thenExecute(() -> {
                    SettlementWorld.unassign(helper.getLevel(), ward.infirmary(), doctor);
                    helper.assertTrue(InfirmaryBeds.bedOf(helper.getLevel(), ward.scene().settlement(), doctor.getUUID()).isEmpty(),
                            "Its bed is free");
                })
                .thenWaitUntil(() -> {
                    if (!doctor.getSleepingPos().equals(Optional.of(own))) {
                        doctor.getWork().decideNow(helper.getLevel());
                    }
                    helper.assertTrue(doctor.getSleepingPos().equals(Optional.of(own)), "In its own bed: " + where(helper, doctor));
                })
                .thenExecute(ward::close)
                .thenSucceed();
    }

    // ---------------------------------------------------------------- saving

    /**
     * A lying patient survives saving and loading: the settlement keeps its bed and the heal pool, and the loaded settler
     * lies down in that bed again at its next decision.
     */
    private static void patientReloads(GameTestHelper helper) {
        Ward ward = ward(helper, 10.0F);
        Settler[] loaded = new Settler[1];
        helper.startSequence()
                .thenWaitUntil(ward::layDown)
                .thenExecute(() -> {
                    ServerLevel level = helper.getLevel();
                    var ops = level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
                    var written = SettlementData.CODEC.encodeStart(ops, SettlementData.get(level)).getOrThrow();
                    InfirmaryState saved = InfirmaryBedGameTests.infirmaryOf(SettlementData.CODEC.parse(ops, written).getOrThrow(),
                            ward.infirmary());
                    helper.assertTrue(saved.bedOf(ward.patient().getUUID()).equals(Optional.of(ward.bed())), "The bed is saved: " + saved);
                    helper.assertValueEqual(saved.pool(), POOL, "The saved pool");
                    loaded[0] = reload(level, ward.patient());
                })
                .thenWaitUntil(() -> assertLiesAfterDeciding(helper, loaded[0], ward.bed()))
                .thenExecute(() -> ServiceGameTests.cleanUp(helper.getLevel(), ward.scene(), loaded[0]))
                .thenSucceed();
    }

    /**
     * A Guard below half that lies in an Infirmary bed is loaded: the bed takes the place of its post, so it does not walk
     * there first.
     */
    private static void guardReloads(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        BlockPos at = new BlockPos(12, 1, 6);
        TestSettlements.setBlock(helper, at, ModBlocks.INFIRMARY.get());
        BlockPos bed = VillagerConversionGameTests.bed(helper, new BlockPos(9, 1, 4));
        helper.assertTrue(InfirmaryBeds.toggle(helper.getLevel(), helper.absolutePos(at), bed) == InfirmaryBeds.Result.BOUND,
                "The bed is bound");
        Settler guard = scene.performer();
        DoctorTreatmentGameTests.fed(helper, guard);
        guard.setHealth(8.0F);
        helper.assertTrue(InfirmaryBeds.assign(helper.getLevel(), helper.absolutePos(at), guard.getUUID()).isPresent(), "Given it");
        Settler[] loaded = new Settler[1];
        helper.startSequence()
                .thenWaitUntil(() -> assertLiesAfterDeciding(helper, guard, bed))
                .thenExecute(() -> loaded[0] = reload(helper.getLevel(), guard))
                .thenIdle(5)
                .thenExecute(() -> {
                    for (int decision = 0; decision < 3; decision++) {
                        loaded[0].getWork().decideNow(helper.getLevel());
                        helper.assertFalse(GuardRetreatGameTests.says(loaded[0], "civmod.settler.status.retreating"),
                                "No walk to the post: " + where(helper, loaded[0]));
                    }
                })
                .thenWaitUntil(() -> assertLiesAfterDeciding(helper, loaded[0], bed))
                .thenExecute(() -> ServiceGameTests.cleanUp(helper.getLevel(), scene, loaded[0]))
                .thenSucceed();
    }

    /** Saves the settler, unloads it and loads it again, as a chunk or a world does. */
    private static Settler reload(ServerLevel level, Settler settler) {
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        settler.saveWithoutId(output);
        CompoundTag tag = output.buildResult();
        settler.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
        Settler loaded = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.LOAD);
        loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        if (!level.addFreshEntity(loaded)) {
            throw new IllegalStateException("The loaded settler " + loaded.getUUID() + " did not join the level");
        }
        return loaded;
    }

    private static void assertLiesAfterDeciding(GameTestHelper helper, Settler settler, BlockPos bed) {
        if (!settler.getSleepingPos().equals(Optional.of(bed))) {
            settler.getWork().decideNow(helper.getLevel());
        }
        helper.assertTrue(settler.isSleeping() && settler.getSleepingPos().equals(Optional.of(bed)), "In the bed: " + where(helper, settler));
    }

    // ---------------------------------------------------------------- the broken Infirmary

    /**
     * A broken Infirmary sends the Doctor's empty bottles to the drop-off point and frees the patient: a severe one goes to
     * its own bed. Bed bindings and heal pool are gone with the block, also for an Infirmary placed there again.
     */
    private static void infirmaryBroken(GameTestHelper helper) {
        Ward ward = ward(helper, 3.0F);
        BlockPos own = VillagerConversionGameTests.bed(helper, OWN_BED);
        helper.assertTrue(SettlerBeds.assign(helper.getLevel(), SettlementData.get(helper.getLevel()), Optional.of(ward.scene().settlement()),
                ward.patient().getUUID(), own) == SettlerBeds.AssignResult.ASSIGNED, "The patient has a bed of its own");
        helper.startSequence()
                .thenWaitUntil(ward::layDown)
                .thenExecute(() -> {
                    ward.emptyBottleInBuffer();
                    helper.getLevel().destroyBlock(ward.infirmary(), false);
                    helper.assertValueEqual(ward.bottlesInDropChest(), 1, "The empty bottle at the drop-off point");
                    helper.assertTrue(ward.doctor().getJobs().isEmpty(), "The Doctor is a Laborer");
                })
                .thenWaitUntil(() -> {
                    ward.patient().getWork().decideNow(helper.getLevel());
                    helper.assertTrue(ward.patient().getSleepingPos().equals(Optional.of(own)),
                            "In its own bed: " + where(helper, ward.patient()));
                })
                .thenExecute(() -> {
                    TestSettlements.setBlock(helper, ServiceGameTests.JOB_BLOCK, ModBlocks.INFIRMARY.get());
                    helper.assertTrue(ward.state().equals(InfirmaryState.NONE), "A new Infirmary starts empty: " + ward.state());
                    ward.close();
                })
                .thenSucceed();
    }

    /** An Infirmary that is its own drop-off point loses no empty bottle when it breaks: it drops as an item. */
    private static void infirmaryWasDropOff(GameTestHelper helper) {
        ServiceGameTests.Scene scene = DoctorTreatmentGameTests.infirmary(helper);
        DoctorTreatmentGameTests.setInfirmaryLevel(helper, 5);
        BlockPos infirmary = helper.absolutePos(ServiceGameTests.JOB_BLOCK);
        Container stock = DoctorTreatmentGameTests.inventory(helper);
        stock.setItem(0, PotionContents.createItemStack(Items.POTION, Potions.WATER));
        stock.setItem(1, new ItemStack(Items.KELP));
        scene.performer().setNoAi(true);
        helper.assertTrue(TestDoctor.useDose(helper.getLevel(), scene.performer(), infirmary), "A dose is used");
        helper.getLevel().destroyBlock(infirmary, false);
        helper.succeedWhen(() -> {
            helper.assertItemEntityPresent(Items.GLASS_BOTTLE, ServiceGameTests.JOB_BLOCK, 3.0);
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
        });
    }
}
