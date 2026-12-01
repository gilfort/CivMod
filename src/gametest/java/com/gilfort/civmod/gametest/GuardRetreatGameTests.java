package com.gilfort.civmod.gametest;

import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.ThreatRules;
import com.gilfort.civmod.registry.ModJobs;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the retreat and the recovery of a Guard (vault {@code Jobs/Guard.md} and {@code Systems/Health.md}, spec #357,
 * ticket #363): it breaks off below 50 % of its health, goes to its own Guard Post ("Retreating"), rests there ("Recovering")
 * and fights again only from more than 80 %; while it recovers it looks for no monsters but defends itself.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class GuardRetreatGameTests {

    static final BlockPos POST = ServiceGameTests.JOB_BLOCK;
    /** Across the stone floor from the Guard Post. */
    static final BlockPos FAR = new BlockPos(11, 1, 6);
    /** A spot in plain sight of a Guard at its post. */
    private static final BlockPos IN_SIGHT = new BlockPos(6, 1, 2);
    /** A spot next to a Guard at its post. */
    private static final BlockPos NEXT_TO_POST = new BlockPos(3, 1, 2);
    /** A Guard this close to its Guard Post, in blocks, has arrived. */
    private static final double AT_POST_BLOCKS = 3.5;
    /** 9 of 20 health: below half. */
    static final float BELOW_HALF = 9.0F;
    /** 14 of 20 health: more than half, not more than 80 %. */
    static final float HALF_HEALED = 14.0F;
    /** 16 of 20 health: exactly 80 %, which is not more than 80 %. */
    private static final float EXACTLY_80 = 16.0F;
    /** 17 of 20 health: more than 80 %. */
    private static final float ABOVE_80 = 17.0F;
    /** The damage of a zombie hit on normal difficulty, less than the health the tests lose by it. */
    private static final float SCRATCH = 1.0F;
    /** More than the 100 ticks between two decisions of a settler. */
    private static final int TWO_DECISIONS_TICKS = 220;
    static final String RETREATING = "civmod.settler.status.retreating";
    static final String RECOVERING = "civmod.settler.status.recovering";

    private GuardRetreatGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "guard_retreat_numbers", GuardRetreatGameTests::numbers);
            register(helper, "guard_retreats_below_half_to_its_post", GuardRetreatGameTests::retreats);
            register(helper, "guard_recovering_fights_only_above_80_percent", GuardRetreatGameTests::resumes);
            register(helper, "guard_recovering_defends_itself", GuardRetreatGameTests::defendsItself);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- setup

    /** A Guard Post at {@link #POST} and a Guard with a sword on its belt, decided once so it is on its job step. */
    static ServiceGameTests.Scene scene(GameTestHelper helper) {
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        scene.performer().getInventory().setItem(Settler.BELT_START, new ItemStack(Items.WOODEN_SWORD));
        scene.performer().getWork().decideNow(helper.getLevel());
        return scene;
    }

    /** A zombie that stands where it is: no AI, no armor, a pumpkin against the sun. */
    static Zombie zombie(GameTestHelper helper, BlockPos at) {
        Zombie zombie = helper.spawn(EntityTypes.ZOMBIE, at);
        zombie.setPersistenceRequired();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            zombie.setItemSlot(slot, ItemStack.EMPTY);
        }
        zombie.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN));
        zombie.setNoAi(true);
        return zombie;
    }

    static void teleport(GameTestHelper helper, Settler guard, BlockPos relative) {
        Vec3 spot = Vec3.atBottomCenterOf(helper.absolutePos(relative));
        guard.teleportTo(spot.x, spot.y, spot.z);
        guard.getNavigation().stop();
    }

    static boolean says(Settler settler, String key) {
        return settler.statusText().getString().equals(Component.translatable(key).getString());
    }

    static boolean atPost(GameTestHelper helper, Settler guard) {
        Vec3 post = Vec3.atBottomCenterOf(helper.absolutePos(POST));
        return Math.hypot(guard.getX() - post.x, guard.getZ() - post.z) <= AT_POST_BLOCKS;
    }

    static boolean fighting(GameTestHelper helper, Settler guard) {
        return guard.getWork().status(helper.absolutePos(POST)) == JobStatus.FIGHTING;
    }

    // ---------------------------------------------------------------- the numbers

    /** The edges of the spec as literals: below 50 % retreats (10 of 20 does not, 9 does), more than 80 % fights (16 of 20 does not, 17 does). */
    private static void numbers(GameTestHelper helper) {
        helper.assertTrue(ThreatRules.guardRetreats(9.0F, 20.0F), "9 of 20 is below half");
        helper.assertFalse(ThreatRules.guardRetreats(10.0F, 20.0F), "10 of 20 is half, not below");
        helper.assertFalse(ThreatRules.guardRetreats(20.0F, 20.0F), "20 of 20 stays");
        helper.assertFalse(ThreatRules.guardFightsAgain(16.0F, 20.0F), "16 of 20 is 80 %, not more");
        helper.assertTrue(ThreatRules.guardFightsAgain(17.0F, 20.0F), "17 of 20 is more than 80 %");
        helper.assertTrue(ThreatRules.guardRetreats(24.0F, 60.0F) && !ThreatRules.guardRetreats(30.0F, 60.0F), "It is a share, not a number: 24 of 60");
        helper.succeed();
    }

    // ---------------------------------------------------------------- retreat and recovery

    /** Below half the Guard breaks off, walks to its own Guard Post past a zombie it leaves alone, and recovers there. */
    private static void retreats(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper);
        Settler guard = scene.performer();
        Zombie zombie = zombie(helper, new BlockPos(8, 1, 4));
        boolean[] fought = new boolean[1];
        helper.onEachTick(() -> fought[0] |= fighting(helper, guard));
        teleport(helper, guard, FAR);
        guard.setHealth(BELOW_HALF);

        helper.startSequence()
                .thenExecuteAfter(2, () -> helper.assertTrue(says(guard, RETREATING), "Retreating: " + guard.statusText().getString()))
                .thenWaitUntil(() -> helper.assertTrue(says(guard, RECOVERING) && atPost(helper, guard),
                        "Recovering at the post: " + guard.statusText().getString() + " at " + helper.relativePos(guard.blockPosition())))
                .thenExecuteAfter(TWO_DECISIONS_TICKS, () -> {
                    helper.assertTrue(says(guard, RECOVERING) && atPost(helper, guard), "Still recovering at the post: " + guard.statusText().getString());
                    helper.assertTrue(zombie.isAlive() && !fought[0], "It looked for no monster on the way or at the post");
                    zombie.discard();
                    ServiceGameTests.cleanUp(helper.getLevel(), scene);
                })
                .thenSucceed();
    }

    /** At exactly 80 % the Guard still recovers and ignores a zombie in plain sight; at more than 80 % it kills it. */
    private static void resumes(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper);
        Settler guard = scene.performer();
        Zombie zombie = zombie(helper, IN_SIGHT);
        boolean[] fought = new boolean[1];
        helper.onEachTick(() -> fought[0] |= fighting(helper, guard) && guard.getHealth() <= EXACTLY_80);
        guard.setHealth(BELOW_HALF);

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(says(guard, RECOVERING) && atPost(helper, guard), "Recovering: " + guard.statusText().getString()))
                .thenExecute(() -> guard.setHealth(EXACTLY_80))
                .thenExecuteAfter(TWO_DECISIONS_TICKS, () -> {
                    helper.assertTrue(guard.getHealth() == EXACTLY_80, "Nothing healed it meanwhile: " + guard.getHealth());
                    helper.assertTrue(zombie.isAlive() && !fought[0], "It looks for no monster while it recovers, health " + guard.getHealth());
                    helper.assertTrue(says(guard, RECOVERING), "16 of 20 still recovers: " + guard.statusText().getString());
                    guard.setHealth(ABOVE_80);
                })
                .thenWaitUntil(() -> helper.assertFalse(zombie.isAlive(), "More than 80 %: it fights and kills the zombie"))
                .thenExecute(() -> {
                    helper.assertFalse(says(guard, RECOVERING) || says(guard, RETREATING), "Back on duty: " + guard.statusText().getString());
                    ServiceGameTests.cleanUp(helper.getLevel(), scene);
                })
                .thenSucceed();
    }

    /** A recovering Guard ignores a zombie next to it until the zombie hits it; then it hits back. */
    private static void defendsItself(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper);
        Settler guard = scene.performer();
        Zombie zombie = zombie(helper, NEXT_TO_POST);
        ServerLevel level = helper.getLevel();
        guard.setHealth(BELOW_HALF);

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(says(guard, RECOVERING) && atPost(helper, guard), "Recovering: " + guard.statusText().getString()))
                .thenExecute(() -> guard.setHealth(HALF_HEALED))
                .thenExecuteAfter(TWO_DECISIONS_TICKS, () -> {
                    helper.assertTrue(zombie.isAlive(), "A zombie that only stands there is left alone");
                    guard.hurtServer(level, level.damageSources().mobAttack(zombie), SCRATCH);
                })
                .thenWaitUntil(() -> helper.assertFalse(zombie.isAlive(), "The zombie that hit the Guard is dead"))
                .thenExecute(() -> {
                    helper.assertTrue(guard.getJobs().stream().anyMatch(job -> job.jobType() == ModJobs.GUARD.get()), "Still a Guard");
                    ServiceGameTests.cleanUp(level, scene);
                })
                .thenSucceed();
    }
}
