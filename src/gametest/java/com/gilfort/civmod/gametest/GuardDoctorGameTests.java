package com.gilfort.civmod.gametest;

import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.HelpCall;
import com.gilfort.civmod.job.TestDoctor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of a Guard that goes to the Doctor (vault {@code Jobs/Guard.md} and {@code Jobs/Doctor.md}, spec #368, ticket
 * #376): a hurt Guard leaves its Guard Post empty, walks to the Infirmary and comes back; a Guard that fights, retreats or
 * answers a help call goes only once it is free; without a Doctor it recovers at its post as before.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class GuardDoctorGameTests {

    private static final BlockPos INFIRMARY = new BlockPos(12, 1, 6);
    private static final BlockPos DOCTOR_SPOT = new BlockPos(13, 1, 6);
    /** A patient this close to the Infirmary, in blocks, has arrived. */
    private static final double AT_INFIRMARY_BLOCKS = 3.0;
    /** More than the 100 ticks between two decisions of a settler. */
    private static final int TWO_DECISIONS_TICKS = 220;
    /** One dose of 2 health fills it. */
    private static final float SCRATCHED = 19.0F;

    private GuardDoctorGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "guard_doctor_walks_there_and_back", GuardDoctorGameTests::walksThereAndBack);
            register(helper, "guard_doctor_instead_of_recovering", GuardDoctorGameTests::insteadOfRecovering);
            register(helper, "guard_doctor_severe_goes_after_retreat", GuardDoctorGameTests::severeGoesAfterRetreat);
            register(helper, "guard_doctor_fight_goes_first", GuardDoctorGameTests::fightGoesFirst);
            register(helper, "guard_doctor_defends_itself", GuardDoctorGameTests::defendsItself);
            register(helper, "guard_doctor_answers_a_call_and_returns", GuardDoctorGameTests::answersCallAndReturns);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- setup

    /** An Infirmary in the Guard's settlement with water bottles and kelp in it, and nobody working there yet. */
    private static void infirmary(GameTestHelper helper) {
        TestSettlements.setBlock(helper, INFIRMARY, BuiltInRegistries.BLOCK.getValue(CivMod.id("infirmary")));
        Container stock = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(INFIRMARY));
        for (int slot = 0; slot < 4; slot++) {
            stock.setItem(slot, PotionContents.createItemStack(Items.POTION, Potions.WATER));
        }
        stock.setItem(4, new ItemStack(Items.KELP, 4));
    }

    /** A Doctor next to the Infirmary that has started its shift. */
    private static Settler doctor(GameTestHelper helper, ServiceGameTests.Scene scene) {
        Settler doctor = ServiceGameTests.settler(helper, scene.settlement(), Vec3.atBottomCenterOf(helper.absolutePos(DOCTOR_SPOT)),
                "Doctor", true);
        fed(helper, doctor);
        helper.assertTrue(SettlementWorld.assign(helper.getLevel(), helper.absolutePos(INFIRMARY), doctor, ModJobs.DOCTOR.get())
                == JobAssignments.AssignResult.OK, "Doctor assigned");
        doctor.getWork().decideNow(helper.getLevel());
        return doctor;
    }

    /** Full, with the morning plan made, so no meal comes in between. */
    private static void fed(GameTestHelper helper, Settler settler) {
        settler.getFood().setLevel(20);
        settler.getFood().setMorningDay(DayClock.day(helper.getLevel()));
    }

    /** The Guard of {@link GuardRetreatGameTests#scene}, fed. */
    private static ServiceGameTests.Scene guard(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardRetreatGameTests.scene(helper);
        fed(helper, scene.performer());
        return scene;
    }

    private static void decide(GameTestHelper helper, Settler settler) {
        settler.getWork().decideNow(helper.getLevel());
    }

    private static boolean atInfirmary(GameTestHelper helper, Settler settler) {
        return ServiceGameTests.horizontalDistance(helper, settler, INFIRMARY) < AT_INFIRMARY_BLOCKS;
    }

    private static String where(GameTestHelper helper, Settler settler) {
        return settler.statusText().getString() + " at " + helper.relativePos(settler.blockPosition()) + ", health " + settler.getHealth();
    }

    // ---------------------------------------------------------------- the walk

    /** A Guard with 19 of 20 leaves its Guard Post for the Infirmary, is treated there and stands at its post again. */
    private static void walksThereAndBack(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guard(helper);
        infirmary(helper);
        Settler doctor = doctor(helper, scene);
        Settler guard = scene.performer();
        guard.setHealth(SCRATCHED);

        helper.startSequence()
                .thenExecute(() -> {
                    decide(helper, guard);
                    helper.assertTrue(TestDoctor.visits(guard), "Goes to the Doctor: " + where(helper, guard));
                })
                .thenWaitUntil(() -> helper.assertTrue(guard.getHealth() == 20.0F, "Treated: " + where(helper, guard)))
                .thenExecute(() -> {
                    helper.assertTrue(atInfirmary(helper, guard), "At the Infirmary: " + where(helper, guard));
                    helper.assertFalse(GuardRetreatGameTests.atPost(helper, guard), "Its Guard Post is empty meanwhile");
                })
                .thenWaitUntil(() -> helper.assertTrue(!TestDoctor.visits(guard) && GuardRetreatGameTests.atPost(helper, guard),
                        "Back at its post: " + where(helper, guard)))
                .thenExecute(() -> ServiceGameTests.cleanUp(helper.getLevel(), scene, doctor))
                .thenSucceed();
    }

    /**
     * Without a Doctor a withdrawn Guard recovers at its post, although there is an Infirmary. Once a Doctor works there,
     * it walks over instead.
     */
    private static void insteadOfRecovering(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guard(helper);
        infirmary(helper);
        Settler guard = scene.performer();
        Settler[] doctor = new Settler[1];
        guard.setHealth(GuardRetreatGameTests.BELOW_HALF);

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(GuardRetreatGameTests.says(guard, GuardRetreatGameTests.RECOVERING)
                        && GuardRetreatGameTests.atPost(helper, guard), "Recovering: " + where(helper, guard)))
                .thenExecute(() -> guard.setHealth(GuardRetreatGameTests.HALF_HEALED))
                .thenExecuteAfter(TWO_DECISIONS_TICKS, () -> {
                    helper.assertFalse(TestDoctor.visits(guard), "No Doctor, no visit");
                    helper.assertTrue(GuardRetreatGameTests.says(guard, GuardRetreatGameTests.RECOVERING)
                            && GuardRetreatGameTests.atPost(helper, guard), "Still recovering at the post: " + where(helper, guard));
                    doctor[0] = doctor(helper, scene);
                    // The Doctor must not treat it before it is seen to have arrived.
                    doctor[0].setNoAi(true);
                    decide(helper, guard);
                    helper.assertTrue(TestDoctor.visits(guard), "Goes to the Doctor: " + where(helper, guard));
                })
                .thenWaitUntil(() -> helper.assertTrue(atInfirmary(helper, guard), "Waits at the Infirmary: " + where(helper, guard)))
                .thenExecute(() -> ServiceGameTests.cleanUp(helper.getLevel(), scene, doctor[0]))
                .thenSucceed();
    }

    /** A Guard below 30 % first retreats to its post and then walks on to the Doctor instead of staying there. */
    private static void severeGoesAfterRetreat(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guard(helper);
        infirmary(helper);
        Settler doctor = doctor(helper, scene);
        doctor.setNoAi(true);
        Settler guard = scene.performer();
        GuardRetreatGameTests.teleport(helper, guard, new BlockPos(7, 1, 2));
        guard.setHealth(5.0F);

        helper.startSequence()
                .thenExecute(() -> {
                    decide(helper, guard);
                    helper.assertFalse(TestDoctor.visits(guard), "It retreats first");
                    helper.assertTrue(GuardRetreatGameTests.says(guard, GuardRetreatGameTests.RETREATING), where(helper, guard));
                })
                .thenWaitUntil(() -> helper.assertTrue(TestDoctor.visits(guard) && atInfirmary(helper, guard),
                        "Waits at the Infirmary: " + where(helper, guard)))
                .thenExecute(() -> ServiceGameTests.cleanUp(helper.getLevel(), scene, doctor))
                .thenSucceed();
    }

    // ---------------------------------------------------------------- what goes first

    /** A hurt Guard in a fight stays in it, and goes to the Doctor once the enemy is dead. */
    private static void fightGoesFirst(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guard(helper);
        infirmary(helper);
        Settler doctor = doctor(helper, scene);
        doctor.setNoAi(true);
        Settler guard = scene.performer();
        Zombie zombie = GuardRetreatGameTests.zombie(helper, new BlockPos(6, 1, 2));

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(GuardRetreatGameTests.fighting(helper, guard), "Fights: " + where(helper, guard)))
                .thenExecute(() -> {
                    guard.setHealth(SCRATCHED);
                    decide(helper, guard);
                    helper.assertTrue(zombie.isAlive() && !TestDoctor.visits(guard), "The fight goes first: " + where(helper, guard));
                })
                .thenWaitUntil(() -> helper.assertTrue(!zombie.isAlive() && TestDoctor.visits(guard),
                        "Goes to the Doctor afterwards: " + where(helper, guard)))
                .thenExecute(() -> ServiceGameTests.cleanUp(helper.getLevel(), scene, doctor))
                .thenSucceed();
    }

    /** A Guard that waits at the Infirmary looks for no enemies, but hits back at the one that hits it, and waits on. */
    private static void defendsItself(GameTestHelper helper) {
        ServiceGameTests.Scene scene = guard(helper);
        infirmary(helper);
        Settler doctor = doctor(helper, scene);
        doctor.setNoAi(true);
        Settler guard = scene.performer();
        guard.setHealth(SCRATCHED);
        decide(helper, guard);
        Zombie[] zombie = new Zombie[1];
        ServerLevel level = helper.getLevel();

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(atInfirmary(helper, guard), "At the Infirmary: " + where(helper, guard)))
                .thenExecute(() -> zombie[0] = GuardRetreatGameTests.zombie(helper, new BlockPos(10, 1, 6)))
                .thenExecuteAfter(TWO_DECISIONS_TICKS, () -> {
                    helper.assertTrue(zombie[0].isAlive() && TestDoctor.visits(guard), "A zombie that only stands there is left alone");
                    guard.hurtServer(level, level.damageSources().mobAttack(zombie[0]), 1.0F);
                })
                .thenWaitUntil(() -> helper.assertTrue(GuardRetreatGameTests.fighting(helper, guard), "It hits back: " + where(helper, guard)))
                .thenExecute(() -> {
                    decide(helper, guard);
                    helper.assertTrue(TestDoctor.visits(guard), "The fight does not send it back to its post: " + where(helper, guard));
                })
                .thenWaitUntil(() -> helper.assertFalse(zombie[0].isAlive(), "The zombie that hit the Guard is dead: " + where(helper, guard)))
                .thenWaitUntil(() -> helper.assertTrue(TestDoctor.visits(guard) && atInfirmary(helper, guard),
                        "Waits at the Infirmary again: " + where(helper, guard)))
                .thenExecute(() -> ServiceGameTests.cleanUp(level, scene, doctor))
                .thenSucceed();
    }

    /**
     * A Guard whose first decision already sends it to the Doctor, as after loading, still answers a call from there, and
     * comes back.
     */
    private static void answersCallAndReturns(GameTestHelper helper) {
        // No decision before the injury: the Guard has not been on duty yet.
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        Settler guard = scene.performer();
        guard.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.WOODEN_SWORD));
        fed(helper, guard);
        infirmary(helper);
        Settler doctor = doctor(helper, scene);
        doctor.setNoAi(true);
        guard.setHealth(SCRATCHED);
        decide(helper, guard);
        Settler civilian = ServiceGameTests.settler(helper, scene.settlement(), Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(2, 1, 6))),
                "Civilian", true);
        civilian.setNoAi(true);

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(atInfirmary(helper, guard), "At the Infirmary: " + where(helper, guard)))
                .thenExecute(() -> {
                    helper.assertValueEqual(HelpCall.send(civilian), 1, "Guards that answer");
                    decide(helper, guard);
                    helper.assertFalse(TestDoctor.visits(guard), "The call goes first: " + where(helper, guard));
                })
                .thenWaitUntil(() -> helper.assertTrue(ServiceGameTests.horizontalDistance(helper, guard, new BlockPos(2, 1, 6)) < 4.0,
                        "Walks to the civilian: " + where(helper, guard)))
                .thenWaitUntil(() -> helper.assertTrue(TestDoctor.visits(guard) && atInfirmary(helper, guard),
                        "Back at the Infirmary: " + where(helper, guard)))
                .thenExecute(() -> {
                    civilian.discard();
                    ServiceGameTests.cleanUp(helper.getLevel(), scene, doctor);
                })
                .thenSucceed();
    }
}
