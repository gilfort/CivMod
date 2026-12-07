package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.entertainment.Entertainment;
import com.gilfort.civmod.guard.GuardEffectRules.ControlRules;
import com.gilfort.civmod.guard.GuardTrades;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Control trades of the Guards (vault {@code Systems/Needs.md}, "Guards"; spec #415, ticket #420): a Guard at a
 * stop takes Entertainment from a settler in sight and gives it Control, within its daily budget and its limit per settler.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ControlTradeGameTests {

    /** More searches than any budget of these tests. */
    private static final int MANY_SEARCHES = 10;
    /** The search interval of the rules file: one in-game hour. */
    private static final long INTERVAL_TICKS = 1000L;

    private ControlTradeGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "control_trade_at_stop", ControlTradeGameTests::atStop);
            TestFunctions.register(helper, "control_trade_eligibility", ControlTradeGameTests::eligibility);
            TestFunctions.register(helper, "control_trade_budget", ControlTradeGameTests::budget);
            TestFunctions.register(helper, "control_trade_skilled", ControlTradeGameTests::skilled);
            TestFunctions.register(helper, "control_trade_three_guards", ControlTradeGameTests::threeGuards);
            TestFunctions.register(helper, "control_trade_not_while_busy", ControlTradeGameTests::notWhileBusy);
            TestFunctions.register(helper, "control_trade_catch_up", ControlTradeGameTests::catchUp);
            TestFunctions.register(helper, "control_trade_saved", ControlTradeGameTests::saved);
            TestFunctions.register(helper, "control_trade_every_hour", ControlTradeGameTests::everyHour);
            TestFunctions.register(helper, "control_trade_rules", ControlTradeGameTests::rules);
        });
    }

    // ---------------------------------------------------------------- setup

    /** An armed Guard at its Guard Post, in Guard mode and without a guard point. */
    private static ServiceGameTests.Scene guardScene(GameTestHelper helper) {
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        arm(scene.performer());
        return scene;
    }

    private static void arm(Settler guard) {
        guard.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.STONE_SWORD));
    }

    /** One more armed Guard of the settlement, at a Guard Post of its own. */
    private static Settler secondGuard(GameTestHelper helper, ServiceGameTests.Scene scene, BlockPos post) {
        TestSettlements.setBlock(helper, post, ModBlocks.GUARD_POST.get());
        Vec3 beside = Vec3.atBottomCenterOf(helper.absolutePos(post.offset(0, 0, 1)));
        Settler guard = ServiceGameTests.settler(helper, scene.settlement(), beside, "Guard " + post.getX() + " " + post.getZ(), true);
        helper.assertTrue(SettlementWorld.assign(helper.getLevel(), helper.absolutePos(post), guard, ModJobs.GUARD.get())
                == JobAssignments.AssignResult.OK, "Guard assigned");
        arm(guard);
        return guard;
    }

    /** Waits until the Guard stands at its stop, then freezes it there: a frozen Guard searches only when the test asks. */
    private static void onceStanding(GameTestHelper helper, Settler guard, Runnable test) {
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(guard.getWork().standsAtGuardStop(), "Stands next to its Guard Post"))
                .thenExecute(() -> {
                    guard.setNoAi(true);
                    test.run();
                })
                .thenSucceed();
    }

    /** A frozen settler of the settlement with Entertainment, at an offset from the Guard. */
    private static Settler neighbour(GameTestHelper helper, ServiceGameTests.Scene scene, double dx, double dz, double entertainment) {
        Vec3 at = scene.performer().position().add(dx, 0.0, dz);
        Settler settler = ServiceGameTests.settler(helper, scene.settlement(), at, "Neighbour " + dx + " " + dz, true);
        settler.setNoAi(true);
        settler.getWork().setEntertainment(Entertainment.of(entertainment));
        return settler;
    }

    private static void search(GameTestHelper helper, Settler guard) {
        guard.getWork().controlTrades().searchNow(helper.getLevel());
    }

    private static void searchOften(GameTestHelper helper, Settler guard) {
        for (int i = 0; i < MANY_SEARCHES; i++) {
            search(helper, guard);
        }
    }

    private static void assertValues(GameTestHelper helper, Settler settler, double entertainment, int control, String message) {
        double value = ServiceGameTests.entertainment(settler);
        int points = settler.getWork().control().pointsOn(DayClock.day(helper.getLevel()));
        helper.assertTrue(ServiceGameTests.near(value, entertainment) && points == control,
                message + ": expected Entertainment " + entertainment + " and Control " + control + ", got " + value + " and " + points);
    }

    private static void discard(Settler... settlers) {
        for (Settler settler : settlers) {
            settler.discard();
        }
    }

    // ---------------------------------------------------------------- tests

    /** The budget and the reach by skill level, the staggered hour and the day change of the trade log. */
    private static void rules(GameTestHelper helper) {
        ControlRules rules = ControlRules.FALLBACK;
        Map.of(1, 3, 9, 3, 10, 4, 20, 5, 70, 10, 100, 13).forEach((skill, trades) ->
                helper.assertTrue(rules.tradesPerDay(skill) == trades, "Skill " + skill + " has " + trades + ": " + rules.tradesPerDay(skill)));
        Map.of(1, 5.1, 20, 7.0, 100, 15.0).forEach((skill, blocks) ->
                helper.assertTrue(ServiceGameTests.near(rules.reach(skill), blocks), "Skill " + skill + " reaches " + blocks + ": " + rules.reach(skill)));
        helper.assertTrue(rules.searchDue(2000, 0) && !rules.searchDue(2001, 0) && !rules.searchDue(2000, 7) && rules.searchDue(1993, 7),
                "Once in 1000 ticks, moved by the entity id");

        UUID first = new UUID(0L, 1L);
        UUID second = new UUID(0L, 2L);
        GuardTrades trades = GuardTrades.NONE.add(first, 4L).add(first, 4L).add(second, 4L);
        helper.assertTrue(trades.usedOn(4L) == 3 && trades.withOn(first, 4L) == 2 && trades.withOn(second, 4L) == 1, "Counted per settler: " + trades);
        helper.assertTrue(trades.usedOn(5L) == 0 && trades.withOn(first, 5L) == 0, "Nothing used on the next day: " + trades);
        helper.assertTrue(trades.add(second, 5L).equals(GuardTrades.NONE.add(second, 5L)), "A new day starts a new log");
        helper.succeed();
    }

    /** A trade takes 0.5 Entertainment and gives 1 Control; the points gained today stay as they were. */
    private static void atStop(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guardScene(helper);
        Settler guard = scene.performer();
        onceStanding(helper, guard, () -> {
            Settler settler = neighbour(helper, scene, 2.0, 0.0, 9.0);
            long today = DayClock.day(helper.getLevel());
            settler.getWork().setEntertainment(settler.getWork().entertainment().add(1.0, today));
            search(helper, guard);
            assertValues(helper, settler, 9.5, 1, "One trade");
            helper.assertTrue(ServiceGameTests.near(settler.getWork().entertainment().pointsOn(today), 1.0),
                    "The points of today stay: " + settler.getWork().entertainment());
            discard(settler, guard);
        });
    }

    /**
     * Only the one eligible settler is traded with, although all others stand nearer, and only twice. A skill 1 Guard reaches 5.1
     * blocks.
     */
    private static void eligibility(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guardScene(helper);
        Settler guard = scene.performer();
        Settler otherGuard = secondGuard(helper, scene, new BlockPos(12, 1, 7));
        onceStanding(helper, guard, () -> {
            ServerLevel level = helper.getLevel();
            Settler poor = neighbour(helper, scene, 1.0, 0.0, 0.4);
            Settler visitor = neighbour(helper, scene, 1.4, 0.0, 10.0);
            visitor.becomeVisitor(scene.settlement().id());
            otherGuard.setNoAi(true);
            otherGuard.snapTo(guard.getX() + 1.8, guard.getY(), guard.getZ(), 0.0F, 0.0F);
            otherGuard.getWork().setEntertainment(Entertainment.of(10.0));
            Settler stranger = ServiceGameTests.settler(helper, scene.settlement(), guard.position().add(2.2, 0.0, 0.0), "Stranger", false);
            stranger.setNoAi(true);
            stranger.getWork().setEntertainment(Entertainment.of(10.0));
            Settler sleeper = neighbour(helper, scene, 2.6, 0.0, 10.0);
            // No bed needed to count as asleep.
            sleeper.setSleepingPos(sleeper.blockPosition());
            Settler gone = neighbour(helper, scene, 3.0, 0.0, 10.0);
            gone.setInvisible(true);
            BlockPos feet = guard.blockPosition();
            for (BlockPos wall : BlockPos.betweenClosed(feet.offset(-1, 0, 2), feet.offset(1, 2, 2))) {
                level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
            }
            Settler walled = neighbour(helper, scene, 0.0, 3.4, 10.0);
            Settler eligible = neighbour(helper, scene, 5.0, 0.0, 10.0);
            Settler tooFar = neighbour(helper, scene, 5.5, 0.0, 10.0);

            searchOften(helper, guard);

            assertValues(helper, poor, 0.4, 0, "Under 0.5 Entertainment");
            assertValues(helper, visitor, 10.0, 0, "A visitor");
            assertValues(helper, otherGuard, 10.0, 0, "Of the Guard class");
            assertValues(helper, stranger, 10.0, 0, "Not of the settlement");
            assertValues(helper, sleeper, 10.0, 0, "Asleep");
            assertValues(helper, gone, 10.0, 0, "Away");
            assertValues(helper, walled, 10.0, 0, "Behind a wall");
            assertValues(helper, tooFar, 10.0, 0, "Out of reach");
            assertValues(helper, eligible, 9.0, 2, "Two trades a day with one settler, not a third");
            discard(poor, visitor, otherGuard, stranger, sleeper, gone, walled, eligible, tooFar, guard);
        });
    }

    /** A skill 1 Guard has 3 trades: two with the nearest, one with the next, then none. */
    private static void budget(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guardScene(helper);
        Settler guard = scene.performer();
        onceStanding(helper, guard, () -> {
            Settler far = neighbour(helper, scene, 3.0, 0.0, 10.0);
            Settler near = neighbour(helper, scene, 1.5, 0.0, 10.0);
            search(helper, guard);
            search(helper, guard);
            assertValues(helper, near, 9.0, 2, "The nearest first");
            assertValues(helper, far, 10.0, 0, "Not yet");
            searchOften(helper, guard);
            assertValues(helper, near, 9.0, 2, "No third trade with it");
            assertValues(helper, far, 9.5, 1, "The third trade of the day, and no fourth");
            discard(near, far, guard);
        });
    }

    /** At skill 20 a Guard has 5 trades a day and reaches 7 blocks. */
    private static void skilled(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guardScene(helper);
        Settler guard = scene.performer();
        guard.getSkills().set(ModJobs.GUARD.get(), new SettlerSkills.Skill(20, 0));
        onceStanding(helper, guard, () -> {
            Settler first = neighbour(helper, scene, 1.5, 0.0, 10.0);
            Settler second = neighbour(helper, scene, 3.0, 0.0, 10.0);
            Settler third = neighbour(helper, scene, 6.5, 0.0, 10.0);
            searchOften(helper, guard);
            assertValues(helper, first, 9.0, 2, "Two with the nearest");
            assertValues(helper, second, 9.0, 2, "Two with the next");
            assertValues(helper, third, 9.5, 1, "The fifth trade reaches 6.5 blocks, and there is no sixth");
            discard(first, second, third, guard);
        });
    }

    /** A settler has no limit of its own: three Guards take it from 10 to 7 Entertainment, below the tier 3 threshold of 8. */
    private static void threeGuards(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guardScene(helper);
        List<Settler> guards = new ArrayList<>(List.of(scene.performer()));
        guards.add(secondGuard(helper, scene, new BlockPos(7, 1, 1)));
        guards.add(secondGuard(helper, scene, new BlockPos(12, 1, 7)));
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(guards.stream().allMatch(guard -> guard.getWork().standsAtGuardStop()),
                        "All three stand at their posts"))
                .thenExecute(() -> {
                    guards.forEach(guard -> guard.setNoAi(true));
                    Settler settler = neighbour(helper, scene, 1.5, 0.0, 10.0);
                    helper.assertTrue(entertainmentMet(helper, settler, 3), "10 Entertainment meets tier 3");
                    for (Settler guard : guards) {
                        settler.snapTo(guard.getX() + 1.0, guard.getY(), guard.getZ(), 0.0F, 0.0F);
                        searchOften(helper, guard);
                    }
                    assertValues(helper, settler, 7.0, 6, "Two trades from each Guard");
                    helper.assertFalse(entertainmentMet(helper, settler, 3), "7 Entertainment is below the tier 3 threshold");
                    settler.discard();
                    guards.forEach(Settler::discard);
                })
                .thenSucceed();
    }

    private static boolean entertainmentMet(GameTestHelper helper, Settler settler, int tier) {
        return settler.getWork().needsReport(helper.getLevel()).rows(tier).stream()
                .filter(row -> row.name().getContents() instanceof TranslatableContents name && name.getKey().equals("civmod.need.entertainment"))
                .findFirst().orElseThrow().met();
    }

    /** No trade while the Guard walks, fights or is withdrawn, each time with a settler right next to it. */
    private static void notWhileBusy(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guardScene(helper);
        Settler guard = scene.performer();
        BlockPos post = helper.absolutePos(ServiceGameTests.JOB_BLOCK);
        Settler[] settler = new Settler[1];
        Zombie[] zombie = new Zombie[1];
        Vec3 far = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(12, 1, 7)));
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(guard.getWork().standsAtGuardStop(), "Stands next to its Guard Post"))
                .thenExecute(() -> {
                    guard.snapTo(far.x, far.y, far.z, 0.0F, 0.0F);
                    settler[0] = neighbour(helper, scene, -1.5, 0.0, 10.0);
                    searchOften(helper, guard);
                    assertValues(helper, settler[0], 10.0, 0, "On the way to its post");
                    // The settler waits far from the post, so no search of the Guard's own reaches it there.
                    zombie[0] = GuardRouteGameTests.standingZombie(helper, new BlockPos(3, 1, 2));
                })
                .thenWaitUntil(() -> helper.assertTrue(guard.getWork().status(post) == JobStatus.FIGHTING, "Fights: " + guard.getWork().status(post)))
                .thenExecute(() -> {
                    assertTradesNothing(helper, guard, settler[0], "While it fights");
                    zombie[0].discard();
                    // Severely injured: it stays withdrawn.
                    guard.setHealth(guard.getMaxHealth() * 0.25F);
                })
                .thenWaitUntil(() -> helper.assertTrue(guard.getWork().guardRetreat().statusText().isPresent(), "Withdraws"))
                .thenExecute(() -> {
                    assertTradesNothing(helper, guard, settler[0], "While it is withdrawn");
                    discard(settler[0], guard);
                })
                .thenSucceed();
    }

    /** Puts the settler next to the Guard for these searches, then back. */
    private static void assertTradesNothing(GameTestHelper helper, Settler guard, Settler settler, String when) {
        Vec3 back = settler.position();
        settler.snapTo(guard.getX() + 1.0, guard.getY(), guard.getZ(), 0.0F, 0.0F);
        searchOften(helper, guard);
        assertValues(helper, settler, 10.0, 0, when);
        settler.snapTo(back.x, back.y, back.z, 0.0F, 0.0F);
    }

    /** Missed time gives no trades, and a Guard that still waits for its catch-up makes none. */
    private static void catchUp(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guardScene(helper);
        Settler guard = scene.performer();
        onceStanding(helper, guard, () -> {
            ServerLevel level = helper.getLevel();
            Settler settler = neighbour(helper, scene, 1.5, 0.0, 10.0);
            long from = DayClock.day(level) * DayClock.DAY_TICKS;
            guard.getWork().setCatchUp(from, from + 3 * DayClock.DAY_TICKS);
            searchOften(helper, guard);
            assertValues(helper, settler, 10.0, 0, "Before its catch-up");
            CatchUp.runNow(level, List.of(guard));
            assertValues(helper, settler, 10.0, 0, "Three missed days give nothing");
            discard(settler, guard);
        });
    }

    /** The trades a Guard used today and the settlers it traded with are saved with it. */
    private static void saved(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guardScene(helper);
        Settler guard = scene.performer();
        ServerLevel level = helper.getLevel();
        Settler[] settlers = new Settler[3];
        CompoundTag[] tag = new CompoundTag[1];
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(guard.getWork().standsAtGuardStop(), "Stands next to its Guard Post"))
                .thenExecute(() -> {
                    guard.setNoAi(true);
                    settlers[0] = neighbour(helper, scene, 1.5, 0.0, 10.0);
                    search(helper, guard);
                    search(helper, guard);
                    TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
                    guard.saveWithoutId(output);
                    tag[0] = output.buildResult();
                    guard.discard();
                })
                .thenIdle(2)
                .thenExecute(() -> {
                    Settler loaded = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
                    loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag[0]));
                    loaded.setNoAi(false);
                    level.addFreshEntity(loaded);
                    settlers[1] = loaded;
                })
                .thenWaitUntil(() -> helper.assertTrue(settlers[1].getWork().standsAtGuardStop(), "Stands at its post again"))
                .thenExecute(() -> {
                    Settler loaded = settlers[1];
                    loaded.setNoAi(true);
                    settlers[0].snapTo(loaded.getX() + 1.0, loaded.getY(), loaded.getZ(), 0.0F, 0.0F);
                    searchOften(helper, loaded);
                    assertValues(helper, settlers[0], 9.0, 2, "Both trades with it are still used");
                    settlers[2] = neighbour(helper, new ServiceGameTests.Scene(scene.settlement(), loaded, scene.job(), scene.forced()), 2.0, 0.0, 10.0);
                    searchOften(helper, loaded);
                    assertValues(helper, settlers[2], 9.5, 1, "One trade of the day was left");
                    discard(settlers);
                })
                .thenSucceed();
    }

    /** Left alone, a Guard at its post searches once in every in-game hour. */
    private static void everyHour(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guardScene(helper);
        Settler guard = scene.performer();
        ServerLevel level = helper.getLevel();
        Settler[] settler = new Settler[1];
        List<Long> trades = new ArrayList<>();
        double[] value = {10.0};
        helper.onEachTick(() -> {
            if (settler[0] == null) {
                if (guard.getWork().standsAtGuardStop()) {
                    settler[0] = neighbour(helper, scene, 1.5, 0.0, value[0]);
                }
                return;
            }
            double now = ServiceGameTests.entertainment(settler[0]);
            if (now < value[0]) {
                helper.assertTrue(ServiceGameTests.near(value[0] - now, 0.5), "One trade at a time: " + value[0] + " to " + now);
                value[0] = now;
                trades.add(level.getGameTime());
            }
            if (trades.size() == 2) {
                // Whole hours: a Guard that eats in the tick of its search misses that one.
                long between = trades.get(1) - trades.get(0);
                helper.assertTrue(between % INTERVAL_TICKS == 0, "Searches lie whole hours apart: " + between);
                discard(settler[0], guard);
                helper.succeed();
            }
        });
    }
}
