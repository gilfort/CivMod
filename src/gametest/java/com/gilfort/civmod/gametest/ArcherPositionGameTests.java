package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModJobs;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.job.HelpCall;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.settlement.GuardMode;
import com.gilfort.civmod.settlement.GuardPosts;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for where the Archer stands and what it does up close (vault {@code Jobs/Archer.md}, spec #425, ticket #433). The
 * enemies are creepers without AI, so only the Archer moves.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ArcherPositionGameTests {

    private static final BlockPos POST = ServiceGameTests.JOB_BLOCK;
    private static final BlockPos STAND = new BlockPos(5, 1, 4);
    private static final BlockPos CLERKS_POST = new BlockPos(1, 1, 13);
    private static final int ARROWS = 64;
    /** It backs off from an enemy closer than this. */
    private static final double BACK_OFF_FROM_BLOCKS = 6.0;
    /** About 10 blocks: where it stops backing off. */
    private static final double BACKED_OFF_BLOCKS = 9.0;
    /** Long enough for several scans, checks and walks a Guard would make. */
    private static final int QUIET_TICKS = 100;
    private static final double AT_POST_BLOCKS = 3.0;
    private static final int WALL_X = 7;
    private static final int WALL_HEIGHT = 4;

    private ArcherPositionGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "archer_without_arrows_uses_its_sword", ArcherPositionGameTests::swordWithoutArrows);
            register(helper, "archer_draws_its_sword_up_close", ArcherPositionGameTests::swordUpClose);
            register(helper, "archer_sidearm_keeps_to_its_tier", ArcherPositionGameTests::sidearmTier);
            register(helper, "archer_holds_its_point_with_the_sword", ArcherPositionGameTests::holdsPointWithSword);
            register(helper, "archer_help_call_does_not_move_it", ArcherPositionGameTests::helpCall);
            register(helper, "archer_backs_off_on_patrol", ArcherPositionGameTests::backsOff);
            register(helper, "archer_cornered_shoots_where_it_stands", ArcherPositionGameTests::cornered);
            register(helper, "archer_fetches_a_sidearm", ArcherPositionGameTests::fetchesASidearm);
            register(helper, "archer_never_orders_a_sidearm", ArcherPositionGameTests::neverOrdersASidearm);
            register(helper, "archer_walks_and_retreats_like_a_guard", ArcherPositionGameTests::likeAGuard);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- setup

    /** {@link #atPost} with the Archer moved out to {@link #STAND}, where its enemies can be placed around it. */
    private static ServiceGameTests.Scene scene(GameTestHelper helper, ItemStack bow, ItemStack sword, ItemStack arrows) {
        ServiceGameTests.Scene scene = atPost(helper, bow, sword, arrows);
        GuardRetreatGameTests.teleport(helper, scene.performer(), STAND);
        return scene;
    }

    /** A Guard Post with the Archer unlocked and a settler working it as one, next to the post with the given gear. */
    private static ServiceGameTests.Scene atPost(GameTestHelper helper, ItemStack bow, ItemStack sword, ItemStack arrows) {
        ServiceGameTests.Scene guard = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        BlockPos post = helper.absolutePos(POST);
        helper.assertTrue(StationTypeGameTests.unlock(helper, post, 0, Items.BOW), "Archer unlocked");
        Settler archer = guard.performer();
        helper.assertTrue(SettlementWorld.switchJob(helper.getLevel(), post, archer, CivModJobs.ARCHER.get()), "It is an Archer");
        archer.getInventory().setItem(Settler.BELT_START, bow);
        archer.getInventory().setItem(Settler.BELT_START + 1, sword);
        archer.getInventory().setItem(Settler.OFFHAND, arrows);
        archer.getWork().decideNow(helper.getLevel());
        return guard;
    }

    private static Creeper creeper(GameTestHelper helper, BlockPos at) {
        return GuardCombatGameTests.spawn(helper, EntityTypes.CREEPER, at);
    }

    private static ItemStack belt(Settler archer, int slot) {
        return archer.getInventory().getItem(Settler.BELT_START + slot);
    }

    // ---------------------------------------------------------------- close combat

    /** Without arrows it kills the creeper with its sword: the sword is in its hand and wears, the bow does not. */
    private static void swordWithoutArrows(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper, new ItemStack(Items.BOW), new ItemStack(Items.WOODEN_SWORD), ItemStack.EMPTY);
        Settler archer = scene.performer();
        Creeper target = creeper(helper, STAND.east());
        boolean[] held = {false};
        helper.onEachTick(() -> held[0] |= target.getHealth() < target.getMaxHealth() && archer.getMainHandItem().is(Items.WOODEN_SWORD));

        helper.succeedWhen(() -> {
            helper.assertFalse(target.isAlive(), "The creeper dies: " + target.getHealth());
            helper.assertTrue(held[0], "The sword was in its hand");
            helper.assertTrue(belt(archer, 1).getDamageValue() > 0, "The sword wears");
            helper.assertValueEqual(belt(archer, 0).getDamageValue(), 0, "Wear of the bow");
            helper.assertTrue(archer.getMainHandItem().is(Items.BOW), "The bow is back in its hand: " + archer.getMainHandItem());
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
        });
    }

    /**
     * With bow and arrows it strikes a creeper next to it with the sword, which stays in its hand for that fight. A creeper
     * further off is shot with the bow again.
     */
    private static void swordUpClose(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper, new ItemStack(Items.BOW), new ItemStack(Items.WOODEN_SWORD),
                new ItemStack(Items.ARROW, ARROWS));
        Settler archer = scene.performer();
        Creeper near = creeper(helper, STAND.east());
        Creeper[] far = new Creeper[1];
        int[] ticksWithBow = new int[1];
        helper.onEachTick(() -> {
            if (near.isAlive() && near.getHealth() < near.getMaxHealth() && !archer.getMainHandItem().is(Items.WOODEN_SWORD)) {
                ticksWithBow[0]++;
            }
        });

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(near.getHealth() < near.getMaxHealth(), "It strikes"))
                .thenExecute(() -> {
                    // A decision in the middle of the fight must leave the sword in the hand.
                    archer.getWork().decideNow(helper.getLevel());
                    helper.assertTrue(archer.getMainHandItem().is(Items.WOODEN_SWORD), "Still the sword: " + archer.getMainHandItem());
                })
                .thenWaitUntil(() -> helper.assertFalse(near.isAlive(), "The creeper dies: " + near.getHealth()))
                .thenExecute(() -> {
                    helper.assertValueEqual(ticksWithBow[0], 0, "Ticks of the fight without the sword in hand");
                    helper.assertValueEqual(archer.getInventory().getItem(Settler.OFFHAND).getCount(), ARROWS, "Arrows left");
                    helper.assertTrue(belt(archer, 1).getDamageValue() > 0, "The sword wears");
                    helper.assertValueEqual(belt(archer, 0).getDamageValue(), 0, "Wear of the bow");
                    far[0] = creeper(helper, STAND.east(7));
                })
                .thenWaitUntil(() -> helper.assertTrue(far[0].getHealth() < far[0].getMaxHealth(), "It shoots the far one"))
                .thenExecute(() -> {
                    helper.assertTrue(archer.getMainHandItem().is(Items.BOW), "With the bow in hand: " + archer.getMainHandItem());
                    helper.assertTrue(archer.getInventory().getItem(Settler.OFFHAND).getCount() < ARROWS, "An arrow is gone");
                    far[0].discard();
                    ServiceGameTests.cleanUp(helper.getLevel(), scene);
                })
                .thenSucceed();
    }

    /** The tier limit of the Guard holds for the sidearm: at level 1 an iron sword is left alone, so it shoots even up close. */
    private static void sidearmTier(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper, new ItemStack(Items.BOW), new ItemStack(Items.IRON_SWORD),
                new ItemStack(Items.ARROW, ARROWS));
        Settler archer = scene.performer();
        Creeper near = creeper(helper, STAND.east());

        helper.succeedWhen(() -> {
            helper.assertTrue(near.getHealth() < near.getMaxHealth(), "It attacks");
            helper.assertTrue(archer.distanceTo(near) < BACK_OFF_FROM_BLOCKS, "In Guard mode it does not step back: " + archer.distanceTo(near));
            helper.assertTrue(archer.getInventory().getItem(Settler.OFFHAND).getCount() < ARROWS, "With an arrow");
            helper.assertValueEqual(belt(archer, 1).getDamageValue(), 0, "Wear of the iron sword");
            near.discard();
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
        });
    }

    // ---------------------------------------------------------------- Guard mode

    /**
     * In Guard mode with a sword and no arrows it leaves a creeper a few blocks off alone and stays at its post. One that is next
     * to it, it strikes.
     */
    private static void holdsPointWithSword(GameTestHelper helper) {
        ServiceGameTests.Scene scene = atPost(helper, new ItemStack(Items.BOW), new ItemStack(Items.WOODEN_SWORD), ItemStack.EMPTY);
        Settler archer = scene.performer();
        Creeper off = creeper(helper, new BlockPos(9, 1, 2));
        Creeper[] near = new Creeper[1];
        double[] farthest = {0.0};
        helper.onEachTick(() -> farthest[0] = Math.max(farthest[0], ServiceGameTests.horizontalDistance(helper, archer, POST)));

        helper.startSequence()
                .thenExecuteAfter(QUIET_TICKS, () -> {
                    helper.assertTrue(off.getHealth() == off.getMaxHealth(), "The creeper off to the side is left alone");
                    helper.assertTrue(farthest[0] <= AT_POST_BLOCKS, "It stayed at its post: " + farthest[0]);
                    near[0] = GuardCombatGameTests.spawn(helper, EntityTypes.CREEPER,
                            helper.relativePos(archer.blockPosition()).east());
                })
                .thenWaitUntil(() -> helper.assertFalse(near[0].isAlive(), "The creeper next to it dies: " + near[0].getHealth()))
                .thenExecute(() -> {
                    helper.assertTrue(farthest[0] <= AT_POST_BLOCKS, "Still at its post: " + farthest[0]);
                    off.discard();
                    ServiceGameTests.cleanUp(helper.getLevel(), scene);
                })
                .thenSucceed();
    }

    /**
     * A help call from behind a wall: the Archer in Guard mode does not answer and stays; once the wall is gone it shoots the
     * attacker from where it stands. In Patrol mode it answers like a Guard.
     */
    private static void helpCall(GameTestHelper helper) {
        ServiceGameTests.Scene scene = atPost(helper, new ItemStack(Items.BOW), ItemStack.EMPTY, new ItemStack(Items.ARROW, ARROWS));
        ServerLevel level = helper.getLevel();
        Settler archer = scene.performer();
        wall(helper, Blocks.STONE);
        Settler civilian = ServiceGameTests.settler(helper, scene.settlement(),
                Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(11, 1, 4))), "Civilian", true);
        civilian.setNoAi(true);
        Creeper attacker = creeper(helper, new BlockPos(13, 1, 4));
        double[] farthest = {0.0};
        helper.onEachTick(() -> farthest[0] = Math.max(farthest[0], ServiceGameTests.horizontalDistance(helper, archer, POST)));
        helper.assertValueEqual(HelpCall.send(civilian), 0, "Guards that answer");

        helper.startSequence()
                .thenExecuteAfter(QUIET_TICKS, () -> {
                    helper.assertTrue(farthest[0] <= AT_POST_BLOCKS, "It did not go: " + farthest[0]);
                    wall(helper, Blocks.AIR);
                })
                .thenWaitUntil(() -> helper.assertTrue(attacker.getHealth() < attacker.getMaxHealth(), "It shoots the attacker"))
                .thenExecute(() -> {
                    helper.assertTrue(farthest[0] <= AT_POST_BLOCKS, "From its post: " + farthest[0]);
                    GuardPosts.setMode(SettlementData.get(level), helper.absolutePos(POST), GuardMode.PATROL);
                    helper.assertValueEqual(HelpCall.send(civilian), 1, "Guards that answer in Patrol mode");
                    attacker.discard();
                    ServiceGameTests.cleanUp(level, scene, civilian);
                })
                .thenSucceed();
    }

    private static void wall(GameTestHelper helper, Block block) {
        for (int y = 1; y <= WALL_HEIGHT; y++) {
            for (int z = 0; z <= ServiceGameTests.FLOOR_LAST_Z; z++) {
                helper.setBlock(new BlockPos(WALL_X, y, z), block);
            }
        }
    }

    // ---------------------------------------------------------------- Patrol and Roam

    /**
     * In Patrol mode a creeper 4 blocks away makes it step back to about 10, and only there it shoots. With a sword it does not
     * walk back up to the creeper.
     */
    private static void backsOff(GameTestHelper helper) {
        ServiceGameTests.Scene scene = onPatrol(helper, new ItemStack(Items.WOODEN_SWORD));
        Settler archer = scene.performer();
        Creeper target = creeper(helper, new BlockPos(2, 1, 2));
        // It stands still: the first scan can be up to a second late, and a creeper that walked up meanwhile gets the sword.
        target.setNoAi(true);
        GuardRetreatGameTests.teleport(helper, archer, new BlockPos(6, 1, 2));
        double[] atFirstHit = {0.0};
        // The test is flaky (a hit from close up), so a failure says who stood where and what did the damage.
        String[] firstHit = {""};
        helper.onEachTick(() -> {
            if (atFirstHit[0] == 0.0 && target.getHealth() < target.getMaxHealth()) {
                atFirstHit[0] = archer.distanceTo(target);
                firstHit[0] = ", archer " + helper.relativeVec(archer.position())
                        + ", creeper " + helper.relativeVec(target.position())
                        + ", damage " + target.getLastDamageSource();
            }
        });

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(atFirstHit[0] > 0.0, "It shoots"))
                .thenExecute(() -> {
                    helper.assertTrue(atFirstHit[0] >= BACKED_OFF_BLOCKS,
                            "From about 10 blocks: " + atFirstHit[0] + firstHit[0]);
                    helper.assertValueEqual(belt(archer, 1).getDamageValue(), 0, "Wear of the sword");
                })
                .thenExecuteAfter(QUIET_TICKS, () -> {
                    helper.assertTrue(!target.isAlive() || archer.distanceTo(target) >= BACKED_OFF_BLOCKS, "It stays back");
                    target.discard();
                    ServiceGameTests.cleanUp(helper.getLevel(), scene);
                })
                .thenSucceed();
    }

    /** Walled in with the creeper there is no way back: it shoots from where it stands. */
    private static void cornered(GameTestHelper helper) {
        ServiceGameTests.Scene scene = onPatrol(helper, ItemStack.EMPTY);
        Settler archer = scene.performer();
        for (int x = 3; x <= 9; x++) {
            for (int z = 3; z <= 5; z++) {
                boolean rim = x == 3 || x == 9 || z == 3 || z == 5;
                for (int y = 1; rim && y <= WALL_HEIGHT; y++) {
                    helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                }
            }
        }
        Creeper target = creeper(helper, new BlockPos(4, 1, 4));
        GuardRetreatGameTests.teleport(helper, archer, new BlockPos(8, 1, 4));

        helper.succeedWhen(() -> {
            helper.assertFalse(target.isAlive(), "It shoots the creeper dead: " + target.getHealth());
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
        });
    }

    /** {@link #atPost} with bow and arrows, the Guard Post set to Patrol mode. */
    private static ServiceGameTests.Scene onPatrol(GameTestHelper helper, ItemStack sword) {
        ServiceGameTests.Scene scene = atPost(helper, new ItemStack(Items.BOW), sword, new ItemStack(Items.ARROW, ARROWS));
        GuardPosts.setMode(SettlementData.get(helper.getLevel()), helper.absolutePos(POST), GuardMode.PATROL);
        scene.performer().getWork().decideNow(helper.getLevel());
        return scene;
    }

    // ---------------------------------------------------------------- the sidearm

    /**
     * Of the swords in the collect inventory it takes the one its skill allows. The trip for the sword alone does not hold up
     * the next one for arrows.
     */
    private static void fetchesASidearm(GameTestHelper helper) {
        ServiceGameTests.Scene scene = atPost(helper, new ItemStack(Items.BOW), ItemStack.EMPTY, new ItemStack(Items.ARROW, ARROWS));
        ServerLevel level = helper.getLevel();
        Settler archer = scene.performer();
        BlockPos post = helper.absolutePos(POST);
        JobBlockEntity storage = helper.getBlockEntity(POST, JobBlockEntity.class);
        storage.setItem(0, new ItemStack(Items.IRON_SWORD));
        storage.setItem(1, new ItemStack(Items.WOODEN_SWORD));
        // Forgets that the collect inventory was empty a moment ago.
        archer.getWork().restoreToolNeeds(List.of());
        archer.getWork().decideNow(level);

        helper.succeedWhen(() -> {
            helper.assertTrue(belt(archer, 1).is(Items.WOODEN_SWORD), "The wooden sword is on its belt: " + belt(archer, 1));
            helper.assertTrue(storage.getItem(0).is(Items.IRON_SWORD), "The iron one stays");
            archer.getInventory().getItem(Settler.OFFHAND).setCount(31);
            storage.setItem(2, new ItemStack(Items.ARROW, ARROWS));
            archer.getWork().decideNow(level);
            helper.assertTrue(archer.getWork().status(post) == JobStatus.FETCHING_TOOL, "It goes for arrows: " + archer.getWork().status(post));
            ServiceGameTests.cleanUp(level, scene);
        });
    }

    /** With no sword in the collect inventory it asks for none, and leaves the one in the Clerk's store there. */
    private static void neverOrdersASidearm(GameTestHelper helper) {
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of(new ItemStack(Items.WOODEN_SWORD)));
        ServerLevel level = helper.getLevel();
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        TestSettlements.setBlock(helper, CLERKS_POST, ModBlocks.GUARD_POST.get());
        BlockPos post = helper.absolutePos(CLERKS_POST);
        helper.assertTrue(StationTypeGameTests.unlock(helper, post, 0, Items.BOW), "Archer unlocked");
        Settler archer = ToolSupplyGameTests.worker(helper, SettlementData.get(level), settlement, post, post.offset(1, 0, 1), "Archer",
                CivModJobs.ARCHER.get());
        archer.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.BOW));
        archer.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.ARROW, ARROWS));
        archer.getWork().restoreToolNeeds(List.of());
        archer.getWork().decideNow(level);
        archer.getWork().decideNow(level);

        helper.assertTrue(settlement.requests().stream()
                .noneMatch(request -> request.reservedFor().filter(ReservedFor.settler(archer.getUUID())::equals).isPresent()),
                "No request: " + settlement.requests());
        helper.assertValueEqual(ToolSupplyGameTests.free(level, clerk, Items.WOODEN_SWORD), 1, "Swords left in the Clerk's store");
        helper.assertTrue(archer.getWork().status(post) == JobStatus.GUARDING, "On duty: " + archer.getWork().status(post));
        ToolSupplyGameTests.finish(helper, archer);
    }

    /** It walks as fast as a Guard and withdraws below half its health. */
    private static void likeAGuard(GameTestHelper helper) {
        ServiceGameTests.Scene scene = atPost(helper, new ItemStack(Items.BOW), ItemStack.EMPTY, new ItemStack(Items.ARROW, ARROWS));
        ServerLevel level = helper.getLevel();
        Settler archer = scene.performer();
        double speed = archer.getAttributeValue(Attributes.MOVEMENT_SPEED);
        archer.setHealth(9.0F);

        helper.startSequence()
                .thenExecuteAfter(QUIET_TICKS, () -> {
                    helper.assertTrue(GuardRetreatGameTests.says(archer, GuardRetreatGameTests.RECOVERING)
                            || GuardRetreatGameTests.says(archer, GuardRetreatGameTests.RETREATING),
                            "It withdraws: " + archer.statusText().getString());
                    helper.assertTrue(SettlementWorld.switchJob(level, helper.absolutePos(POST), archer, scene.job()), "A Guard again");
                    helper.assertValueEqual(archer.getAttributeValue(Attributes.MOVEMENT_SPEED), speed, "The Guard's speed");
                    ServiceGameTests.cleanUp(level, scene);
                })
                .thenSucceed();
    }
}
