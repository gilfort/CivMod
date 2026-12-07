package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.GuardMode;
import com.gilfort.civmod.settlement.GuardPosts;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Patrol and Roam modes of the Guard Post (vault {@code Jobs/Guard.md}, spec #349, ticket #355): the rules of
 * the route (order, wrap-around, skipped points, random start), a patrol that walks its points in order and waits 10 to 20
 * seconds at each, a point that cannot be reached, a roaming Guard that goes from JobBlock to JobBlock, and the return to the
 * route after a fight. Also whether a Guard says that it stands at a stop (spec #415, ticket #417).
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class GuardRouteGameTests {

    private static final BlockPos POST = ServiceGameTests.JOB_BLOCK;
    private static final BlockPos DATA_POST = new BlockPos(0, 64, 0);
    /** The points of a patrol in the test room (floor blocks, numbered in this order). */
    private static final List<BlockPos> TRIANGLE = List.of(new BlockPos(4, 0, 7), new BlockPos(11, 0, 7), new BlockPos(8, 0, 3));
    /** The shortest and the longest wait at a stop, in ticks (10 and 20 seconds), with a little room for the tick of arrival. */
    private static final int MIN_WAIT_TICKS = 195;
    private static final int MAX_WAIT_TICKS = 405;
    /** The longest fatigue break: 45 seconds. */
    private static final int MAX_BREAK_TICKS = 45 * 20;
    /** How close to its guard point a Guard counts as arrived, in blocks (the reach of its walk: the wait starts there). */
    private static final double ARRIVED_BLOCKS = 0.6;
    /** How close to a JobBlock a roaming Guard counts as arrived (the reach of its walk). */
    private static final double ROAM_ARRIVED_BLOCKS = 2.5;
    /** This far beyond the distance at which it counts as arrived a Guard is surely still on its way, in blocks. */
    private static final double ON_THE_WAY_BLOCKS = 1.0;
    /** The share of its health with which a Guard is severely injured. */
    private static final float SEVERELY_HURT = 0.25F;
    /** Long enough for a retreating Guard to cross the test floor and settle at its post. */
    private static final int RETREAT_WATCH_TICKS = 400;

    private GuardRouteGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "guard_route_rules", GuardRouteGameTests::routeRules);
            register(helper, "guard_patrol_walks_pois_in_order", GuardRouteGameTests::patrolInOrder);
            register(helper, "guard_patrol_skips_invalid_poi", GuardRouteGameTests::patrolSkipsInvalid);
            register(helper, "guard_roam_picks_different_jobblocks", GuardRouteGameTests::roamPicksDifferent);
            register(helper, "guard_returns_to_route_after_chase", GuardRouteGameTests::returnsToRouteAfterChase);
            register(helper, "guard_at_stop_on_guard_point", GuardRouteGameTests::atStopOnGuardPoint);
            register(helper, "guard_at_stop_next_to_post", GuardRouteGameTests::atStopNextToPost);
            register(helper, "guard_at_stop_on_patrol", GuardRouteGameTests::atStopOnPatrol);
            register(helper, "guard_at_stop_on_roam", GuardRouteGameTests::atStopOnRoam);
            register(helper, "guard_at_stop_not_while_fighting", GuardRouteGameTests::notAtStopWhileFighting);
            register(helper, "guard_at_stop_not_while_retreating", GuardRouteGameTests::notAtStopWhileRetreating);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- setup

    /** A Guard on its route is on guard, or sits through a fatigue break that comes by chance. */
    private static boolean onDuty(JobStatus status) {
        return status == JobStatus.GUARDING || status == JobStatus.PAUSING;
    }

    /** A Guard Post at {@link #POST}, an armed Guard and the given mode. */
    private static ServiceGameTests.Scene scene(GameTestHelper helper, GuardMode mode) {
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        scene.performer().getInventory().setItem(Settler.BELT_START, new ItemStack(Items.STONE_SWORD));
        GuardPosts.setMode(SettlementData.get(helper.getLevel()), helper.absolutePos(POST), mode);
        return scene;
    }

    /** A roaming Guard in a settlement with two more JobBlocks to go to. */
    private static ServiceGameTests.Scene roamScene(GameTestHelper helper) {
        // The Center Block is a destination too. On the floor the Guard can walk to it; where a test settlement puts it by
        // itself, high above the post, the Guard gives it up on the way and may come back to the JobBlock it just left.
        TestSettlements.centerAt(helper.getLevel(), helper.absolutePos(new BlockPos(6, 1, 4)));
        ServiceGameTests.Scene scene = scene(helper, GuardMode.ROAM);
        TestSettlements.setBlock(helper, new BlockPos(12, 1, 1), ModBlocks.MINER_BLOCK.get());
        TestSettlements.setBlock(helper, new BlockPos(12, 1, 7), ModBlocks.LUMBERJACK_BLOCK.get());
        return scene;
    }

    /** A zombie that stands still, bare-handed and safe from the sun: something for a Guard to fight. */
    private static Zombie standingZombie(GameTestHelper helper, BlockPos at) {
        Zombie zombie = helper.spawn(EntityTypes.ZOMBIE, at);
        zombie.setNoAi(true);
        zombie.setPersistenceRequired();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            zombie.setItemSlot(slot, ItemStack.EMPTY);
        }
        zombie.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN));
        return zombie;
    }

    private static void setPoints(GameTestHelper helper, List<BlockPos> floor) {
        SettlementData data = SettlementData.get(helper.getLevel());
        for (BlockPos point : floor) {
            helper.assertTrue(GuardPosts.togglePoint(data, helper.absolutePos(POST), helper.absolutePos(point), true, Direction.NORTH) == GuardPosts.Toggle.ADDED,
                    "Point " + point + " is set");
        }
    }

    /** A Guard Post in bare settlement data (no world) with the given number of points. */
    private static SettlementData dataWithPoints(int count) {
        SettlementData data = new SettlementData();
        TestSettlements.place(data, DATA_POST, ModJobs.GUARD.get(), 1);
        for (int number = 0; number < count; number++) {
            GuardPosts.togglePoint(data, DATA_POST, point(number), true, Direction.NORTH);
        }
        return data;
    }

    private static BlockPos point(int number) {
        return DATA_POST.offset(2 + number, 0, 3);
    }

    /**
     * Follows a Guard's route from tick to tick: each stop it comes to, and the ticks at which it came and left. A stop counts as
     * reached when the Guard stands close to it, and as left when the Guard's current stop is another one.
     */
    private static final class Route {

        final List<BlockPos> stops = new ArrayList<>();
        final List<Long> arrivedAt = new ArrayList<>();
        final List<Long> leftAt = new ArrayList<>();
        /**
         * The indexes of the stops where a fatigue break sat the Guard down (a new Guard has no break-free span, so about 4 in 10
         * runs of 3000 ticks see one). The wait at such a stop lasts as long as the break does.
         */
        final Set<Integer> brokenStops = new HashSet<>();
        private final Settler guard;
        private final BlockPos post;
        private final boolean onPoint;
        private BlockPos current;

        /**
         * @param onPoint whether a stop is a guard point to stand on (a floor block), else a JobBlock to stand next to
         */
        Route(Settler guard, BlockPos post, boolean onPoint) {
            this.guard = guard;
            this.post = post;
            this.onPoint = onPoint;
        }

        Optional<BlockPos> stop() {
            return guard.getWork().guardStop(post);
        }

        void tick(long now) {
            Optional<BlockPos> stop = stop();
            if (current != null && guard.getWork().status(post) == JobStatus.PAUSING) {
                brokenStops.add(stops.size() - 1);
            }
            if (current != null && stop.filter(current::equals).isEmpty()) {
                leftAt.add(now);
                current = null;
            }
            if (current == null && stop.isPresent() && arrived(stop.get())) {
                current = stop.get();
                stops.add(current);
                arrivedAt.add(now);
            }
        }

        private boolean arrived(BlockPos stop) {
            if (onPoint) {
                return distanceOnFloor(stop) <= ARRIVED_BLOCKS && Math.abs(guard.getY() - stop.above().getY()) < 1.5;
            }
            return distanceOnFloor(stop) <= ROAM_ARRIVED_BLOCKS && Math.abs(guard.getY() - stop.getY()) <= 1.5;
        }

        /** The Guard's distance to the stop it goes to, ignoring the height; empty while it has none. */
        OptionalDouble gap() {
            return stop().map(stop -> OptionalDouble.of(distanceOnFloor(stop))).orElse(OptionalDouble.empty());
        }

        private double distanceOnFloor(BlockPos stop) {
            Vec3 centre = Vec3.atCenterOf(stop);
            return Math.hypot(guard.getX() - centre.x, guard.getZ() - centre.z);
        }
    }

    // ---------------------------------------------------------------- the rules

    /**
     * The rules of the route from literal cases: a patrol goes up by number and wraps from the last to the first, skips a point
     * that is out of reach, starts at a random point (several Guards may start at the same one) and starts anew when the point it
     * was at is gone; a roaming Guard picks any JobBlock but the one it is at.
     */
    private static void routeRules(GameTestHelper helper) {
        SettlementData data = dataWithPoints(3);
        RandomSource random = RandomSource.create(7L);
        long day = 4;
        helper.assertTrue(GuardPosts.patrolPoint(data, DATA_POST, Optional.of(point(0)), day, random).orElseThrow().pos().equals(point(1)), "1 goes to 2");
        helper.assertTrue(GuardPosts.patrolPoint(data, DATA_POST, Optional.of(point(1)), day, random).orElseThrow().pos().equals(point(2)), "2 goes to 3");
        helper.assertTrue(GuardPosts.patrolPoint(data, DATA_POST, Optional.of(point(2)), day, random).orElseThrow().pos().equals(point(0)), "3 wraps to 1");

        GuardPosts.recordReach(data, DATA_POST, point(1), day, true);
        helper.assertTrue(GuardPosts.patrolPoint(data, DATA_POST, Optional.of(point(0)), day, random).orElseThrow().pos().equals(point(2)),
                "A point out of reach is skipped: 1 goes to 3");
        helper.assertTrue(GuardPosts.patrolPoint(data, DATA_POST, Optional.of(point(1)), day, random).orElseThrow().pos().equals(point(2)),
                "From the point that went out of reach the patrol goes on with the next one");
        helper.assertTrue(GuardPosts.patrolPoint(data, DATA_POST, Optional.of(point(0)), day + 1, random).orElseThrow().pos().equals(point(1)),
                "The next day it is tried again");
        GuardPosts.recordReach(data, DATA_POST, point(0), day, true);
        GuardPosts.recordReach(data, DATA_POST, point(2), day, true);
        helper.assertTrue(GuardPosts.patrolPoint(data, DATA_POST, Optional.empty(), day, random).isEmpty(), "With every point out of reach there is no route");
        helper.assertTrue(GuardPosts.patrolPoint(data, DATA_POST, Optional.of(point(0)), day, random).isEmpty(), "Neither from a point");

        Set<BlockPos> starts = new HashSet<>();
        for (long fresh = 20; fresh < 80; fresh++) {
            starts.add(GuardPosts.patrolPoint(data, DATA_POST, Optional.empty(), fresh, random).orElseThrow().pos());
        }
        helper.assertTrue(starts.equals(Set.of(point(0), point(1), point(2))), "A patrol starts at any point: " + starts);
        helper.assertTrue(GuardPosts.patrolPoint(data, DATA_POST, Optional.of(point(0).east(40)), 30, random).isPresent(),
                "A point that is gone from the list gives a new random start");

        SettlementData single = dataWithPoints(1);
        helper.assertTrue(GuardPosts.patrolPoint(single, DATA_POST, Optional.empty(), 1, random).orElseThrow().pos().equals(point(0)), "The first Guard starts at the only point");
        helper.assertTrue(GuardPosts.patrolPoint(single, DATA_POST, Optional.empty(), 1, random).orElseThrow().pos().equals(point(0)), "The second starts at the same point");
        helper.assertTrue(GuardPosts.patrolPoint(single, DATA_POST, Optional.of(point(0)), 1, random).orElseThrow().pos().equals(point(0)), "With one point it stays there");

        List<BlockPos> blocks = List.of(point(5), point(6), point(7), point(8));
        Set<BlockPos> picked = new HashSet<>();
        for (int roll = 0; roll < 200; roll++) {
            BlockPos next = GuardPosts.roamStop(blocks, Optional.of(point(6)), pos -> !pos.equals(point(8)), random).orElseThrow();
            helper.assertFalse(next.equals(point(6)) || next.equals(point(8)), "Never the JobBlock it is at, never a refused one: " + next);
            picked.add(next);
        }
        helper.assertTrue(picked.equals(Set.of(point(5), point(7))), "Every other JobBlock comes up: " + picked);
        helper.assertTrue(GuardPosts.roamStop(List.of(point(5)), Optional.of(point(5)), pos -> true, random).isEmpty(), "Nowhere else to go");
        helper.assertTrue(GuardPosts.roamStop(blocks, Optional.empty(), pos -> true, random).isPresent(), "From nowhere any JobBlock will do");
        helper.succeed();
    }

    // ---------------------------------------------------------------- patrol

    /** A patrol visits its points one after the other in the order of their numbers, wraps from the last to the first and waits 10 to 20 seconds at each. */
    private static void patrolInOrder(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper, GuardMode.PATROL);
        ServerLevel level = helper.getLevel();
        setPoints(helper, TRIANGLE);
        Settler guard = scene.performer();
        BlockPos post = helper.absolutePos(POST);
        List<BlockPos> floor = TRIANGLE.stream().map(helper::absolutePos).toList();
        Route route = new Route(guard, post, true);
        helper.onEachTick(() -> {
            route.tick(level.getGameTime());
            // Four stops with three waits between them: the start, the next two and the first again after the wrap.
            if (route.stops.size() == 4 && route.leftAt.size() == 3) {
                for (int index = 1; index < route.stops.size(); index++) {
                    int before = floor.indexOf(route.stops.get(index - 1));
                    helper.assertTrue(before >= 0 && floor.get((before + 1) % floor.size()).equals(route.stops.get(index)),
                            "Stop " + index + " follows point " + before + " in order: " + route.stops);
                }
                for (int index = 0; index < 3; index++) {
                    long waited = route.leftAt.get(index) - route.arrivedAt.get(index);
                    long longest = route.brokenStops.contains(index) ? MAX_WAIT_TICKS + MAX_BREAK_TICKS : MAX_WAIT_TICKS;
                    helper.assertTrue(waited >= MIN_WAIT_TICKS && waited <= longest, "Waited " + waited + " ticks at stop " + index + ": arrived " + route.arrivedAt + ", left " + route.leftAt);
                }
                helper.assertTrue(route.stops.get(3).equals(route.stops.get(0)), "After three stops the route wraps to where it started");
                helper.assertTrue(onDuty(guard.getWork().status(post)), "Guarding: " + guard.getWork().status(post));
                ServiceGameTests.cleanUp(level, scene);
                helper.succeed();
            }
        });
    }

    /** A point the Guard cannot reach is skipped: the patrol goes on with the others and the point gets its red mark. */
    private static void patrolSkipsInvalid(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper, GuardMode.PATROL);
        ServerLevel level = helper.getLevel();
        BlockPos centre = new BlockPos(8, 1, 4);
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                for (int y = 0; y <= 2; y++) {
                    if (x != 0 || z != 0) {
                        helper.setBlock(centre.offset(x, y, z), Blocks.STONE);
                    }
                }
            }
        }
        helper.setBlock(centre.above(3), Blocks.STONE);
        BlockPos walled = centre.below();
        BlockPos first = new BlockPos(4, 0, 7);
        BlockPos last = new BlockPos(12, 0, 7);
        setPoints(helper, List.of(first, walled, last));
        Settler guard = scene.performer();
        BlockPos post = helper.absolutePos(POST);
        BlockPos walledAbsolute = helper.absolutePos(walled);
        Route route = new Route(guard, post, true);
        helper.onEachTick(() -> {
            route.tick(level.getGameTime());
            helper.assertFalse(route.stop().filter(walledAbsolute::equals).isPresent() && route.stops.contains(walledAbsolute), "The walled-in point is never a stop");
            if (route.stops.size() >= 4) {
                Set<BlockPos> seen = new HashSet<>(route.stops);
                helper.assertTrue(seen.equals(Set.of(helper.absolutePos(first), helper.absolutePos(last))), "Only the two reachable points are visited: " + route.stops);
                for (int index = 1; index < route.stops.size(); index++) {
                    helper.assertFalse(route.stops.get(index).equals(route.stops.get(index - 1)), "The patrol goes back and forth between the two");
                }
                SettlementBlock block = SettlementData.get(level).settlementAt(post).flatMap(settlement -> settlement.block(post)).orElseThrow();
                helper.assertTrue(block.guard().unreachable(walledAbsolute), "The walled-in point is marked out of reach");
                ServiceGameTests.cleanUp(level, scene);
                helper.succeed();
            }
        });
    }

    // ---------------------------------------------------------------- roam

    /** A roaming Guard walks from JobBlock to JobBlock, never twice to the same in a row, each destination a JobBlock of its settlement. */
    private static void roamPicksDifferent(GameTestHelper helper) {
        ServiceGameTests.Scene scene = roamScene(helper);
        ServerLevel level = helper.getLevel();
        Settler guard = scene.performer();
        BlockPos post = helper.absolutePos(POST);
        Set<BlockPos> jobBlocks = new HashSet<>();
        scene.settlement().blocks().forEach(block -> jobBlocks.add(block.pos()));
        Route route = new Route(guard, post, false);
        helper.onEachTick(() -> {
            Optional<BlockPos> stop = route.stop();
            helper.assertTrue(stop.isEmpty() || jobBlocks.contains(stop.get()), "Every destination is a JobBlock of the settlement: " + stop);
            route.tick(level.getGameTime());
            if (route.stops.size() >= 4) {
                for (int index = 1; index < route.stops.size(); index++) {
                    helper.assertFalse(route.stops.get(index).equals(route.stops.get(index - 1)), "Never the same JobBlock twice in a row: " + route.stops);
                }
                // Never the same one twice in a row means two at least; the spread over all of them is the rule test.
                helper.assertTrue(new HashSet<>(route.stops).size() >= 2, "It came to different JobBlocks: " + route.stops);
                helper.assertTrue(onDuty(guard.getWork().status(post)), "Guarding: " + guard.getWork().status(post));
                ServiceGameTests.cleanUp(level, scene);
                helper.succeed();
            }
        });
    }

    // ---------------------------------------------------------------- standing at a stop

    /** In Guard mode: no while it walks to its guard point, yes once it stands on it. */
    private static void atStopOnGuardPoint(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper, GuardMode.GUARD);
        BlockPos point = new BlockPos(11, 0, 7);
        setPoints(helper, List.of(point));
        Settler guard = scene.performer();
        expectYesAtStopsOnly(helper, scene, () -> OptionalDouble.of(ServiceGameTests.horizontalDistance(helper, guard, point.above())), ARRIVED_BLOCKS, 1);
    }

    /** In Guard mode without a guard point: no while it walks to its Guard Post, yes once it stands next to it. */
    private static void atStopNextToPost(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper, GuardMode.GUARD);
        Settler guard = scene.performer();
        Vec3 far = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(12, 1, 7)));
        guard.snapTo(far.x, far.y, far.z, 0.0F, 0.0F);
        expectYesAtStopsOnly(helper, scene, () -> OptionalDouble.of(ServiceGameTests.horizontalDistance(helper, guard, POST)), ROAM_ARRIVED_BLOCKS, 1);
    }

    /** In Patrol mode: yes while it waits at a point, no while it walks between the points. */
    private static void atStopOnPatrol(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper, GuardMode.PATROL);
        setPoints(helper, TRIANGLE);
        Route route = new Route(scene.performer(), helper.absolutePos(POST), true);
        expectYesAtStopsOnly(helper, scene, route::gap, ARRIVED_BLOCKS, 2);
    }

    /** In Roam mode: yes while it waits next to a JobBlock, no while it walks to the next one. */
    private static void atStopOnRoam(GameTestHelper helper) {
        ServiceGameTests.Scene scene = roamScene(helper);
        Route route = new Route(scene.performer(), helper.absolutePos(POST), false);
        expectYesAtStopsOnly(helper, scene, route::gap, ROAM_ARRIVED_BLOCKS, 2);
    }

    /** No while it fights, even right next to its Guard Post; yes again afterwards. */
    private static void notAtStopWhileFighting(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper, GuardMode.GUARD);
        Settler guard = scene.performer();
        BlockPos post = helper.absolutePos(POST);
        Zombie[] zombie = new Zombie[1];
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(guard.getWork().standsAtGuardStop(), "Stands next to its Guard Post"))
                .thenExecute(() -> zombie[0] = standingZombie(helper, new BlockPos(3, 1, 2)))
                .thenWaitUntil(() -> helper.assertTrue(guard.getWork().status(post) == JobStatus.FIGHTING, "Fights: " + guard.getWork().status(post)))
                .thenExecute(() -> {
                    helper.assertTrue(ServiceGameTests.horizontalDistance(helper, guard, POST) <= ROAM_ARRIVED_BLOCKS, "Still next to its Guard Post");
                    helper.assertFalse(guard.getWork().standsAtGuardStop(), "Not at a stop while it fights");
                })
                .thenWaitUntil(() -> helper.assertTrue(!zombie[0].isAlive() && guard.getWork().standsAtGuardStop(), "Stands there again after the fight"))
                .thenExecute(() -> ServiceGameTests.cleanUp(helper.getLevel(), scene))
                .thenSucceed();
    }

    /** No while it walks back to its post and while it recovers next to it; yes again once it is healthy. */
    private static void notAtStopWhileRetreating(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper, GuardMode.GUARD);
        Settler guard = scene.performer();
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(guard.getWork().standsAtGuardStop(), "Stands next to its Guard Post"))
                .thenExecute(() -> {
                    Vec3 far = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(12, 1, 7)));
                    guard.snapTo(far.x, far.y, far.z, 0.0F, 0.0F);
                    // Severely injured: nothing heals it by time, so it stays withdrawn.
                    guard.setHealth(guard.getMaxHealth() * SEVERELY_HURT);
                })
                .thenExecuteFor(RETREAT_WATCH_TICKS, () -> helper.assertFalse(guard.getWork().standsAtGuardStop(), "Not at a stop while withdrawn"))
                .thenExecute(() -> {
                    helper.assertTrue(ServiceGameTests.horizontalDistance(helper, guard, POST) <= ROAM_ARRIVED_BLOCKS, "Back next to its Guard Post");
                    helper.assertTrue(guard.getWork().guardRetreat().statusText().isPresent(), "Recovering there");
                    guard.setHealth(guard.getMaxHealth());
                })
                .thenWaitUntil(() -> helper.assertTrue(guard.getWork().standsAtGuardStop(), "Stands there again once healthy"))
                .thenExecute(() -> ServiceGameTests.cleanUp(helper.getLevel(), scene))
                .thenSucceed();
    }

    /**
     * Follows a Guard until it has walked to a stop and said yes there, as often as asked; on every tick of the way it must say no.
     *
     * @param gap     the Guard's distance to the stop it goes to, empty while it has none
     * @param arrived the distance at which it has come to the stop
     * @param visits  how many stops it has to walk to
     */
    private static void expectYesAtStopsOnly(GameTestHelper helper, ServiceGameTests.Scene scene, Supplier<OptionalDouble> gap, double arrived, int visits) {
        Settler guard = scene.performer();
        boolean[] walked = new boolean[1];
        int[] visited = new int[1];
        helper.onEachTick(() -> {
            OptionalDouble distance = gap.get();
            if (distance.isEmpty()) {
                return;
            }
            if (distance.getAsDouble() > arrived + ON_THE_WAY_BLOCKS) {
                helper.assertFalse(guard.getWork().standsAtGuardStop(), "On the way, " + distance.getAsDouble() + " blocks from its stop");
                walked[0] = true;
            } else if (walked[0] && distance.getAsDouble() <= arrived && guard.getWork().standsAtGuardStop()) {
                walked[0] = false;
                visited[0]++;
            }
            if (visited[0] == visits) {
                ServiceGameTests.cleanUp(helper.getLevel(), scene);
                helper.succeed();
            }
        });
    }

    // ---------------------------------------------------------------- the fight in the way

    /** A patrolling Guard that fights a zombie goes back to its route afterwards and keeps walking its points in order. */
    private static void returnsToRouteAfterChase(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper, GuardMode.PATROL);
        ServerLevel level = helper.getLevel();
        setPoints(helper, TRIANGLE);
        Settler guard = scene.performer();
        BlockPos post = helper.absolutePos(POST);
        List<BlockPos> floor = TRIANGLE.stream().map(helper::absolutePos).toList();
        Zombie zombie = standingZombie(helper, new BlockPos(6, 1, 5));
        boolean[] fought = new boolean[1];
        Route route = new Route(guard, post, true);
        // The index of the first stop after the fight, -1 while the fight is not over.
        int[] firstAfter = {-1};
        helper.onEachTick(() -> {
            fought[0] |= guard.getWork().status(post) == JobStatus.FIGHTING;
            route.tick(level.getGameTime());
            if (fought[0] && !zombie.isAlive() && firstAfter[0] < 0) {
                firstAfter[0] = route.stops.size();
            }
            if (firstAfter[0] >= 0 && route.stops.size() >= firstAfter[0] + 3) {
                helper.assertTrue(guard.getWork().appliedGuardMode(post).orElseThrow() == GuardMode.PATROL, "Still on patrol");
                // The first stop after the fight may be the one it was walking to; from there on the points follow in order.
                for (int index = firstAfter[0] + 1; index < route.stops.size(); index++) {
                    int number = floor.indexOf(route.stops.get(index - 1));
                    helper.assertTrue(number >= 0 && floor.get((number + 1) % floor.size()).equals(route.stops.get(index)),
                            "Back on the route and in order: " + route.stops);
                }
                ServiceGameTests.cleanUp(level, scene);
                helper.succeed();
            }
        });
    }
}
