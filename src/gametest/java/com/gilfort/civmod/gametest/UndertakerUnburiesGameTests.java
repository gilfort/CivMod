package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.chronicle.DiaryEntry;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.SettlerWork;
import com.gilfort.civmod.job.TestUndertaker;
import com.gilfort.civmod.npc.Burial;
import com.gilfort.civmod.npc.FallenSettler;
import com.gilfort.civmod.npc.Graves;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.DeadEntry;
import com.gilfort.civmod.settlement.DeadState;
import com.gilfort.civmod.settlement.GraveSpots;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.npc.CorpseRules;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the Undertaker's visit to a grave (vault {@code Jobs/Undertaker.md}, spec #400, ticket #408): with a Totem in its
 * Mortuary and no corpse to fetch it walks to the oldest grave of its settlement whose window runs, holds the ceremony there and
 * revives the settler in it. Tests with a short ceremony or a sure chance to keep the Totem run in the environments
 * {@code civmod:undertaker_quick} and {@code civmod:undertaker_keeps} ({@link UndertakerNumbersEnvironment}); the test that reaches
 * past the end of the work day has an environment of its own.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class UndertakerUnburiesGameTests {

    private static final String REVIVED_LINE = "civmod.settler.revived";
    private static final String NEAR_DEATH_TYPE = "near_death";
    private static final String UNDERTAKER_NAME = "Performer";
    /** Graves: one near the Mortuary and one farther out. */
    private static final BlockPos GRAVE_NEAR = new BlockPos(4, 1, 6);
    private static final BlockPos GRAVE_FAR = new BlockPos(12, 1, 7);
    private static final BlockPos SECOND_MORTUARY = new BlockPos(12, 1, 1);
    /** A grave spot, the floor block of a Gravestone that could stand above it. */
    private static final BlockPos SPOT = new BlockPos(4, 0, 4);
    /** Where no chunk is loaded. */
    private static final BlockPos UNLOADED = new BlockPos(100_000, 64, 100_000);
    private static final BlockPos ENCLOSED = new BlockPos(10, 1, 4);
    private static final int ENCLOSURE_FIRST_X = 8;
    private static final int ENCLOSURE_LAST_X = 12;
    private static final int ENCLOSURE_FIRST_Z = 2;
    private static final int ENCLOSURE_LAST_Z = 6;
    private static final int ENCLOSURE_HEIGHT = 4;
    private static final int BEYOND_BORDER_BLOCKS = 80;
    private static final int STEP_BLOCKS = 8;
    private static final int TOTEMS = 2;
    private static final double BASE_SPEED = 0.5;
    private static final double SPEED_EPSILON = 1e-6;
    private static final double STANDS_NEAR_BLOCKS = 2.0;
    private static final double FAR_FROM_THE_GRAVE_BLOCKS = 4.0;
    private static final float REVIVED_HEALTH = 1.0F;
    private static final long AFTER_WORK_TICKS = 100L;

    private UndertakerUnburiesGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "undertaker_unburies_revives_the_buried_settler", UndertakerUnburiesGameTests::revives);
            TestFunctions.register(helper, "undertaker_unburies_totem_is_used_up", UndertakerUnburiesGameTests::totemIsUsedUp);
            TestFunctions.register(helper, "undertaker_unburies_totem_is_kept_by_skill", UndertakerUnburiesGameTests::totemIsKept);
            TestFunctions.register(helper, "undertaker_unburies_needs_a_totem", UndertakerUnburiesGameTests::needsATotem);
            TestFunctions.register(helper, "undertaker_unburies_no_grave_when_the_corpse_is_let_go_without_a_totem",
                    UndertakerUnburiesGameTests::noGraveWithoutTheTotem);
            TestFunctions.register(helper, "undertaker_unburies_stops_when_the_totem_is_gone", UndertakerUnburiesGameTests::stopsWithoutTheTotem);
            TestFunctions.register(helper, "undertaker_unburies_takes_the_oldest_grave", UndertakerUnburiesGameTests::takesTheOldest);
            TestFunctions.register(helper, "undertaker_unburies_corpse_before_grave", UndertakerUnburiesGameTests::corpseFirst);
            TestFunctions.register(helper, "undertaker_unburies_ignores_an_expired_grave", UndertakerUnburiesGameTests::ignoresAnExpiredGrave);
            TestFunctions.register(helper, "undertaker_unburies_two_undertakers_never_share_a_grave", UndertakerUnburiesGameTests::oneGraveOneUndertaker);
            TestFunctions.register(helper, "undertaker_unburies_two_undertakers_share_two_graves", UndertakerUnburiesGameTests::twoUndertakersTwoGraves);
            TestFunctions.register(helper, "undertaker_unburies_ignores_a_stale_claim", UndertakerUnburiesGameTests::ignoresAStaleClaim);
            TestFunctions.register(helper, "undertaker_unburies_ignores_the_claim_of_an_undertaker_that_is_not_on_its_way",
                    UndertakerUnburiesGameTests::ignoresAClaimLeftBehind);
            TestFunctions.register(helper, "undertaker_unburies_range_past_the_border", UndertakerUnburiesGameTests::rangePastTheBorder);
            TestFunctions.register(helper, "undertaker_unburies_leaves_a_grave_it_cannot_reach", UndertakerUnburiesGameTests::cannotReach);
            TestFunctions.register(helper, "undertaker_unburies_flight_restarts_the_ceremony", UndertakerUnburiesGameTests::flightRestarts);
            TestFunctions.register(helper, "undertaker_unburies_starts_over_after_a_restart", UndertakerUnburiesGameTests::startsOverAfterARestart);
            TestFunctions.register(helper, "undertaker_unburies_ceremony_goes_on_past_the_end_of_work", UndertakerUnburiesGameTests::goesOnPastTheEndOfWork);
            TestFunctions.register(helper, "undertaker_unburies_claim_released_with_the_mortuary", UndertakerUnburiesGameTests::releasedWithTheMortuary);
            TestFunctions.register(helper, "undertaker_unburies_claim_released_at_its_death", UndertakerUnburiesGameTests::releasedAtItsDeath);
            TestFunctions.register(helper, "undertaker_unburies_claim_released_with_the_job", UndertakerUnburiesGameTests::releasedWithTheJob);
            TestFunctions.register(helper, "undertaker_unburies_claim_released_when_homeless", UndertakerUnburiesGameTests::releasedWhenHomeless);
        });
    }

    // ---------------------------------------------------------------- fixtures

    /** The dead settler of {@code victim} lies in a Gravestone at {@code at}, as the Undertaker leaves it, without gear. */
    private static void bury(GameTestHelper helper, UndertakerFetchGameTests.Fixture fixture, UndertakerFetchGameTests.Victim victim, BlockPos at) {
        FallenSettler dead = victim.corpse().fallen().orElseThrow();
        helper.assertTrue(Burial.bury(fixture.level(), dead.withoutGear(), fixture.mortuary(), helper.absolutePos(at), Direction.EAST),
                "The Gravestone is put in place");
        // The Undertaker took the corpse away before it buried the settler.
        victim.corpse().discard();
    }

    /** A Mortuary with an Undertaker and {@code totems} Totems, and a settler of the settlement buried at {@link #GRAVE_NEAR}. */
    private static UndertakerFetchGameTests.Fixture buried(GameTestHelper helper, int totems) {
        UndertakerFetchGameTests.Fixture fixture = UndertakerFetchGameTests.fixture(helper, UndertakerFetchGameTests.NEAR, totems);
        bury(helper, fixture, fixture.victim(), GRAVE_NEAR);
        return fixture;
    }

    /** Another member of the settlement dies and is buried at {@code at}. */
    private static UndertakerFetchGameTests.Victim buryAnother(GameTestHelper helper, UndertakerFetchGameTests.Fixture fixture, BlockPos at) {
        UndertakerFetchGameTests.Victim other = UndertakerFetchGameTests.die(helper, fixture.scene(), UndertakerFetchGameTests.FAR);
        bury(helper, fixture, other, at);
        return other;
    }

    private static void changeEntry(UndertakerFetchGameTests.Fixture fixture, UndertakerFetchGameTests.Victim victim,
            java.util.function.UnaryOperator<DeadEntry> change) {
        UndertakerFetchGameTests.changeEntry(fixture.level(), fixture.settlement(), victim.id(), change);
    }

    private static DeadEntry deathDay(DeadEntry entry, long day) {
        return new DeadEntry(entry.settler(), entry.name(), entry.pos(), entry.state(), day, entry.endDay(), entry.cause(), entry.claim());
    }

    private static DeadEntry at(DeadEntry entry, BlockPos pos) {
        return new DeadEntry(entry.settler(), entry.name(), pos, entry.state(), entry.deathDay(), entry.endDay(), entry.cause(), entry.claim());
    }

    private static DeadEntry claimedBy(DeadEntry entry, UUID claim) {
        return new DeadEntry(entry.settler(), entry.name(), entry.pos(), entry.state(), entry.deathDay(), entry.endDay(), entry.cause(),
                Optional.of(claim));
    }

    private static void decide(Settler undertaker) {
        UndertakerFetchGameTests.decide(undertaker);
    }

    private static boolean visiting(Settler undertaker) {
        return TestUndertaker.visiting(undertaker);
    }

    private static boolean stoneStands(GameTestHelper helper, BlockPos at) {
        return helper.getLevel().getBlockState(helper.absolutePos(at)).is(ModBlocks.GRAVESTONE.get());
    }

    private static Optional<UUID> claimOf(UndertakerFetchGameTests.Fixture fixture, UndertakerFetchGameTests.Victim victim) {
        return fixture.entry(victim).flatMap(DeadEntry::claim);
    }

    private static boolean noBonus(Settler undertaker) {
        return Math.abs(undertaker.getAttributeValue(Attributes.MOVEMENT_SPEED) - BASE_SPEED) < SPEED_EPSILON
                && undertaker.getMaxAbsorption() == 0.0F && undertaker.getAbsorptionAmount() == 0.0F;
    }

    private static String describeBonus(Settler undertaker) {
        return "speed " + undertaker.getAttributeValue(Attributes.MOVEMENT_SPEED) + ", absorption " + undertaker.getAbsorptionAmount() + " of "
                + undertaker.getMaxAbsorption();
    }

    /** What a test does at its end: the Gravestones that still stand go, then the settlers, corpses and items around the Mortuary. */
    private static void finish(GameTestHelper helper, UndertakerFetchGameTests.Fixture fixture, Settler... others) {
        ServerLevel level = fixture.level();
        for (BlockPos grave : List.of(GRAVE_NEAR, GRAVE_FAR, ENCLOSED)) {
            BlockPos absolute = helper.absolutePos(grave);
            if (level.getBlockState(absolute).is(ModBlocks.GRAVESTONE.get())) {
                level.removeBlock(absolute, false);
            }
        }
        fixture.cleanUp(helper, others);
    }

    private static boolean revivedLineNamesTheUndertaker(List<net.minecraft.network.chat.Component> heard) {
        return heard.stream().anyMatch(message -> message.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents contents
                && contents.getKey().equals(REVIVED_LINE) && contents.getArgs().length == 2
                && String.valueOf(contents.getArgs()[1] instanceof net.minecraft.network.chat.Component name ? name.getString() : contents.getArgs()[1])
                        .equals(UNDERTAKER_NAME));
    }

    /**
     * The buried settler stands where its Gravestone stood, with 1 health, its past and a diary entry that names the Undertaker, and
     * without the gear it had; the Gravestone is gone without a drop, the settler is off the record, the spot is open again, and the
     * players near it read who did it.
     */
    private static void assertRevived(GameTestHelper helper, UndertakerFetchGameTests.Fixture fixture, UndertakerFetchGameTests.Victim victim,
            BlockPos grave) {
        Settler revived = fixture.living(victim).orElseThrow(() -> helper.assertionException("The settler lives again"));
        BlockPos stone = helper.absolutePos(grave);
        helper.assertTrue(revived.position().distanceTo(Vec3.atBottomCenterOf(stone)) <= STANDS_NEAR_BLOCKS,
                "It stands where the stone was: " + revived.position());
        helper.assertTrue(revived.getHealth() == REVIVED_HEALTH, "1 health: " + revived.getHealth());
        List<DiaryEntry> diary = new ArrayList<>(victim.diary());
        diary.add(new DiaryEntry(CivMod.id(NEAR_DEATH_TYPE), List.of(UNDERTAKER_NAME), DayClock.day(fixture.level())));
        CorpseGameTests.assertPast(helper, revived, diary);
        helper.assertTrue(revived.getInventory().getItems().stream().allMatch(ItemStack::isEmpty), "Without its former gear");
        helper.assertTrue(fixture.level().getBlockState(stone).isAir(), "The Gravestone is gone");
        helper.assertTrue(fixture.entry(victim).isEmpty(), "Off the record of the dead: " + fixture.entry(victim));
        helper.assertTrue(GraveSpots.openSpots(SettlementData.get(fixture.level()), fixture.mortuary()).stream()
                .anyMatch(spot -> spot.pos().equals(stone.below())), "The spot is open again");
        helper.assertTrue(revivedLineNamesTheUndertaker(fixture.heard()), "The chat line names the Undertaker: " + fixture.heard());
    }

    // ---------------------------------------------------------------- the visit

    /**
     * The whole way with the real numbers: the Undertaker walks to the grave on its own legs, claims it, has no speed bonus and no extra
     * hearts, shows its own status, holds the ceremony for 30 seconds, then the buried settler stands up and the Undertaker earns the
     * EXP of one revival.
     */
    private static void revives(GameTestHelper helper) {
        UndertakerFetchGameTests.Fixture fixture = buried(helper, TOTEMS);
        Settler undertaker = fixture.undertaker();
        ServerLevel level = fixture.level();
        UndertakerFetchGameTests.Victim victim = fixture.victim();
        long[] ceremony = {UndertakerFetchGameTests.NO_CEREMONY};
        helper.startSequence()
                .thenExecute(() -> {
                    helper.assertTrue(fixture.entry().filter(entry -> entry.state() == DeadState.GRAVE).isPresent(), "A grave on the record");
                    decide(undertaker);
                })
                .thenWaitUntil(() -> helper.assertTrue(visiting(undertaker) && fixture.status() == JobStatus.GOING_TO_A_GRAVE,
                        "On its way: " + fixture.status()))
                .thenExecute(() -> {
                    helper.assertTrue(claimOf(fixture, victim).equals(Optional.of(undertaker.getUUID())), "The grave is claimed");
                    helper.assertFalse(TestUndertaker.fetching(undertaker) || TestUndertaker.carrying(undertaker), "Neither a fetch nor a carry");
                    helper.assertTrue(noBonus(undertaker), "No speed bonus and no extra hearts on the walk: " + describeBonus(undertaker));
                    helper.assertFalse(TestUndertaker.teleportsWhenStuck(undertaker), "It is never teleported to a grave");
                    helper.assertTrue(stoneStands(helper, GRAVE_NEAR), "The Gravestone stands until the ceremony is over");
                })
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.ceremonyStart(undertaker) != UndertakerFetchGameTests.NO_CEREMONY,
                        "The ceremony starts"))
                .thenExecute(() -> {
                    ceremony[0] = TestUndertaker.ceremonyStart(undertaker);
                    helper.assertTrue(fixture.status() == JobStatus.REVIVING, "Its own status: " + fixture.status());
                    helper.assertFalse(TestUndertaker.interruptible(level, undertaker), "No conversation meanwhile");
                    helper.assertTrue(noBonus(undertaker), "No bonus at the grave either: " + describeBonus(undertaker));
                })
                .thenWaitUntil(() -> helper.assertTrue(fixture.living().isPresent(), "The settler stands up"))
                .thenExecute(() -> {
                    helper.assertTrue(level.getGameTime() - ceremony[0] >= UndertakerFetchGameTests.CEREMONY_TICKS,
                            "After 30 seconds: " + (level.getGameTime() - ceremony[0]));
                    helper.assertFalse(visiting(undertaker), "The visit is over");
                    assertRevived(helper, fixture, victim, GRAVE_NEAR);
                    helper.assertTrue(DoctorTreatmentGameTests.totalExp(undertaker, ModJobs.UNDERTAKER.get()) == UndertakerFetchGameTests.EXP_PER_STEP,
                            "100 EXP per Mortuary level for the revival: " + DoctorTreatmentGameTests.totalExp(undertaker, ModJobs.UNDERTAKER.get()));
                    finish(helper, fixture);
                })
                .thenSucceed();
    }

    /** With a chance of 0 the Totem is used up. */
    private static void totemIsUsedUp(GameTestHelper helper) {
        UndertakerFetchGameTests.Fixture fixture = buried(helper, TOTEMS);
        helper.startSequence()
                .thenExecute(() -> decide(fixture.undertaker()))
                .thenWaitUntil(() -> helper.assertTrue(fixture.living().isPresent(), "The settler stands up"))
                .thenExecute(() -> {
                    helper.assertTrue(fixture.storage().countItem(Items.TOTEM_OF_UNDYING) == TOTEMS - 1,
                            "One Totem is used up: " + fixture.storage().countItem(Items.TOTEM_OF_UNDYING));
                    assertRevived(helper, fixture, fixture.victim(), GRAVE_NEAR);
                    finish(helper, fixture);
                })
                .thenSucceed();
    }

    /** With a chance of 100 the Undertaker keeps the Totem. */
    private static void totemIsKept(GameTestHelper helper) {
        UndertakerFetchGameTests.Fixture fixture = buried(helper, TOTEMS);
        helper.startSequence()
                .thenExecute(() -> decide(fixture.undertaker()))
                .thenWaitUntil(() -> helper.assertTrue(fixture.living().isPresent(), "The settler stands up"))
                .thenExecute(() -> {
                    helper.assertTrue(fixture.storage().countItem(Items.TOTEM_OF_UNDYING) == TOTEMS,
                            "The Totem is kept: " + fixture.storage().countItem(Items.TOTEM_OF_UNDYING));
                    finish(helper, fixture);
                })
                .thenSucceed();
    }

    /** Without a Totem in the storage the grave is left alone; a Totem in the storage sends the Undertaker. */
    private static void needsATotem(GameTestHelper helper) {
        UndertakerFetchGameTests.Fixture fixture = buried(helper, 0);
        Settler undertaker = fixture.undertaker();
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenIdle(120)
                .thenExecute(() -> {
                    helper.assertFalse(visiting(undertaker), "It does not walk to the grave");
                    helper.assertTrue(claimOf(fixture, fixture.victim()).isEmpty(), "Not claimed: " + fixture.entry());
                    helper.assertTrue(stoneStands(helper, GRAVE_NEAR), "The Gravestone stands");
                    helper.assertTrue(TestUndertaker.teleportsWhenStuck(undertaker), "A settler with nothing to visit is teleported as any other");
                    fixture.storage().setItem(0, new ItemStack(Items.TOTEM_OF_UNDYING));
                    decide(undertaker);
                })
                .thenWaitUntil(() -> helper.assertTrue(fixture.living().isPresent(), "With a Totem it walks to the grave and revives"))
                .thenExecute(() -> finish(helper, fixture))
                .thenSucceed();
    }

    /** The Totem is taken out of the storage on the way: the Undertaker stops, gives the grave back and the stone stays. */
    private static void stopsWithoutTheTotem(GameTestHelper helper) {
        UndertakerFetchGameTests.Fixture fixture = buried(helper, 1);
        Settler undertaker = fixture.undertaker();
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(visiting(undertaker), "On its way"))
                .thenExecute(() -> {
                    fixture.storage().setItem(0, ItemStack.EMPTY);
                    decide(undertaker);
                })
                .thenExecuteFor(40, () -> {
                    helper.assertFalse(visiting(undertaker), "It does not go on without a Totem");
                    helper.assertTrue(claimOf(fixture, fixture.victim()).isEmpty(), "The grave is free again: " + fixture.entry());
                    helper.assertTrue(stoneStands(helper, GRAVE_NEAR) && fixture.living().isEmpty(), "Nobody was revived");
                })
                .thenExecute(() -> finish(helper, fixture))
                .thenSucceed();
    }

    /**
     * Without a Totem the Undertaker may still go for a corpse, to bury it. When that corpse is no longer wanted on the way, it does not
     * turn to the grave instead: the walk to a grave is for a Totem.
     */
    private static void noGraveWithoutTheTotem(GameTestHelper helper) {
        UndertakerFetchGameTests.Fixture fixture = buried(helper, 0);
        ServerLevel level = fixture.level();
        UndertakerFetchGameTests.Victim corpse = UndertakerFetchGameTests.die(helper, fixture.scene(), UndertakerFetchGameTests.FAR);
        fixture.storage().setItem(0, new ItemStack(ModItems.GRAVESTONE.get()));
        helper.assertTrue(GraveSpots.toggle(SettlementData.get(level), fixture.mortuary(), helper.absolutePos(SPOT), true, Direction.EAST)
                == GraveSpots.Toggle.ADDED, "A grave spot is free, so a burial is possible");
        Settler undertaker = fixture.undertaker();
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.fetching(undertaker), "It goes for the corpse to bury it"))
                .thenExecute(() -> {
                    // The corpse is no longer wanted: its chunk is not loaded any more.
                    UndertakerFetchGameTests.changeEntry(level, fixture.settlement(), corpse.id(), entry -> at(entry, UNLOADED));
                    decide(undertaker);
                })
                .thenExecuteFor(40, () -> {
                    helper.assertFalse(TestUndertaker.fetching(undertaker), "The corpse is let go");
                    helper.assertFalse(visiting(undertaker), "It does not walk to the grave without a Totem");
                    helper.assertTrue(claimOf(fixture, fixture.victim()).isEmpty(), "The grave is not claimed: " + fixture.entry());
                    decide(undertaker);
                })
                .thenExecute(() -> finish(helper, fixture))
                .thenSucceed();
    }

    // ---------------------------------------------------------------- which grave

    /** Of two graves the older one is visited first, although the other lies closer. */
    private static void takesTheOldest(GameTestHelper helper) {
        UndertakerFetchGameTests.Fixture fixture = buried(helper, TOTEMS);
        UndertakerFetchGameTests.Victim older = buryAnother(helper, fixture, GRAVE_FAR);
        changeEntry(fixture, older, entry -> deathDay(entry, entry.deathDay() - 1));
        Settler undertaker = fixture.undertaker();
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(visiting(undertaker), "It is on its way to one of them"))
                .thenExecute(() -> {
                    helper.assertTrue(TestUndertaker.visitingGraveOf(undertaker, older.id()), "To the older one");
                    helper.assertTrue(claimOf(fixture, older).equals(Optional.of(undertaker.getUUID())), "The older grave is claimed");
                    helper.assertTrue(claimOf(fixture, fixture.victim()).isEmpty(), "The nearer one is not: " + fixture.entry());
                })
                .thenWaitUntil(() -> helper.assertTrue(fixture.living(older).isPresent(), "The older one stands up first"))
                .thenExecute(() -> {
                    helper.assertTrue(stoneStands(helper, GRAVE_NEAR) && fixture.living().isEmpty(), "The nearer one lies in its grave still");
                    assertRevived(helper, fixture, older, GRAVE_FAR);
                    finish(helper, fixture);
                })
                .thenSucceed();
    }

    /** A corpse is fetched before a grave is visited, although the grave is older; then it goes to the grave. */
    private static void corpseFirst(GameTestHelper helper) {
        UndertakerFetchGameTests.Fixture fixture = UndertakerFetchGameTests.fixture(helper, UndertakerFetchGameTests.NEAR, TOTEMS);
        UndertakerFetchGameTests.Victim buriedOne = buryAnother(helper, fixture, GRAVE_FAR);
        changeEntry(fixture, buriedOne, entry -> deathDay(entry, entry.deathDay() - 1));
        Settler undertaker = fixture.undertaker();
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.fetching(undertaker) || TestUndertaker.carrying(undertaker), "It goes for the corpse"))
                .thenExecute(() -> {
                    helper.assertFalse(visiting(undertaker), "Not to the grave yet");
                    helper.assertTrue(claimOf(fixture, buriedOne).isEmpty(), "The grave is not claimed: " + fixture.entry(buriedOne));
                })
                .thenWaitUntil(() -> helper.assertTrue(fixture.living().isPresent(), "The corpse is revived first"))
                .thenExecute(() -> helper.assertTrue(stoneStands(helper, GRAVE_FAR) && fixture.living(buriedOne).isEmpty(),
                        "The buried one waits until the corpse is done"))
                .thenWaitUntil(() -> helper.assertTrue(fixture.living(buriedOne).isPresent(), "Then the grave is visited"))
                .thenExecute(() -> finish(helper, fixture))
                .thenSucceed();
    }

    /** A grave whose window is over is ignored, and a younger grave whose window runs is visited instead. */
    private static void ignoresAnExpiredGrave(GameTestHelper helper) {
        UndertakerFetchGameTests.Fixture fixture = buried(helper, TOTEMS);
        UndertakerFetchGameTests.Victim fresh = buryAnother(helper, fixture, GRAVE_FAR);
        long overTheWindow = DayClock.day(fixture.level()) - CorpseRules.get().windowDays() - 2L;
        changeEntry(fixture, fixture.victim(), entry -> deathDay(entry, overTheWindow));
        Settler undertaker = fixture.undertaker();
        helper.startSequence()
                .thenExecute(() -> {
                    helper.assertTrue(fixture.entry().isPresent(), "The expired grave is still on the record");
                    decide(undertaker);
                })
                .thenWaitUntil(() -> helper.assertTrue(visiting(undertaker), "It is on its way"))
                .thenExecute(() -> {
                    helper.assertTrue(TestUndertaker.visitingGraveOf(undertaker, fresh.id()), "To the grave whose window runs");
                    helper.assertTrue(claimOf(fixture, fixture.victim()).isEmpty(), "The expired one is not claimed");
                })
                .thenWaitUntil(() -> helper.assertTrue(fixture.living(fresh).isPresent(), "The younger one stands up"))
                .thenExecuteFor(60, () -> {
                    decide(undertaker);
                    helper.assertFalse(visiting(undertaker), "Nothing is left to visit");
                    helper.assertTrue(stoneStands(helper, GRAVE_NEAR) && fixture.living().isEmpty(), "The expired grave is left alone");
                })
                .thenExecute(() -> finish(helper, fixture))
                .thenSucceed();
    }

    /** The grave farther out than the border plus 64 blocks is left alone, as a corpse there would be. */
    private static void rangePastTheBorder(GameTestHelper helper) {
        UndertakerFetchGameTests.Fixture fixture = buried(helper, TOTEMS);
        ServerLevel level = fixture.level();
        BlockPos far = fixture.mortuary().offset(BEYOND_BORDER_BLOCKS, 0, 0);
        while (com.gilfort.civmod.settlement.JobAssignments.distancePastBorder(fixture.settlement(), far)
                <= TestUndertaker.fetchRangePastBorder() + 1.0) {
            far = far.offset(STEP_BLOCKS, 0, 0);
        }
        BlockPos beyond = far;
        int chunkX = beyond.getX() >> 4;
        int chunkZ = beyond.getZ() >> 4;
        // The chunk out there can belong to the next test of the row (the tests lie 86 blocks apart, this grave 80 or more): it is
        // never let go of here, or the settlers of that test stop dead in it. The runner lets go of every forced chunk after the batch.
        level.setChunkForced(chunkX, chunkZ, true);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(level.isLoaded(beyond), "The chunk out there is loaded"))
                .thenExecute(() -> {
                    // The record is only an index: the row says the grave is out there.
                    changeEntry(fixture, fixture.victim(), entry -> at(entry, beyond));
                    decide(fixture.undertaker());
                })
                .thenIdle(60)
                .thenExecute(() -> {
                    helper.assertFalse(visiting(fixture.undertaker()), "It does not go to a grave that far out");
                    helper.assertTrue(claimOf(fixture, fixture.victim()).isEmpty(), "Not claimed: " + fixture.entry());
                    finish(helper, fixture);
                })
                .thenSucceed();
    }

    // ---------------------------------------------------------------- two Undertakers

    /** A second Mortuary with its Undertaker, Totems in its storage. */
    private static Settler secondUndertaker(GameTestHelper helper, UndertakerFetchGameTests.Fixture fixture) {
        ServerLevel level = fixture.level();
        Settler second = ServiceGameTests.settler(helper, fixture.settlement(), Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(11, 1, 3))),
                "Second", true);
        BlockPos mortuary = CorpseGameTests.workplace(helper, SECOND_MORTUARY, ModBlocks.MORTUARY.get(), second, ModJobs.UNDERTAKER.get());
        UndertakerFetchGameTests.stock((Container) level.getBlockEntity(mortuary), TOTEMS);
        return second;
    }

    /** Two Undertakers and one grave: only one of them walks to it, and the other has nothing to do. */
    private static void oneGraveOneUndertaker(GameTestHelper helper) {
        UndertakerFetchGameTests.Fixture fixture = buried(helper, TOTEMS);
        Settler second = secondUndertaker(helper, fixture);
        Settler first = fixture.undertaker();
        helper.startSequence()
                .thenExecute(() -> {
                    decide(first);
                    decide(second);
                })
                .thenWaitUntil(() -> helper.assertTrue(visiting(first) || visiting(second), "One of them walks to the grave"))
                .thenExecuteFor(120, () -> {
                    helper.assertFalse(visiting(first) && visiting(second), "Never both of them: " + visiting(first) + " / " + visiting(second));
                    decide(first);
                    decide(second);
                })
                .thenExecute(() -> finish(helper, fixture, second))
                .thenSucceed();
    }

    /** Two Undertakers and two graves: each takes one, never the same. */
    private static void twoUndertakersTwoGraves(GameTestHelper helper) {
        UndertakerFetchGameTests.Fixture fixture = buried(helper, TOTEMS);
        UndertakerFetchGameTests.Victim other = buryAnother(helper, fixture, GRAVE_FAR);
        Settler second = secondUndertaker(helper, fixture);
        Settler first = fixture.undertaker();
        helper.startSequence()
                .thenExecute(() -> {
                    decide(first);
                    decide(second);
                })
                .thenWaitUntil(() -> helper.assertTrue(visiting(first) && visiting(second), "Both of them walk to a grave"))
                .thenExecute(() -> {
                    Optional<UUID> claimOfFirst = claimOf(fixture, fixture.victim());
                    Optional<UUID> claimOfSecond = claimOf(fixture, other);
                    helper.assertTrue(claimOfFirst.isPresent() && claimOfSecond.isPresent() && !claimOfFirst.equals(claimOfSecond),
                            "Each grave has its own Undertaker: " + claimOfFirst + " / " + claimOfSecond);
                    finish(helper, fixture, second);
                })
                .thenSucceed();
    }

    /** A claim of a settler that is gone does not keep a grave from the Undertaker. */
    private static void ignoresAStaleClaim(GameTestHelper helper) {
        UndertakerFetchGameTests.Fixture fixture = buried(helper, TOTEMS);
        changeEntry(fixture, fixture.victim(), entry -> claimedBy(entry, UUID.randomUUID()));
        helper.startSequence()
                .thenExecute(() -> decide(fixture.undertaker()))
                .thenWaitUntil(() -> helper.assertTrue(fixture.living().isPresent(), "The stale claim is ignored and the settler stands up"))
                .thenExecute(() -> finish(helper, fixture))
                .thenSucceed();
    }

    /**
     * An Undertaker that was saved on its way to a grave comes back without that walk, but its claim stays on the record. A living
     * Undertaker that is not on its way to the grave does not keep it from the others.
     */
    private static void ignoresAClaimLeftBehind(GameTestHelper helper) {
        UndertakerFetchGameTests.Fixture fixture = buried(helper, 0);
        Settler second = secondUndertaker(helper, fixture);
        Graves.claim(fixture.level(), fixture.settlement().id(), fixture.victim().id(), fixture.undertaker().getUUID());
        helper.assertTrue(claimOf(fixture, fixture.victim()).equals(Optional.of(fixture.undertaker().getUUID())), "The claim is on the record");
        helper.startSequence()
                .thenExecute(() -> {
                    decide(fixture.undertaker());
                    decide(second);
                })
                .thenWaitUntil(() -> helper.assertTrue(visiting(second), "The other Undertaker walks to the grave: " + fixture.entry()))
                .thenExecute(() -> {
                    helper.assertFalse(visiting(fixture.undertaker()), "The first one has nothing to do with it");
                    helper.assertTrue(claimOf(fixture, fixture.victim()).equals(Optional.of(second.getUUID())),
                            "The grave is claimed by the one that goes there: " + fixture.entry());
                    finish(helper, fixture, second);
                })
                .thenSucceed();
    }

    // ---------------------------------------------------------------- the way

    /**
     * A grave in a closed block of stone cannot be reached: the Undertaker gives up on it for the day, gives the claim back, stays where
     * it is and is not teleported to it.
     */
    private static void cannotReach(GameTestHelper helper) {
        for (int x = ENCLOSURE_FIRST_X; x <= ENCLOSURE_LAST_X; x++) {
            for (int z = ENCLOSURE_FIRST_Z; z <= ENCLOSURE_LAST_Z; z++) {
                for (int y = 1; y <= ENCLOSURE_HEIGHT; y++) {
                    helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                }
            }
        }
        helper.setBlock(ENCLOSED, Blocks.AIR);
        helper.setBlock(ENCLOSED.above(), Blocks.AIR);
        UndertakerFetchGameTests.Fixture fixture = UndertakerFetchGameTests.fixture(helper, UndertakerFetchGameTests.NEAR, TOTEMS);
        bury(helper, fixture, fixture.victim(), ENCLOSED);
        Settler undertaker = fixture.undertaker();
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.gaveUpOnGraveOf(undertaker, fixture.victim().id()), "It gives up on the grave"))
                .thenExecuteFor(60, () -> {
                    decide(undertaker);
                    helper.assertFalse(visiting(undertaker), "Not asked for again today");
                    helper.assertTrue(undertaker.position().distanceTo(Vec3.atCenterOf(helper.absolutePos(ENCLOSED))) > FAR_FROM_THE_GRAVE_BLOCKS,
                            "It was not teleported to the grave");
                })
                .thenExecute(() -> {
                    helper.assertTrue(stoneStands(helper, ENCLOSED), "The Gravestone stands");
                    helper.assertTrue(claimOf(fixture, fixture.victim()).isEmpty(), "Free again for the others: " + fixture.entry());
                    finish(helper, fixture);
                })
                .thenSucceed();
    }

    // ---------------------------------------------------------------- the ceremony

    /**
     * A flight interrupts the ceremony: the Undertaker keeps its visit while it flees, and when the danger is over the ceremony starts
     * again from the beginning and ends with the revival.
     */
    private static void flightRestarts(GameTestHelper helper) {
        UndertakerFetchGameTests.Fixture fixture = buried(helper, TOTEMS);
        Settler undertaker = fixture.undertaker();
        ServerLevel level = fixture.level();
        long[] firstStart = {UndertakerFetchGameTests.NO_CEREMONY};
        Zombie[] zombie = new Zombie[1];
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.ceremonyStart(undertaker) != UndertakerFetchGameTests.NO_CEREMONY,
                        "The ceremony starts"))
                .thenExecute(() -> {
                    firstStart[0] = TestUndertaker.ceremonyStart(undertaker);
                    zombie[0] = helper.spawn(EntityTypes.ZOMBIE, new BlockPos(5, 1, 1));
                    zombie[0].setNoAi(true);
                    zombie[0].setTarget(undertaker);
                    undertaker.getFlight().threatenedBy(zombie[0]);
                })
                .thenExecuteFor(20, () -> {
                    helper.assertTrue(undertaker.getFlight().holdsSettler(level.getGameTime()), "It flees");
                    helper.assertTrue(visiting(undertaker) && stoneStands(helper, GRAVE_NEAR), "The visit is not given up");
                    helper.assertTrue(claimOf(fixture, fixture.victim()).equals(Optional.of(undertaker.getUUID())), "The grave stays claimed");
                })
                .thenExecute(() -> {
                    zombie[0].setTarget(null);
                    zombie[0].discard();
                })
                .thenWaitUntil(() -> helper.assertTrue(fixture.living().isPresent(), "The visit goes on and ends with the revival"))
                .thenExecute(() -> {
                    helper.assertTrue(level.getGameTime() - firstStart[0] > 40, "The ceremony started again after the flight");
                    assertRevived(helper, fixture, fixture.victim(), GRAVE_NEAR);
                    finish(helper, fixture);
                })
                .thenSucceed();
    }

    /** Nothing of the visit is saved: after a restart the ceremony starts over, with the grave still the Undertaker's own. */
    private static void startsOverAfterARestart(GameTestHelper helper) {
        UndertakerFetchGameTests.Fixture fixture = buried(helper, TOTEMS);
        Settler undertaker = fixture.undertaker();
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.ceremonyStart(undertaker) != UndertakerFetchGameTests.NO_CEREMONY,
                        "The ceremony starts"))
                .thenExecute(() -> {
                    SettlerWork.BuffersSnapshot snapshot = undertaker.getWork().snapshot();
                    JsonOps ops = JsonOps.INSTANCE;
                    undertaker.getWork().restore(SettlerWork.BuffersSnapshot.CODEC
                            .parse(ops, SettlerWork.BuffersSnapshot.CODEC.encodeStart(ops, snapshot).getOrThrow()).getOrThrow());
                    helper.assertFalse(visiting(undertaker), "Nothing of the visit was saved");
                    helper.assertTrue(TestUndertaker.ceremonyStart(undertaker) == UndertakerFetchGameTests.NO_CEREMONY, "No ceremony runs");
                    helper.assertTrue(stoneStands(helper, GRAVE_NEAR), "The Gravestone stands");
                    decide(undertaker);
                })
                .thenWaitUntil(() -> helper.assertTrue(fixture.living().isPresent(), "It walks to the grave again and revives"))
                .thenExecute(() -> {
                    assertRevived(helper, fixture, fixture.victim(), GRAVE_NEAR);
                    finish(helper, fixture);
                })
                .thenSucceed();
    }

    /**
     * The end of the work day does not stop the ceremony: the clock jumps past the end of work in the middle of it, which runs on, the
     * settler is revived, and nobody talks to the Undertaker meanwhile.
     */
    private static void goesOnPastTheEndOfWork(GameTestHelper helper) {
        UndertakerFetchGameTests.Fixture fixture = buried(helper, TOTEMS);
        Settler undertaker = fixture.undertaker();
        ServerLevel level = fixture.level();
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.ceremonyStart(undertaker) != UndertakerFetchGameTests.NO_CEREMONY,
                        "The ceremony starts"))
                .thenExecute(() -> ServiceGameTests.setDayTime(level, ServiceGameTests.USUAL_TIMES.workEnd() + AFTER_WORK_TICKS))
                .thenExecute(() -> {
                    helper.assertTrue(visiting(undertaker) && fixture.status() == JobStatus.REVIVING, "The ceremony goes on: " + fixture.status());
                    helper.assertFalse(TestUndertaker.interruptible(level, undertaker), "No conversation meanwhile");
                })
                .thenWaitUntil(() -> helper.assertTrue(fixture.living().isPresent(), "The settler stands up"))
                .thenExecute(() -> finish(helper, fixture))
                .thenSucceed();
    }

    // ---------------------------------------------------------------- the claim

    /** What a test does to end the visit on its way, and what it expects: the grave is free for any Undertaker and the stone stands. */
    private static void releaseTest(GameTestHelper helper, Consumer<UndertakerFetchGameTests.Fixture> cause) {
        UndertakerFetchGameTests.Fixture fixture = UndertakerFetchGameTests.fixture(helper, UndertakerFetchGameTests.NEAR, TOTEMS);
        bury(helper, fixture, fixture.victim(), GRAVE_FAR);
        Settler undertaker = fixture.undertaker();
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(visiting(undertaker)
                        && claimOf(fixture, fixture.victim()).equals(Optional.of(undertaker.getUUID())), "On its way, with the grave claimed"))
                .thenExecute(() -> cause.accept(fixture))
                .thenExecuteFor(20, () -> {
                    helper.assertFalse(visiting(undertaker), "The visit is over");
                    helper.assertTrue(claimOf(fixture, fixture.victim()).isEmpty(), "The claim is given back: " + fixture.entry());
                    helper.assertTrue(stoneStands(helper, GRAVE_FAR) && fixture.living().isEmpty(), "The grave is as it was");
                })
                .thenExecute(() -> finish(helper, fixture))
                .thenSucceed();
    }

    private static void releasedWithTheMortuary(GameTestHelper helper) {
        releaseTest(helper, fixture -> fixture.level().destroyBlock(fixture.mortuary(), false));
    }

    private static void releasedAtItsDeath(GameTestHelper helper) {
        releaseTest(helper, fixture -> fixture.undertaker().kill(fixture.level()));
    }

    private static void releasedWithTheJob(GameTestHelper helper) {
        releaseTest(helper, fixture -> SettlementWorld.unassign(fixture.level(), fixture.mortuary(), fixture.undertaker()));
    }

    private static void releasedWhenHomeless(GameTestHelper helper) {
        releaseTest(helper, fixture -> fixture.undertaker().becomeHomeless());
    }
}
