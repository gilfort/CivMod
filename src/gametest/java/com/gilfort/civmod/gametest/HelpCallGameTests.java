package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.HelpCall;
import com.gilfort.civmod.npc.MobTargetsSettlerEvent;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.ThreatRules;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the help call (vault {@code Systems/Health.md}, spec #357, ticket #363): a threatened civilian calls every Guard
 * within 32 blocks and no other, the Guards leave what they do, fight and return afterwards; a Guard that recovers follows the
 * call and withdraws again below 50 %; a Guard below 30 % stays at its post.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class HelpCallGameTests {

    /** Length of the stone floor, so that a call can reach farther than the 16 blocks a Guard sees. */
    private static final int FLOOR_LENGTH = 50;
    private static final int FLOOR_DEPTH = 9;
    private static final BlockPos SECOND_POST = new BlockPos(1, 1, 7);
    /** Where the civilian stands: 31 blocks from the first Guard, 33 from the second. */
    private static final BlockPos CIVILIAN = new BlockPos(40, 1, 4);
    private static final BlockPos NEAR_GUARD = new BlockPos(9, 1, 4);
    private static final BlockPos FAR_GUARD = new BlockPos(7, 1, 4);
    /** A civilian beyond the 16 blocks a Guard at its post sees, with its zombie behind it. */
    private static final BlockPos DISTANT_CIVILIAN = new BlockPos(28, 1, 4);
    private static final BlockPos DISTANT_ZOMBIE = new BlockPos(30, 1, 4);
    /** A Guard that has gone this far toward the call has left its post, in blocks. */
    private static final double LEFT_POST_BLOCKS = 12.0;
    /** A Guard that stays within this many blocks of where it was has not answered, in blocks. */
    private static final double STAYED_BLOCKS = 1.5;
    private static final float SEVERE = 5.0F;
    /** A Guard this close to its Guard Post, in blocks, has arrived. */
    private static final double POST_BLOCKS = 3.5;
    /** The damage of a zombie hit on normal difficulty. */
    private static final float ZOMBIE_HIT = 3.0F;
    /** Ticks a Guard that stays is watched for. */
    private static final int WATCH_TICKS = 160;
    private static final int HUNGRY_FOOD = 5;
    /** A wall across the floor that keeps the withdrawn Guard from its post, and where the Guard and the civilian stand behind it. */
    private static final int WALL_X = 25;
    private static final int WALL_HEIGHT = 3;
    private static final BlockPos WALLED_GUARD = new BlockPos(45, 1, 4);
    private static final BlockPos WALLED_CIVILIAN = new BlockPos(30, 1, 4);
    /** The call goes out this long before the Guard would give up its retreat. */
    private static final int CALL_LEAD_TICKS = 30;

    private HelpCallGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "guard_reached_by_help_call_within_32_blocks_not_beyond", HelpCallGameTests::reach);
            register(helper, "guard_returns_to_post_after_help_call", HelpCallGameTests::returns);
            register(helper, "guard_responds_to_help_call_out_of_a_meal", HelpCallGameTests::pullsOutOfMeal);
            register(helper, "guard_responds_to_hurt_civilian", HelpCallGameTests::hurtCivilianCalls);
            register(helper, "guard_recovering_follows_call_and_withdraws_below_half", HelpCallGameTests::recoveringFollows);
            register(helper, "guard_retreats_in_a_fight_for_a_call", HelpCallGameTests::withdrawsInFight);
            register(helper, "guard_remains_below_30_percent_and_answers_no_call", HelpCallGameTests::severeStays);
            register(helper, "guard_retreats_to_its_own_post_not_the_nearest", HelpCallGameTests::retreatsToOwnPost);
            register(helper, "guard_keeps_retreating_after_a_call_that_ends_past_the_deadline", HelpCallGameTests::retreatsOnAfterCall);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- setup

    /** The floor of the Guard scene, stretched to {@link #FLOOR_LENGTH} blocks, with its chunks loaded. */
    private static List<long[]> widen(GameTestHelper helper) {
        for (int x = 15; x < FLOOR_LENGTH; x++) {
            for (int z = 0; z < FLOOR_DEPTH; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        return LumberjackGameTests.forceChunks(helper, new BlockPos(FLOOR_LENGTH - 1, 0, FLOOR_DEPTH - 1));
    }

    private static void cleanUp(GameTestHelper helper, ServiceGameTests.Scene scene, List<long[]> wide, Settler... others) {
        ServiceGameTests.cleanUp(helper.getLevel(), scene, others);
        wide.forEach(chunk -> helper.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false));
    }

    /** A second Guard at its own Guard Post. */
    private static Settler secondGuard(GameTestHelper helper, ServiceGameTests.Scene scene, BlockPos at) {
        ServerLevel level = helper.getLevel();
        TestSettlements.setBlock(helper, SECOND_POST, ModBlocks.GUARD_POST.get());
        Settler guard = ServiceGameTests.settler(helper, scene.settlement(), Vec3.atBottomCenterOf(helper.absolutePos(at)), "Second Guard", true);
        helper.assertTrue(SettlementWorld.assign(level, helper.absolutePos(SECOND_POST), guard, scene.job()) == JobAssignments.AssignResult.OK,
                "Second Guard assigned");
        guard.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.WOODEN_SWORD));
        guard.getWork().decideNow(level);
        return guard;
    }

    /** A civilian frozen where it stands: it would stroll to its rest place and take the spot of the call with it. */
    private static Settler civilian(GameTestHelper helper, ServiceGameTests.Scene scene, BlockPos at) {
        Settler civilian = ServiceGameTests.settler(helper, scene.settlement(), Vec3.atBottomCenterOf(helper.absolutePos(at)), "Civilian", true);
        civilian.setNoAi(true);
        return civilian;
    }

    /** The mob has picked the settler: the event the target goal posts. */
    private static void picks(Zombie zombie, Settler settler) {
        NeoForge.EVENT_BUS.post(new MobTargetsSettlerEvent(zombie, settler));
    }

    /** A sequence in which the Guard withdraws to its post from the far side of the floor, recovers there, and then has the given health. */
    private static GameTestSequence recoveringAtPost(GameTestHelper helper, Settler guard, float health) {
        GuardRetreatGameTests.teleport(helper, guard, GuardRetreatGameTests.FAR);
        guard.setHealth(GuardRetreatGameTests.BELOW_HALF);
        return helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(GuardRetreatGameTests.says(guard, GuardRetreatGameTests.RECOVERING)
                        && GuardRetreatGameTests.atPost(helper, guard), "Recovering at the post: " + guard.statusText().getString()))
                .thenExecute(() -> guard.setHealth(health));
    }

    // ---------------------------------------------------------------- who is called

    /** The Guard 31 blocks from the civilian walks toward it; the Guard 33 blocks away does not. */
    private static void reach(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        List<long[]> wide = widen(helper);
        Settler near = scene.performer();
        GuardRetreatGameTests.teleport(helper, near, NEAR_GUARD);
        Settler far = secondGuard(helper, scene, FAR_GUARD);
        Settler civilian = civilian(helper, scene, CIVILIAN);
        Zombie zombie = GuardRetreatGameTests.zombie(helper, new BlockPos(43, 1, 4));
        double nearStart = ServiceGameTests.horizontalDistance(helper, near, CIVILIAN);
        double farStart = ServiceGameTests.horizontalDistance(helper, far, CIVILIAN);
        helper.assertTrue(nearStart < 32.0 && farStart > 32.0, "The set-up: 31 and 33 blocks: " + nearStart + ", " + farStart);
        picks(zombie, civilian);

        helper.startSequence()
                .thenWaitUntil(() -> {
                    helper.assertTrue(nearStart - ServiceGameTests.horizontalDistance(helper, near, CIVILIAN) >= LEFT_POST_BLOCKS, "The near Guard answers: " + helper.relativePos(near.blockPosition()));
                    helper.assertTrue(farStart - ServiceGameTests.horizontalDistance(helper, far, CIVILIAN) < STAYED_BLOCKS, "The far Guard does not: " + helper.relativePos(far.blockPosition()));
                })
                .thenExecute(() -> {
                    zombie.discard();
                    civilian.discard();
                    cleanUp(helper, scene, wide, far);
                })
                .thenSucceed();
    }

    // ---------------------------------------------------------------- what the Guard does

    /** The Guard leaves its post for a zombie it cannot see from there, kills it and walks back to its post. */
    private static void returns(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        List<long[]> wide = widen(helper);
        Settler guard = scene.performer();
        Settler civilian = civilian(helper, scene, DISTANT_CIVILIAN);
        Zombie zombie = GuardRetreatGameTests.zombie(helper, DISTANT_ZOMBIE);
        double[] farthest = {0.0};
        helper.onEachTick(() -> farthest[0] = Math.max(farthest[0], ServiceGameTests.horizontalDistance(helper, guard, GuardRetreatGameTests.POST)));
        helper.assertTrue(ServiceGameTests.horizontalDistance(helper, guard, DISTANT_ZOMBIE) > 16.0, "Out of its sight at the post");

        helper.startSequence()
                .thenExecuteAfter(WATCH_TICKS, () -> helper.assertTrue(zombie.isAlive() && farthest[0] < STAYED_BLOCKS + 3.0, "Without a call it stays at its post"))
                .thenExecute(() -> picks(zombie, civilian))
                .thenWaitUntil(() -> {
                    helper.assertFalse(zombie.isAlive(), "The Guard kills the zombie: " + guard.statusText().getString() + " at "
                            + helper.relativePos(guard.blockPosition()) + ", zombie " + zombie.getHealth());
                    helper.assertTrue(farthest[0] > LEFT_POST_BLOCKS, "It left its post for it: " + farthest[0]);
                    helper.assertTrue(GuardRetreatGameTests.atPost(helper, guard), "And is back at its post: " + helper.relativePos(guard.blockPosition()));
                })
                .thenExecute(() -> {
                    civilian.discard();
                    cleanUp(helper, scene, wide);
                })
                .thenSucceed();
    }

    /** A Guard in the middle of a meal puts it down and goes. */
    private static void pullsOutOfMeal(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        List<long[]> wide = widen(helper);
        ServerLevel level = helper.getLevel();
        Settler guard = scene.performer();
        Settler civilian = civilian(helper, scene, DISTANT_CIVILIAN);
        Zombie zombie = GuardRetreatGameTests.zombie(helper, DISTANT_ZOMBIE);
        guard.getFood().setLevel(HUNGRY_FOOD);
        guard.getWork().decideNow(level);
        helper.assertTrue(guard.getWork().foodStatus().isPresent(), "The hungry Guard eats: " + guard.statusText().getString());
        picks(zombie, civilian);
        helper.assertTrue(guard.getWork().foodStatus().isEmpty(), "The call ends the meal: " + guard.statusText().getString());

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertFalse(zombie.isAlive(), "The Guard went and killed the zombie"))
                .thenExecute(() -> {
                    civilian.discard();
                    cleanUp(helper, scene, wide);
                })
                .thenSucceed();
    }

    /** A civilian that a zombie hits calls the Guard without any event of a pick. */
    private static void hurtCivilianCalls(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        List<long[]> wide = widen(helper);
        ServerLevel level = helper.getLevel();
        Settler guard = scene.performer();
        Settler civilian = civilian(helper, scene, DISTANT_CIVILIAN);
        Zombie zombie = GuardRetreatGameTests.zombie(helper, DISTANT_ZOMBIE);
        helper.assertTrue(civilian.hurtServer(level, level.damageSources().mobAttack(zombie), ZOMBIE_HIT), "The hit goes through");

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(ServiceGameTests.horizontalDistance(helper, guard, GuardRetreatGameTests.POST) >= LEFT_POST_BLOCKS,
                        "The Guard answers: " + helper.relativePos(guard.blockPosition())))
                .thenExecute(() -> {
                    zombie.discard();
                    civilian.discard();
                    cleanUp(helper, scene, wide);
                })
                .thenSucceed();
    }

    // ---------------------------------------------------------------- hurt Guards

    /** A recovering Guard leaves its post for a call; below half it withdraws again, in the middle of the fight. */
    private static void recoveringFollows(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        List<long[]> wide = widen(helper);
        Settler guard = scene.performer();
        Settler civilian = civilian(helper, scene, DISTANT_CIVILIAN);
        Zombie zombie = GuardRetreatGameTests.zombie(helper, DISTANT_ZOMBIE);
        recoveringAtPost(helper, guard, GuardRetreatGameTests.HALF_HEALED)
                .thenExecute(() -> picks(zombie, civilian))
                .thenWaitUntil(() -> helper.assertTrue(GuardRetreatGameTests.fighting(helper, guard), "It follows the call and fights"))
                .thenExecute(() -> guard.setHealth(GuardRetreatGameTests.BELOW_HALF))
                .thenExecuteAfter(3, () -> helper.assertTrue(GuardRetreatGameTests.says(guard, GuardRetreatGameTests.RETREATING) && zombie.isAlive(),
                        "Below half it breaks off: " + guard.statusText().getString()))
                .thenWaitUntil(() -> helper.assertTrue(GuardRetreatGameTests.says(guard, GuardRetreatGameTests.RECOVERING) && GuardRetreatGameTests.atPost(helper, guard),
                        "And recovers at its post again: " + guard.statusText().getString()))
                .thenExecute(() -> {
                    zombie.discard();
                    civilian.discard();
                    cleanUp(helper, scene, wide);
                })
                .thenSucceed();
    }

    /** A Guard on duty that falls below half in a fight for a call withdraws at once. */
    private static void withdrawsInFight(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        List<long[]> wide = widen(helper);
        Settler guard = scene.performer();
        Settler civilian = civilian(helper, scene, DISTANT_CIVILIAN);
        Zombie zombie = GuardRetreatGameTests.zombie(helper, DISTANT_ZOMBIE);
        picks(zombie, civilian);

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(GuardRetreatGameTests.fighting(helper, guard), "It fights for the call"))
                .thenExecute(() -> guard.setHealth(GuardRetreatGameTests.BELOW_HALF))
                .thenExecuteAfter(3, () -> helper.assertTrue(GuardRetreatGameTests.says(guard, GuardRetreatGameTests.RETREATING) && zombie.isAlive(),
                        "Below half it breaks off: " + guard.statusText().getString()))
                .thenWaitUntil(() -> helper.assertTrue(GuardRetreatGameTests.says(guard, GuardRetreatGameTests.RECOVERING) && GuardRetreatGameTests.atPost(helper, guard),
                        "And recovers at its post: " + guard.statusText().getString()))
                .thenExecute(() -> {
                    zombie.discard();
                    civilian.discard();
                    cleanUp(helper, scene, wide);
                })
                .thenSucceed();
    }

    /** A hurt Guard that stands next to the first Guard Post walks on to its own, the second one. */
    private static void retreatsToOwnPost(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        Settler second = secondGuard(helper, scene, new BlockPos(2, 1, 2));
        second.setHealth(GuardRetreatGameTests.BELOW_HALF);

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(GuardRetreatGameTests.says(second, GuardRetreatGameTests.RECOVERING)
                        && ServiceGameTests.horizontalDistance(helper, second, SECOND_POST) <= POST_BLOCKS,
                        "It recovers at its own post: " + second.statusText().getString() + " at " + helper.relativePos(second.blockPosition())))
                .thenExecute(() -> ServiceGameTests.cleanUp(helper.getLevel(), scene, second))
                .thenSucceed();
    }

    /** A Guard below 30 % stays at its post: a call changes nothing for it. */
    private static void severeStays(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        List<long[]> wide = widen(helper);
        Settler guard = scene.performer();
        Settler civilian = civilian(helper, scene, DISTANT_CIVILIAN);
        Zombie zombie = GuardRetreatGameTests.zombie(helper, DISTANT_ZOMBIE);
        recoveringAtPost(helper, guard, SEVERE)
                .thenExecute(() -> picks(zombie, civilian))
                .thenExecuteAfter(WATCH_TICKS, () -> {
                    helper.assertTrue(GuardRetreatGameTests.says(guard, GuardRetreatGameTests.RECOVERING) && GuardRetreatGameTests.atPost(helper, guard),
                            "It stays at its post: " + guard.statusText().getString() + " at " + helper.relativePos(guard.blockPosition()));
                    helper.assertTrue(zombie.isAlive(), "The zombie is left alone");
                    zombie.discard();
                    civilian.discard();
                    cleanUp(helper, scene, wide);
                })
                .thenSucceed();
    }

    /**
     * A Guard that cannot get to its post is called shortly before it would give up the retreat, and the call ends after that
     * time: it must keep retreating to its post and not rest where the call ended.
     */
    private static void retreatsOnAfterCall(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        List<long[]> wide = widen(helper);
        Settler guard = scene.performer();
        Settler civilian = civilian(helper, scene, WALLED_CIVILIAN);
        setWall(helper, Blocks.STONE);
        GuardRetreatGameTests.teleport(helper, guard, WALLED_GUARD);
        guard.setHealth(GuardRetreatGameTests.BELOW_HALF);
        boolean[] restedAway = new boolean[1];
        helper.onEachTick(() -> restedAway[0] |= GuardRetreatGameTests.says(guard, GuardRetreatGameTests.RECOVERING)
                && !GuardRetreatGameTests.atPost(helper, guard));

        helper.startSequence()
                .thenExecuteAfter((int) ThreatRules.RETREAT_GIVE_UP_TICKS - CALL_LEAD_TICKS, () -> {
                    helper.assertTrue(GuardRetreatGameTests.says(guard, GuardRetreatGameTests.RETREATING), "Still retreating behind the wall: " + guard.statusText().getString());
                    setWall(helper, Blocks.AIR);
                    helper.assertTrue(HelpCall.send(civilian) == 1, "The withdrawn Guard answers the call");
                })
                .thenWaitUntil(() -> {
                    helper.assertFalse(restedAway[0], "It never rests away from its post: " + guard.statusText().getString());
                    helper.assertTrue(GuardRetreatGameTests.says(guard, GuardRetreatGameTests.RECOVERING) && GuardRetreatGameTests.atPost(helper, guard),
                            "It recovers at its post: " + guard.statusText().getString() + " at " + helper.relativePos(guard.blockPosition()));
                })
                .thenExecute(() -> {
                    civilian.discard();
                    cleanUp(helper, scene, wide);
                })
                .thenSucceed();
    }

    private static void setWall(GameTestHelper helper, Block block) {
        for (int z = 0; z < FLOOR_DEPTH; z++) {
            for (int y = 1; y <= WALL_HEIGHT; y++) {
                helper.setBlock(new BlockPos(WALL_X, y, z), block);
            }
        }
    }
}
