package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.chronicle.DiaryEntry;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.SettlerWork;
import com.gilfort.civmod.job.TestUndertaker;
import com.gilfort.civmod.npc.Corpse;
import com.gilfort.civmod.npc.CorpseCarry;
import com.gilfort.civmod.npc.CorpseRules;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.DeadEntry;
import com.gilfort.civmod.settlement.DeadState;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the Undertaker's fetch and revival (vault {@code Jobs/Undertaker.md}, spec #400, ticket #404): it walks to the oldest
 * corpse of its settlement, carries it to the Mortuary, holds the ceremony and revives the settler with a Totem from the Mortuary
 * storage. Tests with a short ceremony or a sure chance to keep the Totem run in the environments {@code civmod:undertaker_quick}
 * and {@code civmod:undertaker_keeps} ({@link UndertakerNumbersEnvironment}); the test that moves the clock or reaches past the end of
 * the work day has an environment of its own.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class UndertakerFetchGameTests {

    private static final String REVIVED_LINE = "civmod.settler.revived";
    private static final String EXPIRED_LINE = "civmod.settler.corpse_expired";
    private static final String NEAR_DEATH_TYPE = "near_death";
    private static final String UNDERTAKER_NAME = "Performer";
    static final BlockPos NEAR = new BlockPos(6, 1, 5);
    static final BlockPos FAR = new BlockPos(13, 1, 7);
    private static final BlockPos SECOND_MORTUARY = new BlockPos(12, 1, 1);
    private static final BlockPos PLAYER_AT = new BlockPos(3, 1, 3);
    static final long NO_CEREMONY = -1L;
    static final int CEREMONY_TICKS = 600;
    static final int EXP_PER_STEP = 100;
    private static final float REVIVED_HEALTH = 1.0F;
    static final double SEARCH_RANGE = 18.0;
    /** The settler stands up within this many blocks of the Mortuary. */
    private static final double STANDS_NEAR_BLOCKS = 4.0;
    private static final int TOTEMS = 2;
    private static final int ENCLOSURE_FIRST_X = 8;
    private static final int ENCLOSURE_LAST_X = 12;
    private static final int ENCLOSURE_FIRST_Z = 2;
    private static final int ENCLOSURE_LAST_Z = 6;
    private static final int ENCLOSURE_HEIGHT = 4;
    private static final BlockPos ENCLOSED = new BlockPos(10, 1, 4);
    private static final int BEYOND_BORDER_BLOCKS = 80;
    private static final int STEP_BLOCKS = 8;
    /** The clock of the late test jumps this far past the end of work. */
    private static final long AFTER_WORK_TICKS = 100L;
    /** Farther from the corpse than a settler reaches. */
    private static final double FAR_FROM_THE_CORPSE_BLOCKS = 4.0;

    private UndertakerFetchGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "undertaker_fetch_revives_with_a_totem", UndertakerFetchGameTests::revivesWithATotem);
            TestFunctions.register(helper, "undertaker_fetch_totem_is_used_up", UndertakerFetchGameTests::totemIsUsedUp);
            TestFunctions.register(helper, "undertaker_fetch_totem_is_kept_by_skill", UndertakerFetchGameTests::totemIsKept);
            TestFunctions.register(helper, "undertaker_fetch_needs_a_totem_in_the_storage", UndertakerFetchGameTests::needsATotem);
            TestFunctions.register(helper, "undertaker_fetch_takes_the_oldest_corpse", UndertakerFetchGameTests::takesTheOldest);
            TestFunctions.register(helper, "undertaker_fetch_one_corpse_goes_to_one_undertaker", UndertakerFetchGameTests::oneCorpseOneUndertaker);
            TestFunctions.register(helper, "undertaker_fetch_two_undertakers_share_two_corpses", UndertakerFetchGameTests::twoUndertakersTwoCorpses);
            TestFunctions.register(helper, "undertaker_fetch_ignores_the_claim_of_an_undertaker_that_is_not_on_its_way",
                    UndertakerFetchGameTests::ignoresAClaimLeftBehind);
            TestFunctions.register(helper, "undertaker_fetch_range_past_the_border", UndertakerFetchGameTests::rangePastTheBorder);
            TestFunctions.register(helper, "undertaker_fetch_leaves_a_corpse_it_cannot_reach", UndertakerFetchGameTests::cannotReach);
            TestFunctions.register(helper, "undertaker_carry_flight_interrupts_and_it_goes_on", UndertakerFetchGameTests::flightInterrupts);
            TestFunctions.register(helper, "undertaker_carry_resumes_after_a_restart", UndertakerFetchGameTests::resumesAfterARestart);
            TestFunctions.register(helper, "undertaker_carry_put_down_with_the_mortuary", UndertakerFetchGameTests::putDownWithTheMortuary);
            TestFunctions.register(helper, "undertaker_carry_put_down_at_its_death", UndertakerFetchGameTests::putDownAtItsDeath);
            TestFunctions.register(helper, "undertaker_carry_put_down_with_the_job", UndertakerFetchGameTests::putDownWithTheJob);
            TestFunctions.register(helper, "undertaker_carry_put_down_when_homeless", UndertakerFetchGameTests::putDownWhenHomeless);
            TestFunctions.register(helper, "undertaker_carry_ends_with_the_window_and_drops_the_gear", UndertakerFetchGameTests::endsWithTheWindow);
            TestFunctions.register(helper, "undertaker_carry_goes_on_past_the_end_of_work", UndertakerFetchGameTests::goesOnPastTheEndOfWork);
            TestFunctions.register(helper, "undertaker_walk_stalls_and_resets", UndertakerFetchGameTests::walkStalls);
            TestFunctions.register(helper, "undertaker_keep_chance_rolls_below_the_chance", UndertakerFetchGameTests::keepChanceRolls);
        });
    }

    // ---------------------------------------------------------------- fixtures

    /** A dead settler of the settlement: what a test compares the revived settler with. */
    record Victim(UUID id, Corpse corpse, List<ItemStack> gear, List<DiaryEntry> diary) {
    }

    /** A Mortuary with its Undertaker, a player who hears what happens, and the dead. */
    record Fixture(ServiceGameTests.Scene scene, Settler undertaker, BlockPos mortuary, ServerPlayer player, List<Component> heard,
            Victim victim) {

        ServerLevel level() {
            return (ServerLevel) undertaker.level();
        }

        Settlement settlement() {
            return scene.settlement();
        }

        Optional<DeadEntry> entry() {
            return entry(victim);
        }

        Optional<DeadEntry> entry(Victim of) {
            return settlement().dead().find(of.id());
        }

        Optional<Settler> living() {
            return living(victim);
        }

        Optional<Settler> living(Victim of) {
            return Optional.ofNullable(level().getEntity(of.id())).filter(Settler.class::isInstance).map(Settler.class::cast)
                    .filter(Settler::isAlive);
        }

        Container storage() {
            return (Container) level().getBlockEntity(mortuary);
        }

        JobStatus status() {
            return undertaker.getWork().status(mortuary);
        }

        void cleanUp(GameTestHelper helper, Settler... others) {
            ServerLevel level = level();
            TestPlayers.remove(player);
            // The chunks stay forced: a neighbouring test of the batch may share them and still run, and a chunk that is let go of
            // too early stops its settlers in the middle of the fetch.
            scene.performer().discard();
            for (Settler other : others) {
                other.discard();
            }
            AABB around = new AABB(mortuary).inflate(SEARCH_RANGE);
            level.getEntitiesOfClass(Settler.class, around).forEach(Settler::discard);
            level.getEntitiesOfClass(Corpse.class, around).forEach(Corpse::discard);
            level.getEntitiesOfClass(ItemEntity.class, around).forEach(ItemEntity::discard);
            helper.succeed();
        }
    }

    /** A Mortuary with an Undertaker at (1, 1, 1), {@code totems} Totems in its storage, and a member that dies at {@code at}. */
    static Fixture fixture(GameTestHelper helper, BlockPos at, int totems) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("mortuary"), CivMod.id("undertaker"));
        BlockPos mortuary = helper.absolutePos(ServiceGameTests.JOB_BLOCK);
        stock((Container) level.getBlockEntity(mortuary), totems);
        List<Component> heard = new ArrayList<>();
        ServerPlayer player = TestPlayers.add(helper, Vec3.atBottomCenterOf(helper.absolutePos(PLAYER_AT)), heard::add);
        Victim victim = die(helper, scene, at);
        heard.clear();
        return new Fixture(scene, scene.performer(), mortuary, player, heard, victim);
    }

    /** A Totem does not stack: each one lies in a slot of its own. */
    static void stock(Container storage, int totems) {
        for (int slot = 0; slot < totems; slot++) {
            storage.setItem(slot, new ItemStack(Items.TOTEM_OF_UNDYING));
        }
    }

    /** A member of the settlement with a past and gear dies where {@code at} says and leaves its corpse. */
    static Victim die(GameTestHelper helper, ServiceGameTests.Scene scene, BlockPos at) {
        ServerLevel level = helper.getLevel();
        Settler settler = ServiceGameTests.settler(helper, scene.settlement(), Vec3.atBottomCenterOf(helper.absolutePos(at)), "Victim", true);
        settler.setNoAi(true);
        CorpseGameTests.giveAPastAndGear(settler);
        UUID id = settler.getUUID();
        List<ItemStack> gear = settler.getInventory().getItems().stream().map(ItemStack::copy).toList();
        List<DiaryEntry> diary = List.copyOf(settler.getPast().chronicle().entries());
        BlockPos lies = settler.blockPosition();
        settler.kill(level);
        List<Corpse> corpses = level.getEntitiesOfClass(Corpse.class, new AABB(lies).inflate(2.0),
                found -> found.fallen().filter(fallen -> fallen.settlerId().equals(id)).isPresent());
        helper.assertTrue(corpses.size() == 1, "One corpse of the dead settler: " + corpses);
        return new Victim(id, corpses.getFirst(), gear, diary);
    }

    static void decide(Settler undertaker) {
        undertaker.getWork().decideNow((ServerLevel) undertaker.level());
    }

    static boolean busy(Settler undertaker) {
        return TestUndertaker.fetching(undertaker) || TestUndertaker.carrying(undertaker);
    }

    static boolean says(List<Component> heard, String key) {
        return heard.stream().anyMatch(message -> message.getContents() instanceof TranslatableContents contents && contents.getKey().equals(key));
    }

    static boolean corpseOf(ServerLevel level, Victim victim, BlockPos near) {
        return !level.getEntitiesOfClass(Corpse.class, new AABB(near).inflate(SEARCH_RANGE),
                found -> found.fallen().filter(fallen -> fallen.settlerId().equals(victim.id())).isPresent()).isEmpty();
    }

    static void changeEntry(ServerLevel level, Settlement settlement, UUID id, UnaryOperator<DeadEntry> change) {
        SettlementData.get(level).updateDead(settlement, record -> record.find(id).map(entry -> record.with(change.apply(entry))).orElse(record));
    }

    private static DeadEntry deathDay(DeadEntry entry, long day) {
        return new DeadEntry(entry.settler(), entry.name(), entry.pos(), entry.state(), day, entry.endDay(), entry.cause(), entry.claim());
    }

    private static DeadEntry at(DeadEntry entry, BlockPos pos) {
        return new DeadEntry(entry.settler(), entry.name(), pos, entry.state(), entry.deathDay(), entry.endDay(), entry.cause(), entry.claim());
    }

    static void setClock(ServerLevel level, long clock) {
        level.getServer().clockManager().setTotalTicks(level.registryAccess().getOrThrow(WorldClocks.OVERWORLD), clock);
    }

    private static DiaryEntry nearDeath(ServerLevel level) {
        return new DiaryEntry(CivMod.id(NEAR_DEATH_TYPE), List.of(UNDERTAKER_NAME), DayClock.day(level));
    }

    /** The settler stands again by the Mortuary with all it had, and the players near it read who did it. */
    private static void assertRevived(GameTestHelper helper, Fixture fixture) {
        Settler revived = fixture.living().orElseThrow(() -> helper.assertionException("The settler lives again"));
        helper.assertTrue(revived.position().distanceTo(Vec3.atCenterOf(fixture.mortuary())) <= STANDS_NEAR_BLOCKS,
                "It stands next to the Mortuary: " + revived.position());
        helper.assertTrue(revived.getHealth() == REVIVED_HEALTH, "1 health: " + revived.getHealth());
        List<DiaryEntry> diary = new ArrayList<>(fixture.victim().diary());
        diary.add(nearDeath(fixture.level()));
        CorpseGameTests.assertPast(helper, revived, diary);
        helper.assertTrue(CorpseGameTests.same(revived.getInventory().getItems(), fixture.victim().gear()),
                "All its gear: " + revived.getInventory().getItems());
        helper.assertTrue(fixture.level().getEntitiesOfClass(ItemEntity.class, new AABB(fixture.mortuary()).inflate(SEARCH_RANGE)).isEmpty(),
                "No gear dropped");
        helper.assertTrue(fixture.entry().isEmpty(), "Off the record of the dead: " + fixture.entry());
        helper.assertTrue(fixture.heard().stream().anyMatch(message -> message.getContents() instanceof TranslatableContents contents
                && contents.getKey().equals(REVIVED_LINE) && contents.getArgs().length == 2
                && String.valueOf(contents.getArgs()[1] instanceof Component name ? name.getString() : contents.getArgs()[1]).equals(UNDERTAKER_NAME)),
                "The chat line names the Undertaker: " + fixture.heard());
    }

    // ---------------------------------------------------------------- the fetch and the ceremony

    /**
     * The whole way with the real numbers: the Undertaker walks to the corpse on its own legs (it is never teleported), the corpse
     * is gone as it picks it up, it shows its status, a bubble and a bone while it carries, the ceremony takes 30 seconds, then the
     * settler stands by the Mortuary with its past, gear and a diary entry that names the Undertaker, and the Undertaker earns the
     * EXP of the recovery and of the revival.
     */
    private static void revivesWithATotem(GameTestHelper helper) {
        Fixture fixture = fixture(helper, FAR, TOTEMS);
        Settler undertaker = fixture.undertaker();
        ServerLevel level = fixture.level();
        long[] ceremony = {NO_CEREMONY};
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.fetching(undertaker) && fixture.status() == JobStatus.FETCHING_THE_DEAD,
                        "On its way: " + fixture.status()))
                .thenExecute(() -> {
                    helper.assertTrue(fixture.entry().flatMap(DeadEntry::claim).equals(Optional.of(undertaker.getUUID())), "The corpse is claimed");
                    helper.assertFalse(TestUndertaker.teleportsWhenStuck(undertaker), "It is never teleported to a corpse");
                    helper.assertFalse(fixture.victim().corpse().isRemoved(), "The corpse lies there until it is picked up");
                })
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.carrying(undertaker), "It carries the dead settler"))
                .thenExecute(() -> {
                    helper.assertTrue(fixture.victim().corpse().isRemoved(), "The corpse is gone as it is picked up");
                    helper.assertTrue(fixture.entry().filter(entry -> entry.state() == DeadState.CARRIED).isPresent(), "Carried on the record: " + fixture.entry());
                    helper.assertTrue(TestUndertaker.carriedId(undertaker).equals(Optional.of(fixture.victim().id())), "It carries the right one");
                    helper.assertTrue(fixture.status() == JobStatus.CARRYING_THE_DEAD, "Its own status: " + fixture.status());
                    helper.assertTrue(undertaker.getItemBySlot(EquipmentSlot.MAINHAND).is(Items.BONE), "A bone in its hand");
                    helper.assertTrue(undertaker.getWork().recentThoughts().stream()
                            .anyMatch(show -> show.bubble() == ThoughtBubble.CARRYING && show.icon() == Items.BONE && show.on()), "A carrying bubble");
                    helper.assertFalse(TestUndertaker.interruptible(level, undertaker), "No conversation meanwhile");
                    helper.assertFalse(TestUndertaker.teleportsWhenStuck(undertaker), "Not teleported to the Mortuary either");
                })
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.ceremonyStart(undertaker) != NO_CEREMONY, "The ceremony starts"))
                .thenWaitUntil(() -> helper.assertTrue(level.getGameTime() - TestUndertaker.ceremonyStart(undertaker) >= CEREMONY_TICKS - 100,
                        "The ceremony runs"))
                .thenExecute(() -> {
                    ceremony[0] = TestUndertaker.ceremonyStart(undertaker);
                    helper.assertTrue(TestUndertaker.carrying(undertaker) && fixture.living().isEmpty(), "Not revived before the 30 seconds are up");
                    helper.assertTrue(fixture.status() == JobStatus.REVIVING, "Its own status: " + fixture.status());
                })
                .thenWaitUntil(() -> helper.assertTrue(fixture.living().isPresent(), "The settler stands up"))
                .thenExecute(() -> {
                    helper.assertTrue(level.getGameTime() - ceremony[0] >= CEREMONY_TICKS, "After 30 seconds: " + (level.getGameTime() - ceremony[0]));
                    helper.assertFalse(TestUndertaker.carrying(undertaker), "The carry is over");
                    assertRevived(helper, fixture);
                    helper.assertTrue(DoctorTreatmentGameTests.totalExp(undertaker, ModJobs.UNDERTAKER.get()) == 2 * EXP_PER_STEP,
                            "100 EXP per Mortuary level for the recovery and again for the revival: "
                                    + DoctorTreatmentGameTests.totalExp(undertaker, ModJobs.UNDERTAKER.get()));
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /** With a chance of 0 the Totem is used up. */
    private static void totemIsUsedUp(GameTestHelper helper) {
        Fixture fixture = fixture(helper, NEAR, TOTEMS);
        helper.startSequence()
                .thenExecute(() -> decide(fixture.undertaker()))
                .thenWaitUntil(() -> helper.assertTrue(fixture.living().isPresent(), "The settler stands up"))
                .thenExecute(() -> {
                    helper.assertTrue(fixture.storage().countItem(Items.TOTEM_OF_UNDYING) == TOTEMS - 1,
                            "One Totem is used up: " + fixture.storage().countItem(Items.TOTEM_OF_UNDYING));
                    assertRevived(helper, fixture);
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /** With a chance of 100 the Undertaker keeps the Totem. */
    private static void totemIsKept(GameTestHelper helper) {
        Fixture fixture = fixture(helper, NEAR, TOTEMS);
        helper.startSequence()
                .thenExecute(() -> decide(fixture.undertaker()))
                .thenWaitUntil(() -> helper.assertTrue(fixture.living().isPresent(), "The settler stands up"))
                .thenExecute(() -> {
                    helper.assertTrue(fixture.storage().countItem(Items.TOTEM_OF_UNDYING) == TOTEMS,
                            "The Totem is kept: " + fixture.storage().countItem(Items.TOTEM_OF_UNDYING));
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /** Without a Totem in the storage the corpse stays where it lies; a Totem in the storage sends the Undertaker. */
    private static void needsATotem(GameTestHelper helper) {
        Fixture fixture = fixture(helper, NEAR, 0);
        Settler undertaker = fixture.undertaker();
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenIdle(120)
                .thenExecute(() -> {
                    helper.assertFalse(busy(undertaker), "It does not go for the corpse");
                    helper.assertFalse(fixture.victim().corpse().isRemoved(), "The corpse lies where it lay");
                    helper.assertTrue(fixture.entry().filter(entry -> entry.state() == DeadState.CORPSE && entry.claim().isEmpty()).isPresent(),
                            "Not claimed: " + fixture.entry());
                    helper.assertTrue(TestUndertaker.teleportsWhenStuck(undertaker), "A settler with nothing to fetch is teleported as any other");
                    fixture.storage().setItem(0, new ItemStack(Items.TOTEM_OF_UNDYING));
                    decide(undertaker);
                })
                .thenWaitUntil(() -> helper.assertTrue(fixture.living().isPresent(), "With a Totem it fetches and revives"))
                .thenExecute(() -> fixture.cleanUp(helper))
                .thenSucceed();
    }

    /** Of two corpses the older one is fetched first, although the other lies closer. */
    private static void takesTheOldest(GameTestHelper helper) {
        Fixture fixture = fixture(helper, NEAR, TOTEMS);
        Victim older = die(helper, fixture.scene(), FAR);
        changeEntry(fixture.level(), fixture.settlement(), older.id(), entry -> deathDay(entry, entry.deathDay() - 2));
        helper.startSequence()
                .thenExecute(() -> decide(fixture.undertaker()))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.carrying(fixture.undertaker()), "It carries one of them: " + fixture.status() + " fetching " + TestUndertaker.fetching(fixture.undertaker()) + " at " + fixture.undertaker().blockPosition() + " entries " + fixture.settlement().dead().entries()))
                .thenExecute(() -> {
                    helper.assertTrue(TestUndertaker.carriedId(fixture.undertaker()).equals(Optional.of(older.id())), "The older one: "
                            + TestUndertaker.carriedId(fixture.undertaker()));
                    helper.assertFalse(fixture.victim().corpse().isRemoved(), "The nearer one lies where it lay");
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /** A second Mortuary with its Undertaker, a Totem in its storage. */
    private static Settler secondUndertaker(GameTestHelper helper, Fixture fixture) {
        ServerLevel level = fixture.level();
        Settler second = ServiceGameTests.settler(helper, fixture.settlement(), Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(11, 1, 3))),
                "Second", true);
        BlockPos mortuary = CorpseGameTests.workplace(helper, SECOND_MORTUARY, ModBlocks.MORTUARY.get(), second, ModJobs.UNDERTAKER.get());
        stock((Container) level.getBlockEntity(mortuary), TOTEMS);
        return second;
    }

    /** Two Undertakers and one corpse: only one of them goes for it, and the other has nothing to do. */
    private static void oneCorpseOneUndertaker(GameTestHelper helper) {
        Fixture fixture = fixture(helper, NEAR, TOTEMS);
        Settler second = secondUndertaker(helper, fixture);
        Settler first = fixture.undertaker();
        helper.startSequence()
                .thenExecute(() -> {
                    decide(first);
                    decide(second);
                })
                .thenWaitUntil(() -> helper.assertTrue(busy(first) || busy(second), "One of them goes for the corpse"))
                .thenExecuteFor(120, () -> {
                    helper.assertFalse(busy(first) && busy(second), "Never both of them: " + busy(first) + " / " + busy(second));
                    decide(first);
                    decide(second);
                })
                .thenExecute(() -> fixture.cleanUp(helper, second))
                .thenSucceed();
    }

    /** Two Undertakers and two corpses: each takes one, never the same. */
    private static void twoUndertakersTwoCorpses(GameTestHelper helper) {
        Fixture fixture = fixture(helper, NEAR, TOTEMS);
        Victim other = die(helper, fixture.scene(), FAR);
        Settler second = secondUndertaker(helper, fixture);
        Settler first = fixture.undertaker();
        helper.startSequence()
                .thenExecute(() -> {
                    decide(first);
                    decide(second);
                })
                .thenWaitUntil(() -> helper.assertTrue(busy(first) && busy(second), "Both of them go for a corpse"))
                .thenExecute(() -> {
                    Optional<UUID> claimOfFirst = fixture.entry().flatMap(DeadEntry::claim);
                    Optional<UUID> claimOfSecond = fixture.entry(other).flatMap(DeadEntry::claim);
                    helper.assertTrue(claimOfFirst.isPresent() && claimOfSecond.isPresent() && !claimOfFirst.equals(claimOfSecond),
                            "Each corpse has its own Undertaker: " + claimOfFirst + " / " + claimOfSecond);
                    fixture.cleanUp(helper, second);
                })
                .thenSucceed();
    }

    /**
     * An Undertaker that was saved while it was on its way to a corpse comes back without that walk, but its claim stays on the record.
     * A living Undertaker that is not on its way to the corpse does not keep it from the others, however long ago the claim was made.
     */
    private static void ignoresAClaimLeftBehind(GameTestHelper helper) {
        Fixture fixture = fixture(helper, NEAR, 0);
        Settler second = secondUndertaker(helper, fixture);
        CorpseCarry.claim(fixture.level(), fixture.settlement().id(), fixture.victim().id(), fixture.undertaker().getUUID());
        helper.assertTrue(fixture.entry().flatMap(DeadEntry::claim).equals(Optional.of(fixture.undertaker().getUUID())), "The claim is on the record");
        helper.startSequence()
                .thenExecute(() -> {
                    decide(fixture.undertaker());
                    decide(second);
                })
                .thenWaitUntil(() -> helper.assertTrue(busy(second), "The other Undertaker takes the corpse: " + fixture.entry()))
                .thenExecute(() -> {
                    helper.assertFalse(busy(fixture.undertaker()), "The first one has nothing to do with it");
                    helper.assertTrue(fixture.entry().flatMap(DeadEntry::claim).equals(Optional.of(second.getUUID())),
                            "The corpse is claimed by the one that goes for it: " + fixture.entry());
                    fixture.cleanUp(helper, second);
                })
                .thenSucceed();
    }

    /**
     * A corpse is fetched inside the border or up to 64 blocks past it; one that lies farther out in a loaded chunk is left where it
     * is.
     */
    private static void rangePastTheBorder(GameTestHelper helper) {
        helper.assertTrue(TestUndertaker.fetchRangePastBorder() == 64.0, "64 blocks past the border");
        helper.assertTrue(TestUndertaker.inFetchRange(-10.0) && TestUndertaker.inFetchRange(0.0) && TestUndertaker.inFetchRange(64.0),
                "Inside and up to 64 blocks past the border");
        helper.assertFalse(TestUndertaker.inFetchRange(64.5), "Not farther out");
        Fixture fixture = fixture(helper, NEAR, TOTEMS);
        ServerLevel level = fixture.level();
        Settlement settlement = fixture.settlement();
        BlockPos far = fixture.mortuary().offset(BEYOND_BORDER_BLOCKS, 0, 0);
        while (JobAssignments.distancePastBorder(settlement, far) <= TestUndertaker.fetchRangePastBorder() + 1.0) {
            far = far.offset(STEP_BLOCKS, 0, 0);
        }
        BlockPos beyond = far;
        // The chunk out there can belong to the next test of the row (the tests lie 86 blocks apart, this corpse 80 or more): it is
        // never let go of here, or the settlers of that test stop dead in it. The runner lets go of every forced chunk after the batch.
        level.setChunkForced(beyond.getX() >> 4, beyond.getZ() >> 4, true);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(level.isLoaded(beyond), "The chunk out there is loaded"))
                .thenExecute(() -> {
                    changeEntry(level, settlement, fixture.victim().id(), entry -> at(entry, beyond));
                    decide(fixture.undertaker());
                })
                .thenIdle(60)
                .thenExecute(() -> {
                    helper.assertFalse(busy(fixture.undertaker()), "It does not go for a corpse that far out");
                    helper.assertTrue(fixture.entry().flatMap(DeadEntry::claim).isEmpty(), "Not claimed: " + fixture.entry());
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /**
     * A corpse in a closed block of stone cannot be reached: the Undertaker gives up on it for the day, stays where it is and is
     * not teleported to it.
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
        Fixture fixture = fixture(helper, ENCLOSED, TOTEMS);
        Settler undertaker = fixture.undertaker();
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.gaveUpOn(undertaker, fixture.victim().id()), "It gives up on the corpse"))
                .thenExecuteFor(60, () -> {
                    decide(undertaker);
                    helper.assertFalse(busy(undertaker), "Not asked for again today");
                    helper.assertTrue(undertaker.position().distanceTo(Vec3.atCenterOf(helper.absolutePos(ENCLOSED))) > FAR_FROM_THE_CORPSE_BLOCKS,
                            "It was not teleported to the corpse");
                })
                .thenExecute(() -> {
                    helper.assertFalse(fixture.victim().corpse().isRemoved(), "The corpse lies where it lay");
                    helper.assertTrue(fixture.entry().filter(entry -> entry.state() == DeadState.CORPSE && entry.claim().isEmpty()).isPresent(),
                            "Free again for the others: " + fixture.entry());
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    // ---------------------------------------------------------------- the carry

    /**
     * A flight interrupts the carry and the ceremony: the Undertaker keeps the dead settler while it flees, and when the danger is
     * over the ceremony starts again from the beginning and ends with the revival.
     */
    private static void flightInterrupts(GameTestHelper helper) {
        Fixture fixture = fixture(helper, NEAR, TOTEMS);
        Settler undertaker = fixture.undertaker();
        ServerLevel level = fixture.level();
        long[] firstStart = {NO_CEREMONY};
        Zombie[] zombie = new Zombie[1];
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.ceremonyStart(undertaker) != NO_CEREMONY, "The ceremony starts"))
                .thenExecute(() -> {
                    firstStart[0] = TestUndertaker.ceremonyStart(undertaker);
                    zombie[0] = helper.spawn(EntityTypes.ZOMBIE, new BlockPos(5, 1, 1));
                    zombie[0].setNoAi(true);
                    zombie[0].setTarget(undertaker);
                    undertaker.getFlight().threatenedBy(zombie[0]);
                })
                .thenExecuteFor(20, () -> {
                    helper.assertTrue(undertaker.getFlight().holdsSettler(level.getGameTime()), "It flees");
                    helper.assertTrue(TestUndertaker.carrying(undertaker), "It does not drop the dead settler");
                    helper.assertTrue(fixture.entry().filter(entry -> entry.state() == DeadState.CARRIED).isPresent(), "Still carried on the record");
                })
                .thenExecute(() -> {
                    zombie[0].setTarget(null);
                    zombie[0].discard();
                })
                .thenWaitUntil(() -> helper.assertTrue(fixture.living().isPresent(), "The carry goes on and ends with the revival"))
                .thenExecute(() -> {
                    helper.assertTrue(level.getGameTime() - firstStart[0] > 40, "The ceremony started again after the flight");
                    assertRevived(helper, fixture);
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /** The carry is saved with the settler: after a restart the Undertaker has the dead settler again and brings it to the Mortuary. */
    private static void resumesAfterARestart(GameTestHelper helper) {
        Fixture fixture = fixture(helper, NEAR, TOTEMS);
        Settler undertaker = fixture.undertaker();
        SettlerWork.BuffersSnapshot[] saved = new SettlerWork.BuffersSnapshot[1];
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.carrying(undertaker), "It carries the dead settler"))
                .thenExecute(() -> {
                    SettlerWork.BuffersSnapshot snapshot = undertaker.getWork().snapshot();
                    JsonOps ops = JsonOps.INSTANCE;
                    saved[0] = SettlerWork.BuffersSnapshot.CODEC.parse(ops, SettlerWork.BuffersSnapshot.CODEC.encodeStart(ops, snapshot).getOrThrow())
                            .getOrThrow();
                    helper.assertTrue(saved[0].carried().map(carried -> carried.dead().settlerId()).equals(Optional.of(fixture.victim().id()))
                            && saved[0].carried().map(carried -> carried.mortuary()).equals(Optional.of(fixture.mortuary())), "The carry is saved");
                    // A settler loaded without it carries nothing; loaded with it, it carries on.
                    undertaker.getWork().restore(new SettlerWork.BuffersSnapshot(snapshot.entries(), snapshot.workPlaces(), snapshot.scans(),
                            snapshot.catchUp(), snapshot.trip(), Optional.empty()));
                    helper.assertFalse(TestUndertaker.carrying(undertaker), "Nothing carried without the save");
                    undertaker.getWork().restore(saved[0]);
                    helper.assertTrue(TestUndertaker.carriedId(undertaker).equals(Optional.of(fixture.victim().id())), "Carried again after the restart");
                })
                .thenWaitUntil(() -> helper.assertTrue(fixture.living().isPresent(), "It brings the settler to the Mortuary and revives it"))
                .thenExecute(() -> {
                    assertRevived(helper, fixture);
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /** What a test does to end the carry, and what it expects: the dead settler lies as a corpse again, free for any Undertaker. */
    private static void putDownTest(GameTestHelper helper, Consumer<Fixture> cause) {
        Fixture fixture = fixture(helper, NEAR, TOTEMS);
        Settler undertaker = fixture.undertaker();
        ServerLevel level = fixture.level();
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.carrying(undertaker), "It carries the dead settler"))
                .thenExecute(() -> cause.accept(fixture))
                .thenWaitUntil(() -> helper.assertTrue(corpseOf(level, fixture.victim(), fixture.mortuary()), "A corpse lies there again"))
                .thenExecute(() -> {
                    helper.assertFalse(TestUndertaker.carrying(undertaker), "The carry is over");
                    helper.assertTrue(fixture.entry().filter(entry -> entry.state() == DeadState.CORPSE && entry.claim().isEmpty()).isPresent(),
                            "A corpse on the record, claimed by nobody: " + fixture.entry());
                    helper.assertTrue(fixture.living().isEmpty(), "Not revived");
                    Corpse corpse = level.getEntitiesOfClass(Corpse.class, new AABB(fixture.mortuary()).inflate(SEARCH_RANGE),
                            found -> found.fallen().filter(fallen -> fallen.settlerId().equals(fixture.victim().id())).isPresent()).getFirst();
                    helper.assertTrue(corpse.fallen().orElseThrow().deathDay() == fixture.entry().orElseThrow().deathDay(), "The same dead settler");
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    private static void putDownWithTheMortuary(GameTestHelper helper) {
        putDownTest(helper, fixture -> fixture.level().destroyBlock(fixture.mortuary(), false));
    }

    private static void putDownAtItsDeath(GameTestHelper helper) {
        putDownTest(helper, fixture -> fixture.undertaker().kill(fixture.level()));
    }

    private static void putDownWithTheJob(GameTestHelper helper) {
        putDownTest(helper, fixture -> SettlementWorld.unassign(fixture.level(), fixture.mortuary(), fixture.undertaker()));
    }

    private static void putDownWhenHomeless(GameTestHelper helper) {
        putDownTest(helper, fixture -> fixture.undertaker().becomeHomeless());
    }

    /**
     * The window of the dead settler ends while it is carried: the carry ends where the Undertaker stands, the gear drops there, and
     * the dead settler is off the record. The clock is moved by hand, so the test has an environment of its own.
     */
    private static void endsWithTheWindow(GameTestHelper helper) {
        Fixture fixture = fixture(helper, FAR, TOTEMS);
        Settler undertaker = fixture.undertaker();
        ServerLevel level = fixture.level();
        long clockBefore = level.getOverworldClockTime();
        long overTheWindow = (CorpseRules.get().windowDays() + 2L) * DayClock.DAY_TICKS;
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.carrying(undertaker), "It carries the dead settler"))
                .thenExecute(() -> {
                    fixture.heard().clear();
                    setClock(level, clockBefore + overTheWindow);
                })
                .thenWaitUntil(() -> helper.assertFalse(TestUndertaker.carrying(undertaker), "The carry ends"))
                .thenExecute(() -> {
                    setClock(level, clockBefore);
                    helper.assertTrue(fixture.living().isEmpty() && !corpseOf(level, fixture.victim(), fixture.mortuary()), "Neither alive nor a corpse");
                    helper.assertTrue(fixture.entry().isEmpty(), "Off the record: " + fixture.entry());
                    List<ItemStack> dropped = level.getEntitiesOfClass(ItemEntity.class, new AABB(undertaker.blockPosition()).inflate(STANDS_NEAR_BLOCKS))
                            .stream().map(ItemEntity::getItem).toList();
                    for (var item : List.of(Items.IRON_SWORD, Items.SHIELD, Items.IRON_CHESTPLATE)) {
                        helper.assertTrue(dropped.stream().anyMatch(stack -> stack.is(item)), "The gear drops where the Undertaker stands: " + item);
                    }
                    helper.assertTrue(says(fixture.heard(), EXPIRED_LINE), "The players near hear that it is gone: " + fixture.heard());
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /**
     * The end of the work day does not stop a carry: the clock jumps past the end of work in the middle of the ceremony, which runs on,
     * the settler is revived, and nobody talks to the Undertaker meanwhile.
     */
    private static void goesOnPastTheEndOfWork(GameTestHelper helper) {
        Fixture fixture = fixture(helper, NEAR, TOTEMS);
        Settler undertaker = fixture.undertaker();
        ServerLevel level = fixture.level();
        helper.startSequence()
                .thenExecute(() -> decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.ceremonyStart(undertaker) != NO_CEREMONY, "The ceremony starts"))
                .thenExecute(() -> ServiceGameTests.setDayTime(level, ServiceGameTests.USUAL_TIMES.workEnd() + AFTER_WORK_TICKS))
                .thenExecute(() -> {
                    helper.assertTrue(TestUndertaker.carrying(undertaker) && fixture.status() == JobStatus.REVIVING,
                            "The ceremony goes on: " + fixture.status());
                    helper.assertFalse(TestUndertaker.interruptible(level, undertaker), "No conversation meanwhile");
                })
                .thenWaitUntil(() -> helper.assertTrue(fixture.living().isPresent(), "The settler stands up"))
                .thenExecute(() -> fixture.cleanUp(helper))
                .thenSucceed();
    }

    // ---------------------------------------------------------------- the numbers

    /** A walk that does not get closer for the anti-stuck time stalls; progress and a long break in the checks start the time again. */
    private static void walkStalls(GameTestHelper helper) {
        long stall = 1200L;
        helper.assertFalse(TestUndertaker.walkStalls(stall - 100L, stall), "Not stalled before the time is up");
        helper.assertTrue(TestUndertaker.walkStalls(stall + 200L, stall), "Stalled after it");
        helper.assertTrue(TestUndertaker.walkProgressResets(stall), "Progress and a break start the time again");
        helper.succeed();
    }

    /** The roll against the chance: below it the Totem is kept, at or above it it is used up; 0 never keeps and 100 always does. */
    private static void keepChanceRolls(GameTestHelper helper) {
        helper.assertTrue(TestUndertaker.keepsTotem(25.0, 24.99) && !TestUndertaker.keepsTotem(25.0, 25.0), "Below the chance keeps");
        helper.assertTrue(!TestUndertaker.keepsTotem(0.0, 0.0) && TestUndertaker.keepsTotem(100.0, 99.99), "0 never keeps, 100 always does");
        helper.succeed();
    }
}
