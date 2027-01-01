package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.MissionTrip;
import com.gilfort.civmod.job.WorkSave;
import com.gilfort.civmod.job.TestDoctor;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.mission.MissionOffer;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.MissionOffers;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of natural healing (vault {@code Systems/Health.md}, spec #357, ticket #359): one health per in-game hour while the
 * settler is not hungry, twice as much asleep in the own bed, none below 30 % health, and the same for the hours of a catch-up.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class HealingGameTests {

    private static final BlockPos SPOT = new BlockPos(2, 1, 2);
    /** On the floor of the Mission Board's test settlement. */
    private static final BlockPos INFIRMARY = new BlockPos(7, 1, 7);
    /** 19 of 20 health: the smallest injury. */
    private static final float ONE_POINT_MISSING = 19.0F;
    private static final long HOUR = DayClock.HOUR_TICKS;
    /** Day time of 14:00 (day time 0 is 06:00): any time inside the day will do for the live checks. */
    private static final long AFTERNOON = 8 * HOUR;
    /** Day time 0 (06:00), where the awake day of a catch-up starts. */
    private static final long DAY_START = 0L;

    private HealingGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "settler_healing_one_health_per_hour_when_fed", HealingGameTests::healsPerHour);
            register(helper, "settler_healing_none_while_hungry", HealingGameTests::noHealingWhileHungry);
            register(helper, "settler_healing_none_for_severe_injury", HealingGameTests::severeDoesNotHeal);
            register(helper, "settler_healing_doubles_in_own_bed", HealingGameTests::bedDoublesHealing);
            register(helper, "settler_healing_catches_up_missed_hours", HealingGameTests::catchUpHeals);
            register(helper, "settler_healing_window_flags_severe_injury", HealingGameTests::windowFlagsSevere);
            register(helper, "settler_healing_severe_injury_bubble", HealingGameTests::severeBubble);
            register(helper, "settler_healing_any_injury_blocks_mission", HealingGameTests::injuryBlocksMission);
            register(helper, "settler_healing_any_injury_cancels_reserved_mission", HealingGameTests::injuryCancelsReservedMission);
            register(helper, "settler_healing_reserved_mission_goes_back_with_doctor", HealingGameTests::reservedGoesBackWithDoctor);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- setup

    /** A fed, homeless settler that stands still, with the given health. */
    private static Settler settler(GameTestHelper helper, float health) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 at = Vec3.atBottomCenterOf(helper.absolutePos(SPOT));
        settler.snapTo(at.x, at.y, at.z, 0.0F, 0.0F);
        settler.setNoAi(true);
        level.addFreshEntity(settler);
        settler.getFood().setLevel(20);
        settler.setHealth(health);
        return settler;
    }

    /** The clock stands at this time of the day and the settler decides once. */
    private static void decideAt(ServerLevel level, Settler settler, long dayTime) {
        ServiceGameTests.setDayTime(level, dayTime);
        settler.getWork().decideNow(level);
    }

    // ---------------------------------------------------------------- live healing

    /** One health per in-game hour, once per hour however often the settler decides. */
    private static void healsPerHour(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = settler(helper, 10.0F);
        decideAt(level, settler, AFTERNOON);
        helper.assertTrue(settler.getHealth() == 10.0F, "The first look sets the hour, nothing heals yet: " + settler.getHealth());
        decideAt(level, settler, AFTERNOON + HOUR);
        helper.assertTrue(settler.getHealth() == 11.0F, "One hour later: 11 health, got " + settler.getHealth());
        decideAt(level, settler, AFTERNOON + HOUR + HOUR / 2);
        helper.assertTrue(settler.getHealth() == 11.0F, "Within the same hour nothing more: " + settler.getHealth());
        decideAt(level, settler, AFTERNOON + 2 * HOUR);
        helper.assertTrue(settler.getHealth() == 12.0F, "The next hour: 12 health, got " + settler.getHealth());
        settler.discard();
        helper.succeed();
    }

    /** A hungry settler (no food level, no meal, no food point) does not heal; it heals again once fed. */
    private static void noHealingWhileHungry(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = settler(helper, 10.0F);
        decideAt(level, settler, AFTERNOON);
        settler.getFood().setLevel(0);
        decideAt(level, settler, AFTERNOON + HOUR);
        helper.assertTrue(settler.getHealth() == 10.0F, "Hungry: no healing, got " + settler.getHealth());
        settler.getFood().setLevel(20);
        decideAt(level, settler, AFTERNOON + 2 * HOUR);
        helper.assertTrue(settler.getHealth() == 11.0F, "Fed again: it heals, got " + settler.getHealth());
        settler.discard();
        helper.succeed();
    }

    /** Below 30 % nothing heals; the edge is strict: 6 of 20 heals, 5 does not. */
    private static void severeDoesNotHeal(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler five = settler(helper, 5.0F);
        Settler six = settler(helper, 6.0F);
        decideAt(level, five, AFTERNOON);
        decideAt(level, six, AFTERNOON);
        decideAt(level, five, AFTERNOON + HOUR);
        decideAt(level, six, AFTERNOON + HOUR);
        helper.assertTrue(five.getHealth() == 5.0F, "5 of 20 is a severe injury and stays: " + five.getHealth());
        helper.assertTrue(six.getHealth() == 7.0F, "6 of 20 heals: " + six.getHealth());
        five.discard();
        six.discard();
        helper.succeed();
    }

    /** Asleep in its own bed a settler heals two health an hour. */
    private static void bedDoublesHealing(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = WakeUpGameTests.sleeper(helper, true);
        settler.getFood().setLevel(20);
        long night = level.getOverworldClockTime();
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(settler.isSleeping() && !settler.isSleepingWithoutBed(), "Sleeps in its bed"))
                .thenExecute(() -> {
                    settler.setHealth(10.0F);
                    ServiceGameTests.setDayTime(level, DayClock.dayTime(night) + HOUR);
                    settler.getWork().decideNow(level);
                    helper.assertTrue(settler.getHealth() == 12.0F, "Two health in one hour asleep: " + settler.getHealth());
                    WakeUpGameTests.cleanUp(helper, settler);
                })
                .thenSucceed();
    }

    // ---------------------------------------------------------------- catch-up

    /** 8 health and 6 missed hours of the awake day give 14. */
    private static void catchUpHeals(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 9; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        TestSettlements.setBlock(helper, new BlockPos(1, 1, 1), ModBlocks.LUMBERJACK_BLOCK.get());
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(helper.absolutePos(new BlockPos(1, 1, 1))).orElseThrow();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 at = Vec3.atBottomCenterOf(helper.absolutePos(SPOT));
        settler.snapTo(at.x, at.y, at.z, 0.0F, 0.0F);
        settler.setNoAi(true);
        level.addFreshEntity(settler);
        settler.joinSettlement(data, settlement);
        settler.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.COOKED_BEEF, 64));
        settler.setHealth(8.0F);
        long dayStart = DayClock.day(level) * DayClock.DAY_TICKS;
        ServiceGameTests.setDayTime(level, 6 * HOUR);
        settler.getWork().setCatchUp(dayStart + DAY_START, dayStart + 6 * HOUR);
        CatchUp.runNow(level, List.of(settler));
        helper.assertTrue(settler.getHealth() == 14.0F, "8 health and 6 missed hours give 14: " + settler.getHealth());
        settler.discard();
        forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
        helper.succeed();
    }

    // ---------------------------------------------------------------- severe injury

    /** The window knows a settler below 30 % is severely injured: 5 of 20 is, 6 of 20 is not. */
    private static void windowFlagsSevere(GameTestHelper helper) {
        Settler settler = settler(helper, 5.0F);
        helper.assertTrue(SettlerInfo.of(settler).health().severe(), "5 of 20 is a severe injury");
        settler.setHealth(6.0F);
        helper.assertFalse(SettlerInfo.of(settler).health().severe(), "6 of 20 is not");
        settler.discard();
        helper.succeed();
    }

    /** A severely injured settler shows the crossed-out bone as a problem bubble; it goes off when the injury is over. */
    private static void severeBubble(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = settler(helper, 5.0F);
        ThoughtBubble.Show on = new ThoughtBubble.Show(settler.getId(), ThoughtBubble.SEVERELY_INJURED, ModItems.CROSSED_OUT_BONE.get(), true);
        ThoughtBubble.Show off = new ThoughtBubble.Show(settler.getId(), ThoughtBubble.SEVERELY_INJURED, ModItems.CROSSED_OUT_BONE.get(), false);
        helper.assertTrue(ThoughtBubble.SEVERELY_INJURED.problem() && ThoughtBubble.SEVERELY_INJURED.repeats(), "A problem that repeats every 30 seconds");
        helper.assertTrue(ModItems.RENDER_ONLY.contains(ModItems.CROSSED_OUT_BONE), "The bone is not in the creative tab");
        settler.getWork().decideNow(level);
        helper.assertTrue(settler.getWork().recentThoughts().contains(on), "The bubble is on: " + settler.getWork().recentThoughts());
        settler.setHealth(6.0F);
        settler.getWork().decideNow(level);
        helper.assertTrue(settler.getWork().recentThoughts().contains(off), "The bubble is off at 6 of 20: " + settler.getWork().recentThoughts());
        settler.discard();
        helper.succeed();
    }

    /** An Adventurer with 19 of 20 takes no mission and waits at home; it takes one once it is full. */
    private static void injuryBlocksMission(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = MissionRunGameTests.adventurer(helper);
        BlockPos board = helper.absolutePos(MissionRunGameTests.BOARD);
        settler.getFood().setLevel(20);
        settler.setHealth(ONE_POINT_MISSING);
        helper.startSequence()
                .thenIdle(300)
                .thenExecute(() -> {
                    helper.assertTrue(settler.getWork().status(board) == JobStatus.NO_MISSION, "The board asked and found no mission: "
                            + settler.getWork().status(board));
                    helper.assertTrue(settler.getWork().missionTrip().isEmpty(), "No mission below full health: " + settler.getWork().missionTrip());
                    settler.setHealth(settler.getMaxHealth());
                })
                .thenWaitUntil(() -> helper.assertTrue(settler.getWork().missionTrip().isPresent(), "A mission once it is full: "
                        + settler.getWork().status(board)))
                .thenExecute(() -> {
                    settler.discard();
                    forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
                })
                .thenSucceed();
    }

    /** A mission reserved before the injury does not start: it goes back on the board and the settler stays home. */
    private static void injuryCancelsReservedMission(GameTestHelper helper) {
        reservedGoesBack(helper, false);
    }

    /** The same with a Doctor on shift: the departure goes first, so the mission goes back before the walk to the Doctor. */
    private static void reservedGoesBackWithDoctor(GameTestHelper helper) {
        TestSettlements.setBlock(helper, INFIRMARY, BuiltInRegistries.BLOCK.getValue(CivMod.id("infirmary")));
        reservedGoesBack(helper, true);
    }

    /**
     * An Adventurer with 19 of 20 and a reserved mission, at a departure morning.
     *
     * @param helper     the test
     * @param withDoctor whether the Infirmary at {@link #INFIRMARY} gets a Doctor on shift
     */
    private static void reservedGoesBack(GameTestHelper helper, boolean withDoctor) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = MissionRunGameTests.adventurer(helper);
        BlockPos board = helper.absolutePos(MissionRunGameTests.BOARD);
        SettlementData data = SettlementData.get(level);
        List<MissionOffer.Entry> offer = MissionRunGameTests.offer(helper);
        int index = 0;
        while (!offer.get(index).marked()) {
            index++;
        }
        Identifier mission = offer.get(index).mission();
        long offered = onBoard(helper, mission);
        helper.assertTrue(MissionOffers.take(data, board, index, mission), "The mission is taken off the board for the reservation");
        helper.assertValueEqual(onBoard(helper, mission), offered - 1, "It is off the board");
        Optional<Settler> doctor = withDoctor ? Optional.of(doctor(helper, settler)) : Optional.empty();
        settler.getFood().setLevel(20);
        settler.getFood().setMorningDay(DayClock.day(level));
        settler.setHealth(ONE_POINT_MISSING);
        settler.getWork().restore(new WorkSave.BuffersSnapshot(List.of(), List.of(), List.of(), WorkSave.CatchUpState.NONE,
                Optional.of(new MissionTrip(board, mission, -1L))));
        helper.startSequence()
                .thenIdle(300)
                .thenExecute(() -> {
                    helper.assertTrue(settler.getWork().missionTrip().isEmpty(), "The reservation is dropped: " + settler.getWork().missionTrip());
                    helper.assertFalse(settler.isAway(), "The settler did not leave");
                    helper.assertValueEqual(onBoard(helper, mission), offered, "The mission is on the board again");
                    helper.assertValueEqual(TestDoctor.visits(settler), withDoctor, "Then it goes to the Doctor, if there is one");
                    settler.discard();
                    doctor.ifPresent(Settler::discard);
                    forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
                })
                .thenSucceed();
    }

    /** A Doctor of the patient's settlement next to the Infirmary, on shift and frozen there: it treats nobody. */
    private static Settler doctor(GameTestHelper helper, Settler patient) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = SettlementData.get(level).settlement(patient.getSettlementId()).orElseThrow();
        Settler doctor = ServiceGameTests.settler(helper, settlement, Vec3.atBottomCenterOf(helper.absolutePos(INFIRMARY.west())),
                "Doctor", true);
        doctor.getFood().setMorningDay(DayClock.day(level));
        helper.assertTrue(SettlementWorld.assign(level, helper.absolutePos(INFIRMARY), doctor, ModJobs.DOCTOR.get())
                == JobAssignments.AssignResult.OK, "Doctor assigned");
        doctor.getWork().decideNow(level);
        doctor.setNoAi(true);
        return doctor;
    }

    /** How often the mission is on the board: an offer may hold it more than once. */
    private static long onBoard(GameTestHelper helper, Identifier mission) {
        return MissionRunGameTests.offer(helper).stream().filter(entry -> entry.mission().equals(mission)).count();
    }
}
