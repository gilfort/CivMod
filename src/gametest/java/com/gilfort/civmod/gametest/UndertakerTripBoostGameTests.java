package com.gilfort.civmod.gametest;

import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.job.SettlerWork;
import com.gilfort.civmod.job.TestUndertaker;
import com.gilfort.civmod.npc.Corpse;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.npc.CorpseRules;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the speed and the extra hearts of an Undertaker on its trip to a dead settler (vault {@code Jobs/Undertaker.md},
 * spec #400, ticket #409). The expected numbers are the ones of the spec: skill 1 gives +10 % speed and 4 hearts, skill 100 gives
 * +40 % and 10 hearts; a heart is 2 points of health. All tests run in {@code civmod:undertaker_quick} (a short ceremony) except the
 * one about the end of the window.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class UndertakerTripBoostGameTests {

    private static final BlockPos NEAR = new BlockPos(6, 1, 5);
    private static final BlockPos FAR = new BlockPos(13, 1, 7);
    private static final double BASE_SPEED = 0.5;
    private static final double SPEED_AT_SKILL_1 = 0.55;
    private static final double SPEED_AT_SKILL_100 = 0.7;
    private static final float POINTS_AT_SKILL_1 = 8.0F;
    private static final float POINTS_AT_SKILL_100 = 20.0F;
    private static final double SPEED_EPSILON = 1e-6;
    private static final float HIT_POINTS = 4.0F;
    private static final float BIG_HIT_POINTS = 12.0F;
    private static final double SEARCH_RANGE = 18.0;
    private static final int TOTEMS = 2;
    private static final int TOP_LEVEL = 5;
    private static final int TOP_SKILL = 100;
    private static final int FLIGHT_TICKS = 20;
    private static final int HIT_PAUSE_TICKS = 30;
    private static final BlockPos ZOMBIE_AT = new BlockPos(5, 1, 1);

    private UndertakerTripBoostGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "undertaker_boost_lasts_from_the_fetch_to_the_end_of_the_carry", UndertakerTripBoostGameTests::wholeTrip);
            TestFunctions.register(helper, "undertaker_boost_grows_with_the_skill", UndertakerTripBoostGameTests::growsWithTheSkill);
            TestFunctions.register(helper, "undertaker_boost_hearts_take_the_hits", UndertakerTripBoostGameTests::heartsTakeTheHits);
            TestFunctions.register(helper, "undertaker_boost_stays_through_a_flight", UndertakerTripBoostGameTests::staysThroughAFlight);
            TestFunctions.register(helper, "undertaker_boost_ends_with_the_mortuary", UndertakerTripBoostGameTests::endsWithTheMortuary);
            TestFunctions.register(helper, "undertaker_boost_ends_at_its_death", UndertakerTripBoostGameTests::endsAtItsDeath);
            TestFunctions.register(helper, "undertaker_boost_ends_when_homeless", UndertakerTripBoostGameTests::endsWhenHomeless);
            TestFunctions.register(helper, "undertaker_boost_ends_with_the_job_on_the_way", UndertakerTripBoostGameTests::endsWithTheJob);
            TestFunctions.register(helper, "undertaker_boost_ends_without_a_totem_on_the_way", UndertakerTripBoostGameTests::endsWithoutATotem);
            TestFunctions.register(helper, "undertaker_boost_ends_with_the_window", UndertakerTripBoostGameTests::endsWithTheWindow);
            TestFunctions.register(helper, "undertaker_boost_does_not_stay_after_a_reload", UndertakerTripBoostGameTests::notAfterAReload);
            TestFunctions.register(helper, "undertaker_boost_goes_on_after_a_reload_with_a_carry", UndertakerTripBoostGameTests::goesOnAfterAReload);
        });
    }

    // ---------------------------------------------------------------- fixtures

    /** A Mortuary with its Undertaker and a dead settler. */
    private record Fixture(ServiceGameTests.Scene scene, Settler undertaker, BlockPos mortuary, float maxHealth) {

        ServerLevel level() {
            return (ServerLevel) undertaker.level();
        }

        Container storage() {
            return (Container) level().getBlockEntity(mortuary);
        }

        void cleanUp(GameTestHelper helper) {
            ServerLevel level = level();
            scene.performer().discard();
            AABB around = new AABB(mortuary).inflate(SEARCH_RANGE);
            level.getEntitiesOfClass(Settler.class, around).forEach(Settler::discard);
            level.getEntitiesOfClass(Corpse.class, around).forEach(Corpse::discard);
            level.getEntitiesOfClass(ItemEntity.class, around).forEach(ItemEntity::discard);
            level.getEntitiesOfClass(Zombie.class, around).forEach(Zombie::discard);
            helper.succeed();
        }
    }

    private static Fixture fixture(GameTestHelper helper, BlockPos corpseAt, int mortuaryLevel, int skill) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("mortuary"), CivMod.id("undertaker"));
        BlockPos mortuary = helper.absolutePos(ServiceGameTests.JOB_BLOCK);
        if (mortuaryLevel > 1) {
            SettlementWorld.setLevel(level, mortuary, mortuaryLevel);
        }
        Settler undertaker = scene.performer();
        undertaker.getSkills().set(ModJobs.UNDERTAKER.get(), new SettlerSkills.Skill(skill, 0));
        Container storage = (Container) level.getBlockEntity(mortuary);
        for (int slot = 0; slot < TOTEMS; slot++) {
            storage.setItem(slot, new ItemStack(Items.TOTEM_OF_UNDYING));
        }
        Settler victim = ServiceGameTests.settler(helper, scene.settlement(), Vec3.atBottomCenterOf(helper.absolutePos(corpseAt)),
                "Victim", true);
        victim.setNoAi(true);
        victim.kill(level);
        return new Fixture(scene, undertaker, mortuary, undertaker.getMaxHealth());
    }

    private static Fixture fixture(GameTestHelper helper, BlockPos corpseAt) {
        return fixture(helper, corpseAt, 1, 1);
    }

    private static void decide(Settler undertaker) {
        undertaker.getWork().decideNow((ServerLevel) undertaker.level());
    }

    private static double speed(Settler settler) {
        return settler.getAttributeValue(Attributes.MOVEMENT_SPEED);
    }

    private static boolean speedIs(Settler settler, double expected) {
        return Math.abs(speed(settler) - expected) < SPEED_EPSILON;
    }

    private static boolean boosted(Settler settler) {
        return speed(settler) > BASE_SPEED + SPEED_EPSILON;
    }

    private static String describe(Settler settler) {
        return "speed " + speed(settler) + ", absorption " + settler.getAbsorptionAmount() + " of " + settler.getMaxAbsorption();
    }

    /** Nothing is left of a trip: the normal speed, no room for extra hearts, no extra hearts. */
    private static void assertNoBoost(GameTestHelper helper, Settler settler, String when) {
        helper.assertTrue(speedIs(settler, BASE_SPEED), "Normal speed " + when + ": " + describe(settler));
        helper.assertTrue(settler.getAbsorptionAmount() == 0.0F && settler.getMaxAbsorption() == 0.0F, "No extra hearts " + when + ": " + describe(settler));
    }

    /** The bonus is there: the speed and the room for the extra hearts; how many of them are left is up to the caller. */
    private static void assertBoost(GameTestHelper helper, Settler settler, double speed, float points, String when) {
        helper.assertTrue(speedIs(settler, speed), "Speed " + speed + " " + when + ": " + describe(settler));
        helper.assertTrue(settler.getMaxAbsorption() == points, "Room for extra hearts " + points + " " + when + ": " + describe(settler));
    }

    private static CompoundTag save(ServerLevel level, Settler settler) {
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        settler.saveWithoutId(output);
        return output.buildResult();
    }

    /** A settler as the game loads it from a save; it is never added to the level. */
    private static Settler reload(ServerLevel level, CompoundTag tag) {
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.LOAD);
        settler.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        return settler;
    }

    // ---------------------------------------------------------------- the trip

    /**
     * The whole trip: normal before it, the bonus from the start of the walk to the corpse, through the pick-up and the carry, not
     * filled again on the way, and gone when the settler stands up.
     */
    private static void wholeTrip(GameTestHelper helper) {
        Fixture fixture = fixture(helper, FAR);
        Settler undertaker = fixture.undertaker();
        float[] hearts = new float[1];
        assertNoBoost(helper, undertaker, "before the trip");
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.fetching(undertaker), "On its way"))
                .thenExecute(() -> {
                    assertBoost(helper, undertaker, SPEED_AT_SKILL_1, POINTS_AT_SKILL_1, "on the way to the corpse");
                    helper.assertTrue(undertaker.getAbsorptionAmount() == POINTS_AT_SKILL_1, "The hearts start full: " + describe(undertaker));
                    // Lost hearts are not given back on the way.
                    undertaker.setAbsorptionAmount(5.0F);
                })
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.carrying(undertaker), "It carries the dead settler"))
                .thenExecute(() -> {
                    hearts[0] = undertaker.getAbsorptionAmount();
                    helper.assertTrue(hearts[0] == 5.0F, "Not refilled at the pick-up: " + describe(undertaker));
                    helper.assertTrue(speedIs(undertaker, SPEED_AT_SKILL_1) && undertaker.getMaxAbsorption() == POINTS_AT_SKILL_1,
                            "Still the bonus while it carries: " + describe(undertaker));
                })
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.ceremonyStart(undertaker) != -1L, "The ceremony starts at the Mortuary"))
                .thenExecute(() -> helper.assertTrue(speedIs(undertaker, SPEED_AT_SKILL_1) && undertaker.getAbsorptionAmount() == hearts[0],
                        "Still the bonus at the ceremony: " + describe(undertaker)))
                .thenWaitUntil(() -> helper.assertFalse(TestUndertaker.carrying(undertaker), "The carry is over"))
                .thenExecute(() -> {
                    assertNoBoost(helper, undertaker, "after the carry");
                    helper.assertTrue(undertaker.getMaxHealth() == fixture.maxHealth(), "The maximum health never changes: " + undertaker.getMaxHealth());
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /** The level of the bonus is the skill of the settler, from the data pack: +10 % and 4 hearts at 1, +40 % and 10 hearts at 100. */
    private static void growsWithTheSkill(GameTestHelper helper) {
        Fixture fixture = fixture(helper, FAR, TOP_LEVEL, TOP_SKILL);
        Settler undertaker = fixture.undertaker();
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.fetching(undertaker), "On its way"))
                .thenExecute(() -> {
                    assertBoost(helper, undertaker, SPEED_AT_SKILL_100, POINTS_AT_SKILL_100, "at skill 100");
                    helper.assertTrue(undertaker.getAbsorptionAmount() == POINTS_AT_SKILL_100, "The hearts start full: " + describe(undertaker));
                    helper.assertTrue(undertaker.getMaxHealth() == fixture.maxHealth(), "The maximum health does not change: " + undertaker.getMaxHealth());
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /**
     * The extra hearts work like Absorption: a hit that fits into them leaves the health as it is, and a hit that is bigger takes
     * only what is left over. The settler's own damage rules apply to a mob's attack.
     */
    private static void heartsTakeTheHits(GameTestHelper helper) {
        Fixture fixture = fixture(helper, FAR);
        Settler undertaker = fixture.undertaker();
        ServerLevel level = fixture.level();
        Zombie[] zombie = new Zombie[1];
        float[] health = new float[1];
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.fetching(undertaker), "On its way"))
                .thenExecute(() -> {
                    zombie[0] = helper.spawn(EntityTypes.ZOMBIE, ZOMBIE_AT);
                    zombie[0].setNoAi(true);
                    health[0] = undertaker.getHealth();
                    undertaker.hurtServer(level, level.damageSources().mobAttack(zombie[0]), HIT_POINTS);
                    helper.assertTrue(undertaker.getHealth() == health[0], "The hearts take the hit, the health stays: " + undertaker.getHealth());
                    helper.assertTrue(undertaker.getAbsorptionAmount() == POINTS_AT_SKILL_1 - HIT_POINTS,
                            "The hearts are used: " + describe(undertaker));
                })
                // The settler is hit again only after the short time in which a hit does not count twice.
                .thenIdle(HIT_PAUSE_TICKS)
                .thenExecute(() -> {
                    undertaker.hurtServer(level, level.damageSources().mobAttack(zombie[0]), BIG_HIT_POINTS);
                    helper.assertTrue(undertaker.getAbsorptionAmount() == 0.0F, "The hearts are gone: " + describe(undertaker));
                    helper.assertTrue(undertaker.getHealth() == health[0] - (BIG_HIT_POINTS - (POINTS_AT_SKILL_1 - HIT_POINTS)),
                            "Only the rest of the hit hurts: " + undertaker.getHealth());
                    helper.assertTrue(undertaker.getMaxHealth() == fixture.maxHealth(), "The maximum health does not change");
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /** A flight does not end the trip: the Undertaker keeps the bonus while it flees with the dead settler. */
    private static void staysThroughAFlight(GameTestHelper helper) {
        Fixture fixture = fixture(helper, NEAR);
        Settler undertaker = fixture.undertaker();
        ServerLevel level = fixture.level();
        Zombie[] zombie = new Zombie[1];
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.carrying(undertaker), "It carries the dead settler"))
                .thenExecute(() -> {
                    zombie[0] = helper.spawn(EntityTypes.ZOMBIE, ZOMBIE_AT);
                    zombie[0].setNoAi(true);
                    zombie[0].setTarget(undertaker);
                    undertaker.getFlight().threatenedBy(zombie[0]);
                })
                .thenExecuteFor(FLIGHT_TICKS, () -> {
                    helper.assertTrue(undertaker.getFlight().holdsSettler(level.getGameTime()), "It flees");
                    helper.assertTrue(speedIs(undertaker, SPEED_AT_SKILL_1) && undertaker.getMaxAbsorption() == POINTS_AT_SKILL_1,
                            "It keeps the bonus on its flight: " + describe(undertaker));
                })
                .thenExecute(() -> {
                    zombie[0].setTarget(null);
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    // ---------------------------------------------------------------- the ways a trip breaks off

    /** What a test does to break the trip off; afterwards nothing of the bonus is left. */
    private static void breaksOff(GameTestHelper helper, BlockPos corpseAt, boolean carrying, Consumer<Fixture> cause) {
        Fixture fixture = fixture(helper, corpseAt);
        Settler undertaker = fixture.undertaker();
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(carrying ? TestUndertaker.carrying(undertaker) : TestUndertaker.fetching(undertaker),
                        "Under way"))
                .thenExecute(() -> {
                    assertBoost(helper, undertaker, SPEED_AT_SKILL_1, POINTS_AT_SKILL_1, "under way");
                    cause.accept(fixture);
                })
                .thenWaitUntil(() -> helper.assertFalse(boosted(undertaker), "The speed bonus is gone: " + describe(undertaker)))
                .thenExecute(() -> {
                    assertNoBoost(helper, undertaker, "after the trip broke off");
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    private static void endsWithTheMortuary(GameTestHelper helper) {
        breaksOff(helper, NEAR, true, fixture -> fixture.level().destroyBlock(fixture.mortuary(), false));
    }

    private static void endsAtItsDeath(GameTestHelper helper) {
        breaksOff(helper, NEAR, true, fixture -> fixture.undertaker().kill(fixture.level()));
    }

    private static void endsWhenHomeless(GameTestHelper helper) {
        breaksOff(helper, NEAR, true, fixture -> fixture.undertaker().becomeHomeless());
    }

    private static void endsWithTheJob(GameTestHelper helper) {
        breaksOff(helper, FAR, false, fixture -> SettlementWorld.unassign(fixture.level(), fixture.mortuary(), fixture.undertaker()));
    }

    /** The Totem is taken out of the storage on the way to the corpse: the Undertaker turns back at its next decision. */
    private static void endsWithoutATotem(GameTestHelper helper) {
        breaksOff(helper, FAR, false, fixture -> {
            for (int slot = 0; slot < fixture.storage().getContainerSize(); slot++) {
                fixture.storage().setItem(slot, ItemStack.EMPTY);
            }
            decide(fixture.undertaker());
        });
    }

    /** The window of the dead settler ends while it is carried. The clock is moved by hand, so the test has an environment of its own. */
    private static void endsWithTheWindow(GameTestHelper helper) {
        Fixture fixture = fixture(helper, FAR);
        Settler undertaker = fixture.undertaker();
        ServerLevel level = fixture.level();
        long clockBefore = level.getOverworldClockTime();
        long overTheWindow = (CorpseRules.get().windowDays() + 2L) * DayClock.DAY_TICKS;
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.carrying(undertaker), "It carries the dead settler"))
                .thenExecute(() -> {
                    assertBoost(helper, undertaker, SPEED_AT_SKILL_1, POINTS_AT_SKILL_1, "while it carries");
                    level.getServer().clockManager().setTotalTicks(level.registryAccess().getOrThrow(WorldClocks.OVERWORLD), clockBefore + overTheWindow);
                })
                .thenWaitUntil(() -> helper.assertFalse(TestUndertaker.carrying(undertaker), "The carry ends"))
                .thenExecute(() -> {
                    level.getServer().clockManager().setTotalTicks(level.registryAccess().getOrThrow(WorldClocks.OVERWORLD), clockBefore);
                    assertNoBoost(helper, undertaker, "after the window");
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    // ---------------------------------------------------------------- a restart

    /**
     * Nothing stays after a reload without a trip: the save of an Undertaker on its way to a corpse (the trip is not saved) holds
     * hearts but no room for them, and the loaded settler has neither.
     */
    private static void notAfterAReload(GameTestHelper helper) {
        Fixture fixture = fixture(helper, FAR);
        Settler undertaker = fixture.undertaker();
        ServerLevel level = fixture.level();
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.fetching(undertaker), "On its way"))
                .thenExecute(() -> {
                    assertBoost(helper, undertaker, SPEED_AT_SKILL_1, POINTS_AT_SKILL_1, "on the way");
                    CompoundTag saved = save(level, undertaker);
                    helper.assertTrue(saved.getFloatOr("AbsorptionAmount", 0.0F) == POINTS_AT_SKILL_1, "The save holds the hearts: " + saved);
                    Settler loaded = reload(level, saved);
                    assertNoBoost(helper, loaded, "after a reload without a trip");
                    // The same settler, restored from its own work state while it lives on: nothing stays either.
                    undertaker.getWork().restore(undertaker.getWork().snapshot());
                    assertNoBoost(helper, undertaker, "after the work state is restored without a carry");
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /**
     * A trip with a carry goes on after a reload: the bonus is back with the first decision, and the hearts that were left stay as
     * they were, they are not filled again.
     */
    private static void goesOnAfterAReload(GameTestHelper helper) {
        Fixture fixture = fixture(helper, NEAR);
        Settler undertaker = fixture.undertaker();
        ServerLevel level = fixture.level();
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.carrying(undertaker), "It carries the dead settler"))
                .thenExecute(() -> {
                    // Its skill has grown with the EXP of the pick-up; the bonus of this trip was the one of skill 1.
                    undertaker.getSkills().set(ModJobs.UNDERTAKER.get(), new SettlerSkills.Skill(1, 0));
                    undertaker.setAbsorptionAmount(3.0F);
                    Settler loaded = reload(level, save(level, undertaker));
                    helper.assertTrue(TestUndertaker.carrying(loaded), "The loaded settler carries on");
                    TestUndertaker.holdsDecision(level, loaded);
                    assertBoost(helper, loaded, SPEED_AT_SKILL_1, POINTS_AT_SKILL_1, "after the first decision");
                    helper.assertTrue(loaded.getAbsorptionAmount() == 3.0F, "Not filled again: " + describe(loaded));
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }
}
