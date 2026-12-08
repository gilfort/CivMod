package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModJobs;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the Knight's protection (vault {@code Jobs/Knight.md}, spec #425, ticket #430): an enemy that goes for a civilian
 * near a Knight goes for the Knight instead. The Knights here carry no shield.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class KnightProtectionGameTests {

    private static final BlockPos KNIGHT = new BlockPos(2, 1, 4);
    /** 10 blocks from {@link #KNIGHT}. */
    private static final BlockPos CIVILIAN_IN_REACH = new BlockPos(12, 1, 4);
    /** 11 blocks from {@link #KNIGHT}. */
    private static final BlockPos CIVILIAN_OUT_OF_REACH = new BlockPos(13, 1, 4);
    private static final BlockPos MOB = new BlockPos(14, 1, 6);
    private static final BlockPos SECOND_POST = new BlockPos(1, 1, 7);
    private static final int WALL_X = 9;
    private static final int WALL_HEIGHT = 3;
    /** Health below the retreat share of every Guard Job. */
    private static final float FAR_BELOW_RETREAT = 4.0F;
    /** Health above the retreat share and not above the 80 % a Guard fights again from. */
    private static final float HALF_HEALED = 12.0F;
    private static final int HALF_A_SECOND_TICKS = 10;
    /** A follow range that ends between {@link #MOB} and {@link #KNIGHT}. */
    private static final double SHORT_FOLLOW_BLOCKS = 8.0;

    private KnightProtectionGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "knight_draws_mob_off_civilian", KnightProtectionGameTests::draws);
            register(helper, "knight_draws_only_a_mob_it_sees", KnightProtectionGameTests::needsSight);
            register(helper, "knight_withdrawn_draws_no_mob", KnightProtectionGameTests::withdrawn);
            register(helper, "knight_takes_over_a_hunting_mob", KnightProtectionGameTests::takesOver);
            register(helper, "knight_nearest_draws_the_mob", KnightProtectionGameTests::nearest);
            register(helper, "knight_draws_a_hunting_zombie", test -> hunter(test, EntityTypes.ZOMBIE));
            register(helper, "knight_draws_a_brain_driven_mob", test -> hunter(test, EntityTypes.ZOGLIN));
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- setup

    /** The settler of a Guard scene as a Knight, standing still at {@code at}. */
    private static Settler knight(GameTestHelper helper, ServiceGameTests.Scene scene, BlockPos at) {
        ServerLevel level = helper.getLevel();
        BlockPos post = helper.absolutePos(ServiceGameTests.JOB_BLOCK);
        Settler knight = scene.performer();
        helper.assertTrue(StationTypeGameTests.unlock(helper, post, 0, Items.SHIELD)
                && SettlementWorld.switchJob(level, post, knight, CivModJobs.KNIGHT.get()), "The Guard is a Knight now");
        knight.getWork().decideNow(level);
        knight.setNoAi(true);
        GuardRetreatGameTests.teleport(helper, knight, at);
        return knight;
    }

    private static Settler civilian(GameTestHelper helper, ServiceGameTests.Scene scene, BlockPos at) {
        Settler civilian = ServiceGameTests.settler(helper, scene.settlement(), Vec3.atBottomCenterOf(helper.absolutePos(at)), "Civilian", true);
        civilian.setNoAi(true);
        return civilian;
    }

    /** A zombie without AI goes for the settler, as a target goal does it. */
    private static Mob zombieGoingFor(GameTestHelper helper, Settler settler) {
        Mob zombie = GuardRetreatGameTests.zombie(helper, MOB);
        zombie.setTarget(settler);
        return zombie;
    }

    private static void assertGoesFor(GameTestHelper helper, Mob mob, Settler expected, String what) {
        helper.assertTrue(mob.getTarget() == expected, what + ": goes for " + (mob.getTarget() == null ? "nobody" : mob.getTarget().getName().getString()));
    }

    // ---------------------------------------------------------------- who is covered

    /**
     * A zombie that goes for a civilian 10 blocks from a Knight goes for the Knight; the civilian 11 blocks away is not covered.
     * A Guard that is no Knight draws nothing, and a mob that is no enemy keeps its target.
     */
    private static void draws(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        Settler guard = scene.performer();
        guard.setNoAi(true);
        GuardRetreatGameTests.teleport(helper, guard, KNIGHT);
        Settler civilian = civilian(helper, scene, CIVILIAN_IN_REACH);
        Settler distant = civilian(helper, scene, CIVILIAN_OUT_OF_REACH);
        Mob past = zombieGoingFor(helper, civilian);
        assertGoesFor(helper, past, civilian, "A Guard draws nothing");

        Settler knight = knight(helper, scene, KNIGHT);
        Mob drawn = zombieGoingFor(helper, civilian);
        assertGoesFor(helper, drawn, knight, "10 blocks from the Knight");
        Mob beyond = zombieGoingFor(helper, distant);
        assertGoesFor(helper, beyond, distant, "11 blocks from the Knight");
        Mob golem = helper.spawn(EntityTypes.IRON_GOLEM, MOB);
        golem.setNoAi(true);
        golem.setTarget(civilian);
        assertGoesFor(helper, golem, civilian, "No enemy, nothing to draw");
        Mob shortSighted = GuardRetreatGameTests.zombie(helper, MOB);
        shortSighted.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(SHORT_FOLLOW_BLOCKS);
        shortSighted.setTarget(civilian);
        assertGoesFor(helper, shortSighted, civilian, "The Knight is beyond the mob's follow range");

        for (Mob mob : new Mob[] {past, drawn, beyond, golem, shortSighted}) {
            mob.discard();
        }
        ServiceGameTests.cleanUp(helper.getLevel(), scene, civilian, distant);
        helper.succeed();
    }

    /** A wall between the Knight and the zombie: the Knight does not draw it. Without the wall it does. */
    private static void needsSight(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        Settler knight = knight(helper, scene, KNIGHT);
        Settler civilian = civilian(helper, scene, new BlockPos(6, 1, 4));
        wall(helper, Blocks.STONE);
        Mob hidden = zombieGoingFor(helper, civilian);
        assertGoesFor(helper, hidden, civilian, "Behind the wall");

        wall(helper, Blocks.AIR);
        Mob seen = zombieGoingFor(helper, civilian);
        assertGoesFor(helper, seen, knight, "In the open");

        hidden.discard();
        seen.discard();
        ServiceGameTests.cleanUp(helper.getLevel(), scene, civilian);
        helper.succeed();
    }

    private static void wall(GameTestHelper helper, Block block) {
        for (int y = 1; y <= WALL_HEIGHT; y++) {
            for (int z = 0; z <= ServiceGameTests.FLOOR_LAST_Z; z++) {
                helper.setBlock(new BlockPos(WALL_X, y, z), block);
            }
        }
    }

    /** A Knight draws nothing while it retreats or recovers, and draws again once it is back on duty. */
    private static void withdrawn(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        Settler knight = knight(helper, scene, KNIGHT);
        knight.setNoAi(false);
        Settler civilian = civilian(helper, scene, CIVILIAN_IN_REACH);
        List<Mob> zombies = new ArrayList<>();
        knight.setHealth(FAR_BELOW_RETREAT);
        zombies.add(zombieGoingFor(helper, civilian));
        assertGoesFor(helper, zombies.getLast(), civilian, "Retreating Knight");

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(GuardRetreatGameTests.says(knight, GuardRetreatGameTests.RECOVERING),
                        "Recovering: " + knight.statusText().getString()))
                .thenExecute(() -> {
                    knight.setHealth(HALF_HEALED);
                    zombies.add(zombieGoingFor(helper, civilian));
                    assertGoesFor(helper, zombies.getLast(), civilian, "Recovering Knight");
                    knight.setHealth(knight.getMaxHealth());
                    zombies.add(zombieGoingFor(helper, civilian));
                    assertGoesFor(helper, zombies.getLast(), knight, "Back on duty");
                    zombies.forEach(Mob::discard);
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, civilian);
                })
                .thenSucceed();
    }

    /**
     * Two Knights in reach: the one nearer to the civilian draws the zombie, also after they swap places. A zombie that goes for
     * a Guard stays on it.
     */
    private static void nearest(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        BlockPos nearSpot = new BlockPos(9, 1, 4);
        BlockPos farSpot = new BlockPos(5, 1, 4);
        Settler first = knight(helper, scene, nearSpot);
        Settler second = secondKnight(helper, scene, farSpot);
        Settler civilian = civilian(helper, scene, CIVILIAN_IN_REACH);
        Mob drawn = zombieGoingFor(helper, civilian);
        assertGoesFor(helper, drawn, first, "The first Knight is nearer");

        GuardRetreatGameTests.teleport(helper, first, farSpot);
        GuardRetreatGameTests.teleport(helper, second, nearSpot);
        Mob swapped = zombieGoingFor(helper, civilian);
        assertGoesFor(helper, swapped, second, "The second Knight is nearer now");
        Mob onGuard = zombieGoingFor(helper, first);
        assertGoesFor(helper, onGuard, first, "A mob on a Knight stays on it, nearer Knight or not");

        drawn.discard();
        swapped.discard();
        onGuard.discard();
        ServiceGameTests.cleanUp(helper.getLevel(), scene, second, civilian);
        helper.succeed();
    }

    /** A second Knight at a Guard Post of its own. */
    private static Settler secondKnight(GameTestHelper helper, ServiceGameTests.Scene scene, BlockPos at) {
        ServerLevel level = helper.getLevel();
        TestSettlements.setBlock(helper, SECOND_POST, ModBlocks.GUARD_POST.get());
        BlockPos post = helper.absolutePos(SECOND_POST);
        Settler knight = ServiceGameTests.settler(helper, scene.settlement(), Vec3.atBottomCenterOf(helper.absolutePos(at)), "Second Knight", true);
        helper.assertTrue(StationTypeGameTests.unlock(helper, post, 0, Items.SHIELD)
                && SettlementWorld.assign(level, post, knight, CivModJobs.KNIGHT.get()) == JobAssignments.AssignResult.OK, "Second Knight");
        knight.getWork().decideNow(level);
        knight.setNoAi(true);
        return knight;
    }

    /**
     * A mob with its own AI picks the civilian, which stands nearer to it than the Knight: it goes for the Knight, and the
     * civilian never flees. The zombie picks through its target goal, the zoglin through its brain.
     */
    private static void hunter(GameTestHelper helper, EntityType<? extends Mob> type) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        Settler knight = knight(helper, scene, KNIGHT);
        Settler civilian = civilian(helper, scene, new BlockPos(8, 1, 4));
        Mob mob = helper.spawn(type, new BlockPos(12, 1, 4));
        mob.setPersistenceRequired();
        boolean[] fled = new boolean[1];
        helper.onEachTick(() -> fled[0] |= civilian.getFlight().active());

        helper.startSequence()
                .thenWaitUntil(() -> assertGoesFor(helper, mob, knight, "The mob goes for the Knight"))
                .thenExecute(() -> {
                    helper.assertFalse(fled[0], "The civilian never fled");
                    mob.discard();
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, civilian);
                })
                .thenSucceed();
    }

    /**
     * A Knight that arrives after the zombie picked the civilian takes it over when the zombie's goal sets the target again, but
     * for these repeats the mod looks for a Knight only once a second per mob. A pick of a brain is never a repeat: it is looked
     * at also within the second.
     */
    private static void takesOver(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        Settler knight = knight(helper, scene, KNIGHT);
        Settler civilian = civilian(helper, scene, CIVILIAN_OUT_OF_REACH);
        Mob zombie = zombieGoingFor(helper, civilian);
        assertGoesFor(helper, zombie, civilian, "No Knight in reach at the pick");
        GuardRetreatGameTests.teleport(helper, knight, new BlockPos(10, 1, 4));

        helper.startSequence()
                .thenExecuteAfter(HALF_A_SECOND_TICKS, () -> {
                    zombie.setTarget(civilian);
                    assertGoesFor(helper, zombie, civilian, "Looked less than a second ago");
                    helper.assertTrue(CommonHooks.onLivingChangeTarget(zombie, civilian, LivingChangeTargetEvent.LivingTargetType.BEHAVIOR_TARGET)
                            .getNewAboutToBeSetTarget() == knight, "A pick of a brain does not wait");
                })
                .thenExecuteAfter(HALF_A_SECOND_TICKS, () -> {
                    zombie.setTarget(civilian);
                    assertGoesFor(helper, zombie, knight, "A second later");
                    zombie.discard();
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, civilian);
                })
                .thenSucceed();
    }
}
