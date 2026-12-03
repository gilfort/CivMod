package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.inn.GuestBeds;
import com.gilfort.civmod.job.InfirmaryBeds;
import com.gilfort.civmod.job.MissionTrip;
import com.gilfort.civmod.job.SettlerWork;
import com.gilfort.civmod.mission.MissionOffer;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerBeds;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.InfirmaryState;
import com.gilfort.civmod.item.ScrollBinding;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.MissionOffers;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.TestSettlements;
import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the beds of an Infirmary (vault {@code Jobs/Doctor.md}, spec #368, ticket #372): binding them with the Scroll
 * of Assignment, a patient that lies in one, the bed bonus on its healing, its meals and what is saved.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class InfirmaryBedGameTests {

    private static final BlockPos INFIRMARY = new BlockPos(1, 1, 1);

    private InfirmaryBedGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "infirmary_bed_binding_and_refusals", InfirmaryBedGameTests::bindingAndRefusals);
            register(helper, "infirmary_bed_scroll_click", InfirmaryBedGameTests::scrollClick);
            register(helper, "infirmary_bed_patient_lies_by_day", InfirmaryBedGameTests::liesByDay);
            register(helper, "infirmary_bed_bonus_on_healing", InfirmaryBedGameTests::bedBonus);
            register(helper, "infirmary_bed_saved", InfirmaryBedGameTests::saved);
            register(helper, "infirmary_bed_hungry_patient", InfirmaryBedGameTests::hungryPatient);
            register(helper, "infirmary_bed_broken", InfirmaryBedGameTests::brokenBed);
            register(helper, "infirmary_bed_infirmary_broken", InfirmaryBedGameTests::brokenInfirmary);
            register(helper, "infirmary_bed_patient_dies", InfirmaryBedGameTests::patientDies);
            register(helper, "infirmary_bed_reserved_mission", InfirmaryBedGameTests::reservedMission);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- setup

    /** A level 1 Infirmary in a new settlement. */
    private static BlockPos infirmary(GameTestHelper helper) {
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 9; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        TestSettlements.setBlock(helper, INFIRMARY, ModBlocks.INFIRMARY.get());
        return helper.absolutePos(INFIRMARY);
    }

    private static BlockPos bed(GameTestHelper helper, int x, int z) {
        return VillagerConversionGameTests.bed(helper, new BlockPos(x, 1, z));
    }

    private static List<BlockPos> bound(GameTestHelper helper, BlockPos infirmary) {
        return JobBlockSite.blockAt(helper.getLevel(), infirmary).orElseThrow().infirmary().heads();
    }

    private static InfirmaryBeds.Result toggle(GameTestHelper helper, BlockPos infirmary, BlockPos clicked) {
        return InfirmaryBeds.toggle(helper.getLevel(), infirmary, clicked);
    }

    /** A fed, hurt member of the Infirmary's settlement without a job and without a bed of its own. */
    private static Settler patient(GameTestHelper helper, BlockPos infirmary, float health) {
        Settler patient = GathererGameTests.settler(helper, infirmary, new BlockPos(7, 1, 7), "Pat");
        patient.setHealth(health);
        patient.getFood().setLevel(20);
        long day = DayClock.day(helper.getLevel());
        patient.getFood().setMorningDay(day);
        patient.getFood().setEatenDay(day);
        return patient;
    }

    /** A level 1 Infirmary with one bound bed and the patient that is given it. */
    private record Ward(GameTestHelper helper, BlockPos infirmary, BlockPos bed, Settlement settlement, Settler patient, List<long[]> forced,
            long start) {

        void decide() {
            patient.getWork().decideNow(helper.getLevel());
        }

        void assertLies(String when) {
            helper.assertTrue(patient.isSleeping() && patient.getSleepingPos().equals(Optional.of(bed)),
                    when + ": in its Infirmary bed, but " + patient.statusText().getString() + " at " + helper.relativePos(patient.blockPosition()));
        }

        void release() {
            InfirmaryBeds.release(helper.getLevel(), settlement, patient.getUUID());
        }

        /** Sets the overworld clock to a day time of a day counted from the day the test began. */
        void clock(int days, long dayTime) {
            InnGameTests.setClock(helper.getLevel(), Math.floorDiv(start, DayClock.DAY_TICKS) + days, dayTime);
        }

        /** Puts the clock back; the tests of a batch share it. */
        void restoreClock() {
            clock(0, Math.floorMod(start, DayClock.DAY_TICKS));
        }

        void close() {
            patient.discard();
            forced.forEach(chunk -> helper.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false));
        }
    }

    private static Ward ward(GameTestHelper helper, float health) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        BlockPos infirmary = infirmary(helper);
        BlockPos bed = bed(helper, 4, 4);
        helper.assertTrue(toggle(helper, infirmary, bed) == InfirmaryBeds.Result.BOUND, "The bed is bound");
        Settler patient = patient(helper, infirmary, health);
        helper.assertTrue(InfirmaryBeds.assign(level, infirmary, patient.getUUID()).equals(Optional.of(bed)), "The patient gets the bed");
        Settlement settlement = SettlementData.get(level).settlementAt(infirmary).orElseThrow();
        return new Ward(helper, infirmary, bed, settlement, patient, forced, level.getOverworldClockTime());
    }

    // ---------------------------------------------------------------- binding

    /**
     * A click binds a bed and a second one frees it; a level 1 Infirmary holds 2 beds, level 2 holds 4. Refused: no bed, a bed
     * beyond the 12 blocks, a settler's bed, a guest bed of an inn. A bound bed is no settler bed and no guest bed.
     */
    private static void bindingAndRefusals(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos infirmary = infirmary(helper);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(infirmary).orElseThrow();
        BlockPos near = bed(helper, 3, 3);
        BlockPos second = bed(helper, 5, 3);
        BlockPos third = bed(helper, 7, 3);
        BlockPos owned = bed(helper, 9, 3);
        BlockPos far = bed(helper, 15, 3);

        helper.assertTrue(toggle(helper, infirmary, helper.absolutePos(new BlockPos(1, 0, 3))) == InfirmaryBeds.Result.NOT_A_BED,
                "A stone block is no bed");
        helper.assertTrue(toggle(helper, infirmary, far) == InfirmaryBeds.Result.TOO_FAR, "A bed beyond 12 blocks is refused");
        helper.assertTrue(toggle(helper, infirmary, near) == InfirmaryBeds.Result.BOUND, "A bed in the radius is bound");
        helper.assertTrue(toggle(helper, infirmary, second.south()) == InfirmaryBeds.Result.BOUND, "The foot of a bed binds its head");
        helper.assertTrue(bound(helper, infirmary).equals(List.of(near, second)), "Two beds: " + bound(helper, infirmary));
        helper.assertTrue(toggle(helper, infirmary, third) == InfirmaryBeds.Result.FULL, "A level 1 Infirmary holds 2 beds");

        Settler tenant = TavernGameTests.settler(helper, infirmary, new BlockPos(2, 1, 6));
        SettlerBeds.assign(level, data, Optional.of(settlement), tenant.getUUID(), owned);
        helper.assertTrue(toggle(helper, infirmary, owned) == InfirmaryBeds.Result.TAKEN, "A bed a settler owns is refused");
        helper.assertTrue(SettlerBeds.assign(level, data, Optional.of(settlement), tenant.getUUID(), near)
                == SettlerBeds.AssignResult.INFIRMARY_BED, "The Scroll never gives an Infirmary bed to a settler");
        Settler newcomer = TavernGameTests.settler(helper, infirmary, new BlockPos(2, 1, 7));
        helper.assertTrue(SettlerBeds.ensureBed(level, data, settlement, newcomer.getUUID(), infirmary).equals(Optional.of(third)),
                "A settler looking for a bed skips the Infirmary beds: " + settlement.bedOf(newcomer.getUUID()));

        TestSettlements.setBlock(helper, new BlockPos(1, 1, 6), ModBlocks.PANTRY_BLOCK.get());
        BlockPos pantry = helper.absolutePos(new BlockPos(1, 1, 6));
        helper.assertTrue(GuestBeds.toggle(level, data, pantry, near) == GuestBeds.Result.TAKEN, "No inn takes an Infirmary bed");
        BlockPos guest = bed(helper, 5, 7);
        helper.assertTrue(GuestBeds.toggle(level, data, pantry, guest) == GuestBeds.Result.BOUND, "A guest bed of the inn");
        helper.assertTrue(toggle(helper, infirmary, guest) == InfirmaryBeds.Result.TAKEN, "No Infirmary takes a guest bed");

        helper.assertTrue(toggle(helper, infirmary, near) == InfirmaryBeds.Result.UNBOUND, "The same bed frees it");
        helper.assertTrue(bound(helper, infirmary).equals(List.of(second)), "One bed left: " + bound(helper, infirmary));
        helper.assertTrue(SettlerBeds.assign(level, data, Optional.of(settlement), tenant.getUUID(), near)
                == SettlerBeds.AssignResult.ASSIGNED, "A freed bed is a settler bed again");

        SettlementManager.setLevel(data, infirmary, 2, SettlementManager.Listener.NONE);
        for (BlockPos extra : List.of(bed(helper, 3, 7), bed(helper, 7, 7), bed(helper, 9, 7))) {
            helper.assertTrue(toggle(helper, infirmary, extra) == InfirmaryBeds.Result.BOUND, "A level 2 Infirmary holds 4 beds");
        }
        helper.assertTrue(toggle(helper, infirmary, bed(helper, 11, 7)) == InfirmaryBeds.Result.FULL, "Not a fifth one");
        List.of(tenant, newcomer).forEach(Settler::discard);
        helper.succeed();
    }

    /** The Scroll bound to an Infirmary binds and frees a bed by a click and says so; it records no work point there. */
    private static void scrollClick(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos infirmary = infirmary(helper);
        BlockPos bed = bed(helper, 3, 3);
        List<Component> overlay = new ArrayList<>();
        ServerPlayer player = TestPlayers.add(helper, Vec3.atBottomCenterOf(infirmary), message -> { }, overlay::add);
        try {
            ItemStack scroll = new ItemStack(ModItems.SCROLL_OF_ASSIGNMENT.get());
            scroll.set(ModDataComponents.SCROLL_BINDING.get(), ScrollBinding.jobBlock(infirmary, "Doctor"));
            UseOnContext click = new UseOnContext(level, player, InteractionHand.MAIN_HAND, scroll,
                    new BlockHitResult(Vec3.atCenterOf(bed), Direction.UP, bed, false));
            scroll.getItem().onItemUseFirst(scroll, click);
            helper.assertTrue(bound(helper, infirmary).equals(List.of(bed)), "Bound by the click: " + bound(helper, infirmary));
            scroll.getItem().onItemUseFirst(scroll, click);
            helper.assertTrue(bound(helper, infirmary).isEmpty(), "Freed by the second click: " + bound(helper, infirmary));
            helper.assertTrue(keys(overlay).equals(List.of("civmod.scroll.infirmary_bed.bound", "civmod.scroll.infirmary_bed.unbound")),
                    "What the player reads: " + keys(overlay));
        } finally {
            TestPlayers.remove(player);
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- lying

    /**
     * A patient goes to its Infirmary bed by day and stays in it over noon, the evening, the night and a skipped night. Woken by
     * something else (vanilla wakes sleepers when it loads or hurts them) it lies down again. Released, it gets up.
     */
    private static void liesByDay(GameTestHelper helper) {
        Ward ward = ward(helper, 10.0F);
        ServerLevel level = helper.getLevel();
        helper.assertTrue(InfirmaryBeds.freeBeds(level, ward.infirmary()).isEmpty(), "A bed given to a patient is not free");
        ward.decide();
        helper.startSequence()
                .thenWaitUntil(() -> ward.assertLies("By day"))
                .thenIdle(40)
                .thenExecute(() -> {
                    ward.assertLies("Two seconds later");
                    for (long dayTime : new long[] {6000L, 12000L, 16000L}) {
                        ward.clock(0, dayTime);
                        ward.decide();
                        ward.assertLies("At day time " + dayTime);
                    }
                    ward.clock(1, 2000L);
                    ward.decide();
                    ward.assertLies("The next morning");
                    ward.restoreClock();
                    ward.patient().stopSleeping();
                    ward.decide();
                })
                .thenWaitUntil(() -> ward.assertLies("Woken by something else"))
                .thenExecute(() -> {
                    ward.release();
                    ward.decide();
                    helper.assertFalse(ward.patient().isSleeping(), "Released: up at once");
                    helper.assertTrue(InfirmaryBeds.freeBeds(level, ward.infirmary()).equals(List.of(ward.bed())), "The bed is free again");
                    ward.close();
                })
                .thenSucceed();
    }

    // ---------------------------------------------------------------- healing

    /**
     * A patient without a bed of its own heals 2 an hour in its Infirmary bed, but nothing below 6 health or while hungry;
     * out of the bed it heals 1 an hour again.
     */
    private static void bedBonus(GameTestHelper helper) {
        Ward ward = ward(helper, 10.0F);
        ward.decide();
        helper.startSequence()
                .thenWaitUntil(() -> ward.assertLies("Before the first hour"))
                .thenExecute(() -> {
                    // Sets the hour the healing counts from.
                    ward.clock(0, 5000L);
                    ward.decide();
                    assertHealth(helper, ward, 6000L, 6.0F, 8.0F, "2 an hour in the bed");
                    assertHealth(helper, ward, 7000L, 5.0F, 5.0F, "Nothing below 6 health");
                    emptyPockets(ward.patient());
                    ward.patient().getFood().setLevel(0);
                    assertHealth(helper, ward, 8000L, 10.0F, 10.0F, "Nothing while hungry");
                    ward.patient().getFood().setLevel(20);
                    assertHealth(helper, ward, 9000L, 10.0F, 12.0F, "Fed again");
                    ward.release();
                    ward.decide();
                    assertHealth(helper, ward, 10000L, 10.0F, 11.0F, "Out of the bed");
                    ward.restoreClock();
                    ward.close();
                })
                .thenSucceed();
    }

    private static void assertHealth(GameTestHelper helper, Ward ward, long dayTime, float before, float after, String when) {
        ward.patient().setHealth(before);
        ward.clock(0, dayTime);
        ward.decide();
        helper.assertTrue(ward.patient().getHealth() == after, when + ": " + after + " health, got " + ward.patient().getHealth());
    }

    private static void emptyPockets(Settler settler) {
        for (int slot = Settler.POCKETS_START; slot < Settler.POCKETS_START + Settler.POCKETS_SIZE; slot++) {
            settler.getInventory().setItem(slot, ItemStack.EMPTY);
        }
    }

    // ---------------------------------------------------------------- meals

    /**
     * A hungry patient eats from its pockets where it lies. With empty pockets it stays while there is no food anywhere, gets up
     * for its meal as soon as a food point has some, and comes back to its bed.
     */
    private static void hungryPatient(GameTestHelper helper) {
        Ward ward = ward(helper, 10.0F);
        Settler patient = ward.patient();
        Container pantry = foodPoint(helper);
        ward.decide();
        helper.startSequence()
                .thenWaitUntil(() -> ward.assertLies("Before it is hungry"))
                .thenExecute(() -> {
                    emptyPockets(patient);
                    patient.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.BREAD, 4));
                    patient.getFood().setLevel(3);
                    for (int i = 0; i < 4 && patient.getFood().level() < SettlerFood.HUNGRY; i++) {
                        ward.decide();
                        ward.assertLies("Eating from its pockets");
                    }
                    helper.assertTrue(patient.getFood().level() >= SettlerFood.HUNGRY, "Fed from the pockets: " + patient.getFood().level());

                    emptyPockets(patient);
                    patient.getFood().setLevel(3);
                    ward.decide();
                    ward.assertLies("No food anywhere");

                    pantry.setItem(0, new ItemStack(Items.BREAD, 32));
                    ward.decide();
                    helper.assertFalse(patient.isSleeping(), "Up for its meal");
                    helper.assertTrue(InfirmaryBeds.bedOf(helper.getLevel(), ward.settlement(), patient.getUUID())
                            .equals(Optional.of(ward.bed())), "The bed stays its own meanwhile");
                })
                .thenWaitUntil(() -> {
                    helper.assertTrue(patient.getFood().level() >= SettlerFood.HUNGRY, "It ate: " + patient.getFood().level());
                    ward.assertLies("Back after the meal");
                })
                .thenExecute(ward::close)
                .thenSucceed();
    }

    /** An empty Pantry, which becomes the settlement's food point once it holds food. */
    private static Container foodPoint(GameTestHelper helper) {
        BlockPos pantry = new BlockPos(7, 1, 1);
        TestSettlements.setBlock(helper, pantry, ModBlocks.PANTRY_BLOCK.get());
        return (Container) helper.getLevel().getBlockEntity(helper.absolutePos(pantry));
    }

    // ---------------------------------------------------------------- missions

    /**
     * An Adventurer with a reserved mission gets an Infirmary bed. The departure goes first: being hurt it stays, the mission
     * goes back on the board, and it lies down.
     */
    private static void reservedMission(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler adventurer = MissionRunGameTests.adventurer(helper);
        BlockPos pos = new BlockPos(6, 1, 4);
        TestSettlements.setBlock(helper, pos, ModBlocks.INFIRMARY.get());
        BlockPos infirmary = helper.absolutePos(pos);
        BlockPos bed = bed(helper, 4, 4);
        helper.assertTrue(toggle(helper, infirmary, bed) == InfirmaryBeds.Result.BOUND, "The bed is bound");
        BlockPos board = helper.absolutePos(MissionRunGameTests.BOARD);
        List<MissionOffer.Entry> offer = MissionRunGameTests.offer(helper);
        int index = 0;
        while (!offer.get(index).marked()) {
            index++;
        }
        Identifier mission = offer.get(index).mission();
        helper.assertTrue(MissionOffers.take(SettlementData.get(level), board, index, mission), "Taken off the board");
        adventurer.getFood().setLevel(20);
        adventurer.getFood().setMorningDay(DayClock.day(level));
        adventurer.setHealth(10.0F);
        adventurer.getWork().restore(new SettlerWork.BuffersSnapshot(List.of(), List.of(), List.of(), SettlerWork.CatchUpState.NONE,
                Optional.of(new MissionTrip(board, mission, -1L))));
        helper.assertTrue(InfirmaryBeds.assign(level, infirmary, adventurer.getUUID()).equals(Optional.of(bed)), "It gets the bed");
        helper.startSequence()
                .thenWaitUntil(() -> {
                    helper.assertTrue(adventurer.getWork().missionTrip().isEmpty(), "The reservation is dropped");
                    helper.assertTrue(MissionRunGameTests.offer(helper).stream().anyMatch(entry -> entry.mission().equals(mission)),
                            "The mission is on the board again");
                    helper.assertTrue(adventurer.getSleepingPos().equals(Optional.of(bed)), "Then it lies in its bed: "
                            + adventurer.statusText().getString());
                })
                .thenExecute(() -> {
                    helper.assertFalse(adventurer.isAway(), "It did not leave");
                    adventurer.discard();
                    forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
                })
                .thenSucceed();
    }

    // ---------------------------------------------------------------- ends

    /** A bound bed that is broken falls away: the patient has no bed and gets up. */
    private static void brokenBed(GameTestHelper helper) {
        Ward ward = ward(helper, 10.0F);
        ServerLevel level = helper.getLevel();
        ward.decide();
        helper.startSequence()
                .thenWaitUntil(() -> ward.assertLies("Before the bed breaks"))
                .thenExecute(() -> {
                    level.destroyBlock(ward.bed(), false);
                    ward.decide();
                    helper.assertFalse(ward.patient().isSleeping(), "Up");
                    helper.assertTrue(InfirmaryBeds.bedOf(level, ward.settlement(), ward.patient().getUUID()).isEmpty(), "No bed any more");
                    helper.assertTrue(bound(helper, ward.infirmary()).isEmpty(), "The binding is gone: " + bound(helper, ward.infirmary()));
                    ward.close();
                })
                .thenSucceed();
    }

    /** With the Infirmary broken the patient gets up, and Villagers can claim the bed again. */
    private static void brokenInfirmary(GameTestHelper helper) {
        Ward ward = ward(helper, 10.0F);
        ServerLevel level = helper.getLevel();
        helper.assertFalse(villagersCanClaim(level, ward.bed()), "A bound bed is no home for a Villager");
        ward.decide();
        helper.startSequence()
                .thenWaitUntil(() -> ward.assertLies("Before the Infirmary breaks"))
                .thenExecute(() -> {
                    level.destroyBlock(ward.infirmary(), false);
                    ward.decide();
                    helper.assertFalse(ward.patient().isSleeping(), "Up");
                    helper.assertTrue(villagersCanClaim(level, ward.bed()), "The bed's POI ticket is free again");
                    ward.close();
                })
                .thenSucceed();
    }

    private static boolean villagersCanClaim(ServerLevel level, BlockPos bed) {
        return level.getPoiManager().getInRange(type -> type.is(PoiTypes.HOME), bed, 0, PoiManager.Occupancy.HAS_SPACE)
                .anyMatch(record -> record.getPos().equals(bed));
    }

    /** A patient that dies leaves its bed to the next one. */
    private static void patientDies(GameTestHelper helper) {
        Ward ward = ward(helper, 10.0F);
        ServerLevel level = helper.getLevel();
        ward.patient().kill(level);
        helper.assertTrue(InfirmaryBeds.freeBeds(level, ward.infirmary()).equals(List.of(ward.bed())),
                "The bed is free: " + InfirmaryBeds.freeBeds(level, ward.infirmary()));
        ward.close();
        helper.succeed();
    }

    // ---------------------------------------------------------------- saving

    /** The bound beds and their patients load back; a save from before the beds loads with none. */
    private static void saved(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos infirmary = infirmary(helper);
        BlockPos taken = bed(helper, 3, 3);
        BlockPos free = bed(helper, 5, 3);
        toggle(helper, infirmary, taken);
        toggle(helper, infirmary, free);
        UUID patient = UUID.randomUUID();
        helper.assertTrue(InfirmaryBeds.assign(level, infirmary, patient).equals(Optional.of(taken)), "The first free bed");

        var ops = level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        SettlementData data = SettlementData.get(level);
        JsonElement written = SettlementData.CODEC.encodeStart(ops, data).getOrThrow();
        InfirmaryState loaded = infirmaryOf(SettlementData.CODEC.parse(ops, written).getOrThrow(), infirmary);
        helper.assertTrue(loaded.heads().equals(List.of(taken, free)), "Both beds load back: " + loaded);
        helper.assertTrue(loaded.bedOf(patient).equals(Optional.of(taken)), "The patient keeps its bed: " + loaded);

        helper.assertTrue(removeKey(written, "infirmary") > 0, "The save holds the beds: " + written);
        InfirmaryState old = infirmaryOf(SettlementData.CODEC.parse(ops, written).getOrThrow(), infirmary);
        helper.assertTrue(old.equals(InfirmaryState.NONE), "An older save has no beds: " + old);
        helper.succeed();
    }

    private static InfirmaryState infirmaryOf(SettlementData data, BlockPos infirmary) {
        return data.settlementAt(infirmary).orElseThrow().block(infirmary).orElseThrow().infirmary();
    }

    /** Removes a key everywhere in a saved tree; returns how often it was there. */
    private static int removeKey(JsonElement tree, String key) {
        int removed = 0;
        if (tree.isJsonObject()) {
            removed = tree.getAsJsonObject().remove(key) == null ? 0 : 1;
            for (var entry : tree.getAsJsonObject().entrySet()) {
                removed += removeKey(entry.getValue(), key);
            }
        } else if (tree.isJsonArray()) {
            for (JsonElement element : tree.getAsJsonArray()) {
                removed += removeKey(element, key);
            }
        }
        return removed;
    }

    private static List<String> keys(List<Component> messages) {
        return messages.stream().map(message -> message.getContents() instanceof TranslatableContents contents ? contents.getKey() : "").toList();
    }
}
