package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.Children;
import com.gilfort.civmod.npc.MobTargetsSettlerEvent;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerTargetGoal;
import com.gilfort.civmod.npc.ThreatRules;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the mobs that go for settlers (vault {@code Systems/Health.md}, spec #357, ticket #361): a hostile mob that
 * joins the world within 64 blocks of a settlement border gets the target goal for settlers, one beyond that does not, a
 * visitor and a child are no targets, the event of a pick is posted and a mob that joins again keeps one goal.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class MobTargetsGameTests {

    private static final BlockPos POST = new BlockPos(1, 1, 1);
    /** Side of the stone floor around the Guard Post and the other spots. */
    private static final int FLOOR_WIDTH = 8;
    private static final int FLOOR_DEPTH = 10;
    /** Free height above a floor, so the mobs see each other. */
    private static final int FREE_HEIGHT = 3;
    /** A spot 50 blocks past the border (a level 1 JobBlock reaches 10 blocks), inside the range of the goal. */
    private static final int NEAR_Z = 61;
    /** A spot 80 blocks past the border, outside the range. */
    private static final int FAR_Z = 91;
    /** The mob stands this far from the settler, well inside the follow range of 35. */
    private static final int MOB_DISTANCE_BLOCKS = 4;
    /** Ticks a mob gets to pick a target: its scan runs about every 10 ticks. */
    private static final int PICK_TICKS = 100;

    /** The picks the {@link #onPicked listener} saw; GameTests run on the server thread, so a plain list is safe. */
    private static final List<MobTargetsSettlerEvent> PICKS = new ArrayList<>();

    private MobTargetsGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "mob_targets_settler_near_settlement", MobTargetsGameTests::goesForSettlerNear);
            register(helper, "mob_ignores_settler_far_from_settlement", MobTargetsGameTests::ignoresSettlerFar);
            register(helper, "mob_skips_visitor_as_target", MobTargetsGameTests::skipsVisitor);
            register(helper, "mob_skips_child_as_target", MobTargetsGameTests::skipsChild);
            register(helper, "mob_target_posts_event", MobTargetsGameTests::postsEvent);
            register(helper, "mob_target_goal_not_doubled_on_rejoin", MobTargetsGameTests::goalNotDoubled);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    @SubscribeEvent
    static void onPicked(MobTargetsSettlerEvent event) {
        PICKS.add(event);
    }

    // ---------------------------------------------------------------- setup

    /** A Guard Post at {@link #POST}, so the test has a settlement, and the chunks up to the far spot loaded and forced. */
    private static List<long[]> settlement(GameTestHelper helper) {
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(FLOOR_WIDTH, 0, FAR_Z + FLOOR_DEPTH));
        floor(helper, 0);
        TestSettlements.setBlock(helper, POST, BuiltInRegistries.BLOCK.getValue(CivMod.id("guard_post")));
        return forced;
    }

    /** Stone floor and free air above it, from {@code z} on. */
    private static void floor(GameTestHelper helper, int z) {
        for (int x = 0; x < FLOOR_WIDTH; x++) {
            for (int dz = 0; dz < FLOOR_DEPTH; dz++) {
                helper.setBlock(new BlockPos(x, 0, z + dz), Blocks.STONE);
                for (int y = 1; y <= FREE_HEIGHT; y++) {
                    helper.setBlock(new BlockPos(x, y, z + dz), Blocks.AIR);
                }
            }
        }
    }

    private static Settlement settlementOf(GameTestHelper helper) {
        return SettlementData.get(helper.getLevel()).settlementAt(helper.absolutePos(POST)).orElseThrow();
    }

    /** A settler of the settlement that stands still. */
    private static Settler settlerAt(GameTestHelper helper, BlockPos relative) {
        Settler settler = ServiceGameTests.settler(helper, settlementOf(helper), Vec3.atBottomCenterOf(helper.absolutePos(relative)), "Target", true);
        settler.setNoAi(true);
        return settler;
    }

    /** A zombie with its AI on, in no hurry to burn. */
    private static Zombie zombieAt(GameTestHelper helper, BlockPos relative) {
        Zombie zombie = helper.spawn(EntityTypes.ZOMBIE, relative);
        zombie.setPersistenceRequired();
        zombie.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN));
        return zombie;
    }

    private static long goalsOf(Mob mob) {
        return mob.targetSelector.getAvailableGoals().stream().filter(wrapped -> wrapped.getGoal() instanceof SettlerTargetGoal).count();
    }

    private static void cleanUp(GameTestHelper helper, List<long[]> forced, Mob... mobs) {
        for (Mob mob : mobs) {
            mob.discard();
        }
        forced.forEach(chunk -> helper.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false));
    }

    // ---------------------------------------------------------------- tests

    /** A zombie 50 blocks past the border, in range of the goal, goes for the settler next to it. */
    private static void goesForSettlerNear(GameTestHelper helper) {
        List<long[]> forced = settlement(helper);
        floor(helper, NEAR_Z - 2);
        BlockPos spot = new BlockPos(3, 1, NEAR_Z);
        Zombie zombie = zombieAt(helper, spot);
        Settler settler = settlerAt(helper, spot.south(MOB_DISTANCE_BLOCKS));
        double past = JobAssignments.distancePastBorder(settlementOf(helper), zombie.blockPosition());
        helper.assertTrue(past > 0.0 && past <= ThreatRules.MOB_TARGET_RANGE_BLOCKS, "The zombie stands outside the border and within the range: " + past);

        helper.startSequence().thenWaitUntil(() -> helper.assertTrue(zombie.getTarget() == settler, "The zombie goes for the settler: " + zombie.getTarget()))
                .thenExecute(() -> cleanUp(helper, forced, zombie, settler)).thenSucceed();
    }

    /** A zombie 80 blocks past the border has no goal for settlers and leaves the settler next to it alone. */
    private static void ignoresSettlerFar(GameTestHelper helper) {
        List<long[]> forced = settlement(helper);
        floor(helper, FAR_Z - 2);
        BlockPos spot = new BlockPos(3, 1, FAR_Z);
        Zombie zombie = zombieAt(helper, spot);
        Settler settler = settlerAt(helper, spot.south(MOB_DISTANCE_BLOCKS));
        double past = JobAssignments.distancePastBorder(settlementOf(helper), zombie.blockPosition());
        helper.assertTrue(past > ThreatRules.MOB_TARGET_RANGE_BLOCKS, "The zombie stands out of the range: " + past);

        // The far chunk needs a few ticks to become entity-ticking on a slow runner; only then does the zombie's AI run.
        helper.startSequence().thenWaitUntil(() -> helper.assertTrue(helper.getLevel().isPositionEntityTicking(zombie.blockPosition()),
                "The zombie's chunk ticks, so its AI runs")).thenIdle(PICK_TICKS).thenExecute(() -> {
            helper.assertTrue(goalsOf(zombie) == 0, "No goal for settlers: " + goalsOf(zombie));
            helper.assertTrue(zombie.getTarget() == null, "No target: " + zombie.getTarget());
            cleanUp(helper, forced, zombie, settler);
        }).thenSucceed();
    }

    /** With a visitor nearer to the zombie than the settler, the zombie still goes for the settler. */
    private static void skipsVisitor(GameTestHelper helper) {
        List<long[]> forced = settlement(helper);
        BlockPos spot = new BlockPos(3, 1, 2);
        Zombie zombie = zombieAt(helper, spot);
        Settler visitor = settlerAt(helper, spot.south(2));
        visitor.becomeVisitor(settlementOf(helper).id());
        Settler settler = settlerAt(helper, spot.south(MOB_DISTANCE_BLOCKS));

        helper.startSequence().thenWaitUntil(() -> helper.assertTrue(zombie.getTarget() == settler, "The zombie goes for the settler, not the visitor: " + zombie.getTarget()))
                .thenExecute(() -> {
                    helper.assertTrue(zombie.getTarget() != visitor, "The visitor is no target");
                    cleanUp(helper, forced, zombie, visitor, settler);
                }).thenSucceed();
    }

    /** With a child nearer to the zombie than the settler, the zombie still goes for the settler. */
    private static void skipsChild(GameTestHelper helper) {
        List<long[]> forced = settlement(helper);
        BlockPos spot = new BlockPos(3, 1, 2);
        Zombie zombie = zombieAt(helper, spot);
        Settler child = settlerAt(helper, spot.south(2));
        Children.makeChild(helper.getLevel(), child, UUID.randomUUID(), UUID.randomUUID(), DayClock.day(helper.getLevel()));
        Settler settler = settlerAt(helper, spot.south(MOB_DISTANCE_BLOCKS));

        helper.startSequence().thenWaitUntil(() -> helper.assertTrue(zombie.getTarget() == settler, "The zombie goes for the settler, not the child: " + zombie.getTarget()))
                .thenExecute(() -> {
                    SettlementData.get(helper.getLevel()).births().setDead(child.getUUID(), true);
                    cleanUp(helper, forced, zombie, child, settler);
                }).thenSucceed();
    }

    /** The pick is posted once, with the mob and the settler. */
    private static void postsEvent(GameTestHelper helper) {
        List<long[]> forced = settlement(helper);
        BlockPos spot = new BlockPos(3, 1, 2);
        Zombie zombie = zombieAt(helper, spot);
        Settler settler = settlerAt(helper, spot.south(MOB_DISTANCE_BLOCKS));

        helper.startSequence().thenWaitUntil(() -> helper.assertTrue(zombie.getTarget() == settler, "The zombie goes for the settler"))
                .thenExecute(() -> {
                    // Tests run side by side, so the list also holds the picks of the other tests' mobs.
                    List<MobTargetsSettlerEvent> ofThisMob = PICKS.stream().filter(pick -> pick.getMob() == zombie).toList();
                    helper.assertTrue(ofThisMob.size() == 1, "One event for the zombie: " + ofThisMob.size());
                    helper.assertTrue(ofThisMob.getFirst().getSettler() == settler, "It names the settler");
                    PICKS.removeIf(pick -> pick.getMob() == zombie);
                    cleanUp(helper, forced, zombie, settler);
                }).thenSucceed();
    }

    /** A mob that joins the world again (a chunk loaded it) keeps one goal. */
    private static void goalNotDoubled(GameTestHelper helper) {
        List<long[]> forced = settlement(helper);
        Zombie zombie = zombieAt(helper, new BlockPos(3, 1, 2));
        zombie.setNoAi(true);
        helper.assertTrue(goalsOf(zombie) == 1, "The goal came with the first join: " + goalsOf(zombie));

        ServerLevel level = helper.getLevel();
        NeoForge.EVENT_BUS.post(new EntityJoinLevelEvent(zombie, level, true));
        helper.assertTrue(goalsOf(zombie) == 1, "Still one goal after the next join: " + goalsOf(zombie));
        cleanUp(helper, forced, zombie);
        helper.succeed();
    }
}
