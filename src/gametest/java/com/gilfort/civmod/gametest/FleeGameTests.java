package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.MobTargetsSettlerEvent;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThreatRules;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the flight of civilians (vault {@code Systems/Health.md}, spec #357, ticket #362): a settler without a Guard
 * job runs to the nearest Guard Post or Guard, otherwise to its bed, and works on when the mob is gone; a Guard stays; a
 * settler hurt in its sleep wakes up and lies down again only after 10 seconds without a threat; the flight starts from the
 * event of a pick or from a hit, never from a scan.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class FleeGameTests {

    private static final BlockPos POST = ServiceGameTests.JOB_BLOCK;
    /** The head of the bed; its foot lies south of it. */
    private static final BlockPos BED = new BlockPos(4, 1, 4);
    /** The damage of a zombie hit on normal difficulty. */
    private static final float ZOMBIE_HIT = 3.0F;
    /** Side lengths of the stone floor. */
    private static final int FLOOR_WIDTH = 15;
    private static final int FLOOR_DEPTH = 9;
    /** Free height above the floor. */
    private static final int FREE_HEIGHT = 3;
    /** A settler this close to its refuge, in blocks, has arrived. */
    private static final double ARRIVED_BLOCKS = 3.5;
    /** Ticks a flight to the other side of the floor takes at most. */
    private static final int RUN_TICKS = 300;
    /** More than the 100 ticks between two decisions of a settler. */
    private static final int TWO_DECISIONS_TICKS = 220;
    /** A Clerk stands this close to the middle of its counter, in blocks. */
    private static final double COUNTER_BLOCKS = 2.5;
    /** Where the far zombie stands, in blocks east of the origin: 30 blocks from the bed. */
    private static final int FAR_MOB_X = 34;
    private static final String FLEEING = "civmod.settler.status.fleeing";

    private FleeGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "threat_rules_numbers", FleeGameTests::numbers);
            register(helper, "civilian_flees_to_guard_post", FleeGameTests::fleesToPost);
            register(helper, "civilian_flees_to_nearest_guard", FleeGameTests::fleesToGuard);
            register(helper, "civilian_flees_to_own_bed_without_guard", FleeGameTests::fleesToBed);
            register(helper, "civilian_ignores_guard_of_another_settlement_as_refuge", FleeGameTests::ignoresStrangeGuard);
            register(helper, "civilian_works_on_when_mob_is_gone", FleeGameTests::worksOn);
            register(helper, "guard_does_not_flee", FleeGameTests::guardStays);
            register(helper, "civilian_flees_when_hurt", FleeGameTests::fleesWhenHurt);
            register(helper, "civilian_flees_from_zombie_that_picks_it", FleeGameTests::fleesFromPickingZombie);
            register(helper, "civilian_flight_starts_from_event_not_scan", FleeGameTests::noScan);
            register(helper, "settler_hurt_in_bed_wakes_and_flees", FleeGameTests::hurtInBed);
            register(helper, "settler_lies_down_after_ten_seconds_without_threat", FleeGameTests::liesDownAgain);
            register(helper, "settler_lies_down_while_the_mob_is_beyond_16_blocks", FleeGameTests::liesDownWithFarMob);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- setup

    private static void floor(GameTestHelper helper) {
        for (int x = 0; x < FLOOR_WIDTH; x++) {
            for (int z = 0; z < FLOOR_DEPTH; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                for (int y = 1; y <= FREE_HEIGHT; y++) {
                    helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                }
            }
        }
    }

    /** A settlement of a Mission Board at {@link #POST}, without a Guard, on a stone floor. */
    private static Settlement board(GameTestHelper helper) {
        floor(helper);
        TestSettlements.setBlock(helper, POST, ModBlocks.MISSION_BOARD.get());
        return SettlementData.get(helper.getLevel()).settlementAt(helper.absolutePos(POST)).orElseThrow();
    }

    /** A Guard Post at {@link #POST} and its Guard, on a stone floor. */
    private static ServiceGameTests.Scene guardScene(GameTestHelper helper) {
        return ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
    }

    private static Settler civilian(GameTestHelper helper, Settlement settlement, BlockPos at) {
        return ServiceGameTests.settler(helper, settlement, Vec3.atBottomCenterOf(helper.absolutePos(at)), "Civilian", true);
    }

    /** A zombie that stands where it is and goes for the settler, in no hurry to burn. */
    private static Zombie zombie(GameTestHelper helper, BlockPos at, Settler settler) {
        Zombie zombie = helper.spawn(EntityTypes.ZOMBIE, at);
        zombie.setPersistenceRequired();
        zombie.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN));
        zombie.setNoAi(true);
        zombie.setTarget(settler);
        return zombie;
    }

    /** The mob has picked the settler: the event the target goal posts. */
    private static void picks(Zombie zombie, Settler settler) {
        NeoForge.EVENT_BUS.post(new MobTargetsSettlerEvent(zombie, settler));
    }

    private static boolean fleeing(Settler settler) {
        return settler.statusText().getString().equals(Component.translatable(FLEEING).getString());
    }

    private static boolean near(Settler settler, BlockPos relative, GameTestHelper helper) {
        return ServiceGameTests.horizontalDistance(helper, settler, relative) <= ARRIVED_BLOCKS;
    }

    /** A bed with its head at the given spot, its foot south of it. */
    private static void bed(GameTestHelper helper, BlockPos relativeHead) {
        ServerLevel level = helper.getLevel();
        BlockPos head = helper.absolutePos(relativeHead);
        BlockState state = Blocks.BED.pick(DyeColor.BLUE).defaultBlockState().setValue(BedBlock.FACING, Direction.NORTH);
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        level.setBlock(head.relative(Direction.SOUTH), state.setValue(BedBlock.PART, BedPart.FOOT), flags);
        level.setBlock(head, state.setValue(BedBlock.PART, BedPart.HEAD), flags);
    }

    /** A settler of the Mission Board fed and done for the day: at night it only goes to bed. */
    private static Settler adventurer(GameTestHelper helper, Settlement settlement, BlockPos at) {
        ServerLevel level = helper.getLevel();
        Settler settler = civilian(helper, settlement, at);
        long day = DayClock.day(level);
        settler.getFood().setMorningDay(day);
        settler.getFood().setEatenDay(day);
        SettlementData data = SettlementData.get(level);
        TestAssignments.assign(data, helper.absolutePos(POST), settler.getUUID(), "Civilian", settlement.id(), List.of());
        settler.addJob(new SettlerJob(ModJobs.ADVENTURER.get(), helper.absolutePos(POST)));
        return settler;
    }

    private static void cleanUp(GameTestHelper helper, List<long[]> forced, Entity... entities) {
        for (Entity entity : entities) {
            entity.discard();
        }
        forced.forEach(chunk -> helper.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false));
    }

    // ---------------------------------------------------------------- the numbers

    /** The numbers of the spec, as literals: 16 blocks, 10 seconds, and who keeps what going. */
    private static void numbers(GameTestHelper helper) {
        helper.assertTrue(ThreatRules.THREAT_RANGE_BLOCKS == 16.0, "A threat counts within 16 blocks: " + ThreatRules.THREAT_RANGE_BLOCKS);
        helper.assertTrue(ThreatRules.CALM_TICKS == 200L, "A settler lies down after 10 seconds: " + ThreatRules.CALM_TICKS);
        helper.assertTrue(ThreatRules.keepsSettlerUp(true, true, 16.0), "A mob at 16 blocks keeps the settler up");
        helper.assertFalse(ThreatRules.keepsSettlerUp(true, true, 16.5), "A mob at 16.5 blocks does not");
        helper.assertFalse(ThreatRules.keepsSettlerUp(false, true, 3.0), "A dead mob does not");
        helper.assertFalse(ThreatRules.keepsSettlerUp(true, false, 3.0), "A mob without the settler as target does not");
        helper.assertTrue(ThreatRules.keepsFlightGoing(true, true, 30.0), "A mob that has just picked the settler from 30 blocks keeps the flight going");
        helper.assertFalse(ThreatRules.keepsFlightGoing(true, true, 41.0), "A mob far out does not");
        helper.assertFalse(ThreatRules.keepsFlightGoing(true, false, 3.0), "A mob that lost its target does not");
        helper.assertFalse(ThreatRules.keepsFlightGoing(false, true, 3.0), "A dead mob does not");
        helper.assertFalse(ThreatRules.isCalm(0L, 199L), "Not calm after 199 ticks");
        helper.assertTrue(ThreatRules.isCalm(0L, 200L), "Calm after 200 ticks");
        helper.succeed();
    }

    // ---------------------------------------------------------------- where it flees to

    /** The zombie stands behind the civilian; the Guard Post is across the floor, and the settler runs there. */
    private static void fleesToPost(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guardScene(helper);
        scene.performer().discard();
        Settler settler = civilian(helper, scene.settlement(), new BlockPos(12, 1, 6));
        Zombie zombie = zombie(helper, new BlockPos(13, 1, 4), settler);
        picks(zombie, settler);

        helper.startSequence()
                .thenExecuteAfter(2, () -> helper.assertTrue(fleeing(settler), "Fleeing: " + settler.statusText().getString()))
                .thenWaitUntil(() -> helper.assertTrue(near(settler, POST, helper), "At the Guard Post: " + helper.relativePos(settler.blockPosition())))
                .thenExecute(() -> cleanUp(helper, scene.forced(), zombie, settler))
                .thenSucceed();
    }

    /** The Guard stands nearer than the Guard Post, so the settler runs to the Guard. */
    private static void fleesToGuard(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guardScene(helper);
        Settler guard = scene.performer();
        guard.setNoAi(true);
        BlockPos guardSpot = new BlockPos(11, 1, 7);
        Vec3 at = Vec3.atBottomCenterOf(helper.absolutePos(guardSpot));
        guard.teleportTo(at.x, at.y, at.z);
        Settler settler = civilian(helper, scene.settlement(), new BlockPos(6, 1, 7));
        Zombie zombie = zombie(helper, new BlockPos(3, 1, 7), settler);
        picks(zombie, settler);

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(near(settler, guardSpot, helper), "At the Guard: " + helper.relativePos(settler.blockPosition())))
                .thenExecute(() -> cleanUp(helper, scene.forced(), zombie, settler, guard))
                .thenSucceed();
    }

    /** Without a Guard Post or a Guard the settler runs to its own bed. */
    private static void fleesToBed(GameTestHelper helper) {
        Settlement settlement = board(helper);
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(FLOOR_WIDTH, 0, FLOOR_DEPTH));
        bed(helper, BED);
        Settler settler = civilian(helper, settlement, new BlockPos(12, 1, 6));
        SettlementData.get(helper.getLevel()).assignBed(settlement, helper.absolutePos(BED), settler.getUUID());
        Zombie zombie = zombie(helper, new BlockPos(13, 1, 4), settler);
        picks(zombie, settler);

        helper.startSequence()
                .thenExecuteAfter(2, () -> helper.assertTrue(fleeing(settler), "Fleeing: " + settler.statusText().getString()))
                .thenWaitUntil(() -> helper.assertTrue(near(settler, BED, helper), "At its bed: " + helper.relativePos(settler.blockPosition())))
                .thenExecute(() -> cleanUp(helper, forced, zombie, settler))
                .thenSucceed();
    }

    /** A Guard that belongs to no settlement stands nearer than the bed: only Guards of the own settlement count as refuge. */
    private static void ignoresStrangeGuard(GameTestHelper helper) {
        Settlement settlement = board(helper);
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(FLOOR_WIDTH, 0, FLOOR_DEPTH));
        bed(helper, BED);
        Settler settler = civilian(helper, settlement, new BlockPos(12, 1, 6));
        SettlementData.get(helper.getLevel()).assignBed(settlement, helper.absolutePos(BED), settler.getUUID());
        BlockPos strangeSpot = new BlockPos(10, 1, 6);
        Settler stranger = ServiceGameTests.settler(helper, settlement, Vec3.atBottomCenterOf(helper.absolutePos(strangeSpot)), "Stranger Guard", false);
        stranger.addJob(new SettlerJob(ModJobs.GUARD.get(), helper.absolutePos(POST)));
        stranger.setNoAi(true);
        Zombie zombie = zombie(helper, new BlockPos(13, 1, 4), settler);
        picks(zombie, settler);

        helper.startSequence()
                .thenExecuteAfter(2, () -> helper.assertTrue(fleeing(settler), "Fleeing: " + settler.statusText().getString()))
                .thenWaitUntil(() -> helper.assertTrue(near(settler, BED, helper), "At its own bed, not at the other Guard: " + helper.relativePos(settler.blockPosition())))
                .thenExecute(() -> cleanUp(helper, forced, zombie, settler, stranger))
                .thenSucceed();
    }

    // ---------------------------------------------------------------- when the flight ends

    /** A Clerk runs from its counter to a bed across the floor and walks back to the counter once the mob has lost its target. */
    private static void worksOn(GameTestHelper helper) {
        floor(helper);
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(FLOOR_WIDTH, 0, FLOOR_DEPTH));
        BlockPos clerk = ClerkGameTests.clerkWithStorage(helper);
        SettlementData data = SettlementData.get(helper.getLevel());
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        Settler settler = civilian(helper, settlement, new BlockPos(12, 1, 2));
        settler.getFood().setMorningDay(DayClock.day(helper.getLevel()));
        TestAssignments.assign(data, clerk, settler.getUUID(), "Civilian", settlement.id(), List.of());
        settler.addJob(new SettlerJob(ModJobs.CLERK.get(), clerk));
        BlockPos farBed = new BlockPos(13, 1, 5);
        bed(helper, farBed);
        data.assignBed(settlement, helper.absolutePos(farBed), settler.getUUID());
        Zombie zombie = zombie(helper, new BlockPos(7, 1, 7), settler);
        Vec3 counter = Vec3.atBottomCenterOf(clerk);

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(settler.position().distanceTo(counter) < COUNTER_BLOCKS, "At the counter: " + settler.statusText().getString()))
                .thenExecute(() -> picks(zombie, settler))
                .thenExecuteAfter(2, () -> helper.assertTrue(fleeing(settler), "Fleeing: " + settler.statusText().getString()))
                .thenExecuteAfter(RUN_TICKS, () -> {
                    helper.assertTrue(fleeing(settler) && near(settler, farBed, helper),
                            "Fleeing at the bed while the zombie goes for it: " + settler.statusText().getString());
                    zombie.setTarget(null);
                })
                .thenWaitUntil(() -> helper.assertFalse(fleeing(settler), "No longer fleeing"))
                .thenWaitUntil(() -> helper.assertTrue(settler.position().distanceTo(counter) < COUNTER_BLOCKS && settler.getWork().activeJob().isPresent(),
                        "Back at the counter: " + settler.statusText().getString()))
                .thenExecute(() -> cleanUp(helper, forced, zombie, settler))
                .thenSucceed();
    }

    /** A Guard with a zombie on its heels keeps its post: neither the pick nor a hit makes it flee. */
    private static void guardStays(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guardScene(helper);
        Settler guard = scene.performer();
        Zombie zombie = zombie(helper, new BlockPos(6, 1, 6), guard);
        ServerLevel level = helper.getLevel();
        picks(zombie, guard);
        guard.hurtServer(level, level.damageSources().mobAttack(zombie), ZOMBIE_HIT);

        helper.startSequence()
                .thenExecuteAfter(TWO_DECISIONS_TICKS, () -> {
                    helper.assertFalse(guard.getFlight().active(), "The Guard does not flee");
                    helper.assertFalse(fleeing(guard), "Its status does not read Fleeing: " + guard.statusText().getString());
                    cleanUp(helper, scene.forced(), zombie, guard);
                })
                .thenSucceed();
    }

    // ---------------------------------------------------------------- what starts a flight

    /** A hit of a mob starts the flight without any event. */
    private static void fleesWhenHurt(GameTestHelper helper) {
        Settlement settlement = board(helper);
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(FLOOR_WIDTH, 0, FLOOR_DEPTH));
        Settler settler = civilian(helper, settlement, new BlockPos(8, 1, 6));
        Zombie zombie = zombie(helper, new BlockPos(9, 1, 6), settler);
        ServerLevel level = helper.getLevel();
        helper.assertFalse(settler.getFlight().active(), "Calm before the hit");

        helper.assertTrue(settler.hurtServer(level, level.damageSources().mobAttack(zombie), ZOMBIE_HIT), "The hit goes through");
        helper.assertTrue(settler.getFlight().active() && fleeing(settler), "Fleeing after the hit: " + settler.statusText().getString());
        cleanUp(helper, forced, zombie, settler);
        helper.succeed();
    }

    /** The real thing: a zombie with its AI on picks a settler through the target goal, and the settler flees. */
    private static void fleesFromPickingZombie(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guardScene(helper);
        scene.performer().discard();
        Settler settler = civilian(helper, scene.settlement(), new BlockPos(3, 1, 6));
        Zombie zombie = helper.spawn(EntityTypes.ZOMBIE, new BlockPos(12, 1, 6));
        zombie.setPersistenceRequired();
        zombie.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN));

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(zombie.getTarget() == settler && fleeing(settler),
                        "The zombie picks the settler and it flees: " + zombie.getTarget() + ", " + settler.statusText().getString()))
                .thenExecute(() -> cleanUp(helper, scene.forced(), zombie, settler))
                .thenSucceed();
    }

    /** A zombie that targets a settler within 16 blocks changes nothing by itself: no scan looks for it. */
    private static void noScan(GameTestHelper helper) {
        Settlement settlement = board(helper);
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(FLOOR_WIDTH, 0, FLOOR_DEPTH));
        Settler settler = civilian(helper, settlement, new BlockPos(8, 1, 6));
        Zombie zombie = zombie(helper, new BlockPos(10, 1, 6), settler);

        helper.startSequence()
                .thenExecuteAfter(TWO_DECISIONS_TICKS, () -> {
                    helper.assertTrue(zombie.getTarget() == settler, "The zombie has the settler as target");
                    helper.assertFalse(settler.getFlight().active() || fleeing(settler), "No event, no flight: " + settler.statusText().getString());
                    picks(zombie, settler);
                })
                .thenExecuteAfter(2, () -> {
                    helper.assertTrue(settler.getFlight().active() && fleeing(settler), "The event starts the flight");
                    cleanUp(helper, forced, zombie, settler);
                })
                .thenSucceed();
    }

    // ---------------------------------------------------------------- sleep

    /** A settler asleep in its bed at night. */
    private static Settler sleeper(GameTestHelper helper, Settlement settlement) {
        bed(helper, BED);
        Settler settler = adventurer(helper, settlement, new BlockPos(6, 1, 6));
        SettlementData.get(helper.getLevel()).assignBed(settlement, helper.absolutePos(BED), settler.getUUID());
        return settler;
    }

    /** A zombie hits a sleeper: it wakes, flees, and stays up as long as the zombie goes for it. */
    private static void hurtInBed(GameTestHelper helper) {
        Settlement settlement = board(helper);
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(FLOOR_WIDTH, 0, FLOOR_DEPTH));
        Settler settler = sleeper(helper, settlement);
        Zombie zombie = zombie(helper, new BlockPos(7, 1, 7), settler);
        ServerLevel level = helper.getLevel();
        boolean[] hit = {false};
        boolean[] layDown = {false};
        helper.onEachTick(() -> layDown[0] |= hit[0] && settler.isSleeping());

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(settler.isSleeping(), "Goes to bed: " + settler.statusText().getString()))
                .thenExecuteAfter(20, () -> {
                    helper.assertTrue(settler.hurtServer(level, level.damageSources().mobAttack(zombie), ZOMBIE_HIT), "The hit goes through");
                    hit[0] = true;
                    helper.assertFalse(settler.isSleeping(), "Wakes up");
                    helper.assertTrue(settler.getFlight().active() && fleeing(settler), "Flees: " + settler.statusText().getString());
                })
                .thenExecuteAfter(RUN_TICKS, () -> {
                    helper.assertFalse(layDown[0], "Does not lie down while the zombie goes for it");
                    helper.assertTrue(settler.getFlight().active(), "Still fleeing");
                    cleanUp(helper, forced, zombie, settler);
                })
                .thenSucceed();
    }

    /** The zombie gives up at once; the settler lies down again only after the 10 seconds. */
    private static void liesDownAgain(GameTestHelper helper) {
        Settlement settlement = board(helper);
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(FLOOR_WIDTH, 0, FLOOR_DEPTH));
        Settler settler = sleeper(helper, settlement);
        Zombie zombie = zombie(helper, new BlockPos(7, 1, 7), settler);
        ServerLevel level = helper.getLevel();
        long[] hitAt = {-1L};
        long[] layDownAt = {-1L};
        helper.onEachTick(() -> {
            if (hitAt[0] >= 0L && layDownAt[0] < 0L && settler.isSleeping()) {
                layDownAt[0] = level.getGameTime();
            }
        });

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(settler.isSleeping(), "Goes to bed: " + settler.statusText().getString()))
                .thenExecuteAfter(20, () -> {
                    settler.hurtServer(level, level.damageSources().mobAttack(zombie), ZOMBIE_HIT);
                    zombie.setTarget(null);
                    hitAt[0] = level.getGameTime();
                    helper.assertFalse(settler.isSleeping(), "Wakes up");
                })
                .thenWaitUntil(() -> helper.assertTrue(layDownAt[0] >= 0L, "Lies down again: " + settler.statusText().getString() + ", day time " + DayClock.dayTime(level)))
                .thenExecute(() -> {
                    long calm = layDownAt[0] - hitAt[0];
                    helper.assertTrue(calm >= ThreatRules.CALM_TICKS, "Not before 10 seconds without a threat: " + calm + " ticks");
                    cleanUp(helper, forced, zombie, settler);
                })
                .thenSucceed();
    }

    /**
     * The zombie still goes for the settler but stands 30 blocks away: only a mob within 16 blocks keeps a settler out of bed, so
     * it lies down 10 seconds after the hit that woke it, though the flight from the far mob goes on.
     */
    private static void liesDownWithFarMob(GameTestHelper helper) {
        Settlement settlement = board(helper);
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(FAR_MOB_X + FLOOR_WIDTH, 0, FLOOR_DEPTH));
        Settler settler = sleeper(helper, settlement);
        Zombie zombie = zombie(helper, new BlockPos(7, 1, 7), settler);
        zombie.setNoGravity(true);
        ServerLevel level = helper.getLevel();
        long[] hitAt = {-1L};
        long[] layDownAt = {-1L};
        helper.onEachTick(() -> {
            if (hitAt[0] >= 0L && layDownAt[0] < 0L && settler.isSleeping()) {
                layDownAt[0] = level.getGameTime();
            }
        });

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(settler.isSleeping(), "Goes to bed: " + settler.statusText().getString()))
                .thenExecuteAfter(20, () -> {
                    settler.hurtServer(level, level.damageSources().mobAttack(zombie), ZOMBIE_HIT);
                    Vec3 far = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(FAR_MOB_X, 1, 4)));
                    zombie.teleportTo(far.x, far.y, far.z);
                    hitAt[0] = level.getGameTime();
                    helper.assertFalse(settler.isSleeping(), "Wakes up");
                    helper.assertTrue(zombie.distanceTo(settler) > ThreatRules.THREAT_RANGE_BLOCKS, "The zombie is beyond 16 blocks: " + zombie.distanceTo(settler));
                })
                .thenWaitUntil(() -> helper.assertTrue(layDownAt[0] >= 0L,
                        "Lies down again: " + settler.statusText().getString() + ", day time " + DayClock.dayTime(level)))
                .thenExecute(() -> {
                    long calm = layDownAt[0] - hitAt[0];
                    helper.assertTrue(calm >= ThreatRules.CALM_TICKS, "Not before 10 seconds without a threat: " + calm + " ticks");
                    helper.assertTrue(zombie.getTarget() == settler, "The zombie still goes for the settler");
                    cleanUp(helper, forced, zombie, settler);
                })
                .thenSucceed();
    }
}
