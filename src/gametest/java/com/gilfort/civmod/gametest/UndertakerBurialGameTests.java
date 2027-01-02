package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.GravestoneBlock;
import com.gilfort.civmod.block.GravestoneBlockEntity;
import com.gilfort.civmod.gametest.UndertakerFetchGameTests.Fixture;
import com.gilfort.civmod.job.CarriedDead;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.WorkSave;
import com.gilfort.civmod.job.TestUndertaker;
import com.gilfort.civmod.npc.CorpseRules;
import com.gilfort.civmod.npc.FallenSettler;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.DeadState;
import com.gilfort.civmod.settlement.GraveSpots;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.WorkPoint;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the Undertaker's burial (vault {@code Jobs/Undertaker.md}, spec #400, ticket #406): without a Totem it carries the dead
 * settler to the Mortuary, the gear goes to the drop-off, then it walks to a grave spot and puts a Gravestone from its storage there
 * after the ceremony. Most tests run in {@code civmod:undertaker_quick} (a ceremony of 2 seconds); one has the real 30 seconds.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class UndertakerBurialGameTests {

    private static final BlockPos SPOT_A = new BlockPos(4, 0, 5);
    private static final BlockPos SPOT_B = new BlockPos(4, 0, 7);
    private static final BlockPos DROP_OFF = new BlockPos(5, 1, 1);
    private static final int STONES = 2;
    private static final int CHEST_SLOTS = 27;
    private static final double NEAR_THE_SPOT_BLOCKS = 4.0;
    private static final double SPEED_EPSILON = 1.0E-9;
    private static final String EXPIRED_LINE = "civmod.settler.corpse_expired";
    private static final List<net.minecraft.world.item.Item> GEAR = List.of(Items.IRON_SWORD, Items.SHIELD, Items.IRON_CHESTPLATE);

    private UndertakerBurialGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "undertaker_burial_buries_the_dead_settler", UndertakerBurialGameTests::buries);
            TestFunctions.register(helper, "undertaker_burial_ceremony_takes_30_seconds", UndertakerBurialGameTests::ceremony);
            TestFunctions.register(helper, "undertaker_burial_gear_goes_to_the_drop_off", UndertakerBurialGameTests::gearGoesToTheDropOff);
            TestFunctions.register(helper, "undertaker_burial_waits_when_the_drop_off_is_full", UndertakerBurialGameTests::dropOffFull);
            TestFunctions.register(helper, "undertaker_burial_blocked_without_a_stone", UndertakerBurialGameTests::withoutAStone);
            TestFunctions.register(helper, "undertaker_burial_blocked_without_a_spot", UndertakerBurialGameTests::withoutASpot);
            TestFunctions.register(helper, "undertaker_burial_puts_the_dead_down_when_the_stone_is_gone",
                    UndertakerBurialGameTests::putsTheDeadDownWhenTheStoneIsGone);
            TestFunctions.register(helper, "undertaker_burial_skips_a_spot_that_is_built_on", UndertakerBurialGameTests::skipsABuiltOnSpot);
            TestFunctions.register(helper, "undertaker_burial_leaves_a_spot_built_on_midway", UndertakerBurialGameTests::leavesASpotBuiltOnMidway);
            TestFunctions.register(helper, "undertaker_burial_resumes_after_a_restart", UndertakerBurialGameTests::resumesAfterARestart);
            TestFunctions.register(helper, "undertaker_burial_put_down_with_the_mortuary", UndertakerBurialGameTests::putDownWithTheMortuary);
            TestFunctions.register(helper, "undertaker_burial_put_down_at_its_death", UndertakerBurialGameTests::putDownAtItsDeath);
            TestFunctions.register(helper, "undertaker_burial_put_down_with_the_job", UndertakerBurialGameTests::putDownWithTheJob);
            TestFunctions.register(helper, "undertaker_burial_ends_with_the_window", UndertakerBurialGameTests::endsWithTheWindow);
            TestFunctions.register(helper, "undertaker_burial_a_totem_still_revives", UndertakerBurialGameTests::aTotemStillRevives);
        });
    }

    // ---------------------------------------------------------------- fixtures

    /** A Mortuary with Gravestones in its storage, two grave spots and a chest as its drop-off, the Undertaker and one dead settler. */
    private record Yard(Fixture fixture, Container dropOff) {

        Settler undertaker() {
            return fixture.undertaker();
        }

        ServerLevel level() {
            return fixture.level();
        }
    }

    /** The Gravestones: they lie in the first free slot of the storage. */
    private static void stones(Container storage, int count) {
        for (int slot = 0; slot < storage.getContainerSize(); slot++) {
            if (storage.getItem(slot).isEmpty()) {
                storage.setItem(slot, new ItemStack(ModItems.GRAVESTONE.get(), count));
                return;
            }
        }
        throw new IllegalStateException("No free slot in the storage");
    }

    private static int stonesIn(Container storage) {
        return storage.countItem(ModItems.GRAVESTONE.get());
    }

    private static void spot(GameTestHelper helper, Fixture fixture, BlockPos spot, Direction facing) {
        helper.assertTrue(GraveSpots.toggle(SettlementData.get(fixture.level()), fixture.mortuary(), helper.absolutePos(spot), true, facing)
                == GraveSpots.Toggle.ADDED, "Grave spot set at " + spot);
    }

    /** A chest as the drop-off of the Mortuary: the scroll sets a container first as the collect inventory, then as the drop-off. */
    private static Container dropOff(GameTestHelper helper, Fixture fixture) {
        helper.setBlock(DROP_OFF, Blocks.CHEST);
        BlockPos chest = helper.absolutePos(DROP_OFF);
        SettlementData data = SettlementData.get(fixture.level());
        JobAssignments.cyclePoint(data, fixture.mortuary(), chest, false, true);
        helper.assertTrue(JobAssignments.cyclePoint(data, fixture.mortuary(), chest, false, true) == JobAssignments.PointResult.DROP_OFF,
                "The chest is the drop-off");
        return (Container) fixture.level().getBlockEntity(chest);
    }

    /** The yard with {@code stones} Gravestones and, when {@code spots} says so, the spots A (facing east) and B (facing west). */
    private static Yard yard(GameTestHelper helper, int stones, boolean spots) {
        Fixture fixture = UndertakerFetchGameTests.fixture(helper, UndertakerFetchGameTests.NEAR, 0);
        if (stones > 0) {
            stones(fixture.storage(), stones);
        }
        if (spots) {
            spot(helper, fixture, SPOT_A, Direction.EAST);
            spot(helper, fixture, SPOT_B, Direction.WEST);
        }
        return new Yard(fixture, dropOff(helper, fixture));
    }

    private static BlockPos stoneAt(GameTestHelper helper, BlockPos spot) {
        return helper.absolutePos(spot.above());
    }

    private static boolean standsAt(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).is(ModBlocks.GRAVESTONE.get());
    }

    private static boolean hasTheGear(Container chest) {
        return GEAR.stream().allMatch(item -> chest.countItem(item) == 1);
    }

    private static boolean says(Settler undertaker, ThoughtBubble bubble, net.minecraft.world.item.Item icon) {
        return undertaker.getWork().recentThoughts().stream().anyMatch(show -> show.bubble() == bubble && show.icon() == icon && show.on());
    }

    private static GravestoneBlockEntity grave(GameTestHelper helper, BlockPos at) {
        BlockEntity entity = helper.getLevel().getBlockEntity(at);
        helper.assertTrue(entity instanceof GravestoneBlockEntity, "A Gravestone block entity at " + at + ": " + entity);
        return (GravestoneBlockEntity) entity;
    }

    private static boolean sameSpots(List<WorkPoint> spots, BlockPos... expected) {
        return spots.stream().map(WorkPoint::pos).toList().equals(List.of(expected));
    }

    // ---------------------------------------------------------------- the burial

    /**
     * The whole way: the Undertaker carries the dead settler to the Mortuary, there is no Totem, so it buries it. It has no speed bonus
     * and no extra hearts on the way to the grave. The Gravestone stands on the first spot facing the way it was marked and holds the
     * dead settler; the record of the dead lists it as a grave at that position; the spot is used up; one Gravestone is gone from the
     * storage; and the Undertaker earned the EXP of the recovery and of the burial.
     */
    private static void buries(GameTestHelper helper) {
        Yard yard = yard(helper, STONES, true);
        Fixture fixture = yard.fixture();
        Settler undertaker = yard.undertaker();
        ServerLevel level = yard.level();
        BlockPos grave = stoneAt(helper, SPOT_A);
        double baseSpeed = undertaker.getAttributeValue(Attributes.MOVEMENT_SPEED);
        helper.startSequence()
                .thenExecute(() -> UndertakerFetchGameTests.decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.burying(undertaker), "It brought the dead settler to the Mortuary and buries it"))
                .thenExecute(() -> {
                    ShownJobGameTests.assertShows(helper, undertaker, ModJobs.UNDERTAKER.get());
                    helper.assertTrue(fixture.entry().filter(entry -> entry.state() == DeadState.CARRIED).isPresent(),
                            "Still carried on the record: " + fixture.entry());
                    helper.assertTrue(TestUndertaker.carriedId(undertaker).equals(Optional.of(fixture.victim().id())), "It still holds the dead settler");
                    helper.assertTrue(Math.abs(undertaker.getAttributeValue(Attributes.MOVEMENT_SPEED) - baseSpeed) < SPEED_EPSILON
                            && undertaker.getMaxAbsorption() == 0.0F, "No speed bonus and no extra hearts on the way to the grave");
                    helper.assertTrue(level.getBlockState(grave).isAir(), "No grave yet");
                })
                .thenWaitUntil(() -> helper.assertTrue(standsAt(level, grave), "The Gravestone stands on the first spot"))
                .thenExecute(() -> {
                    helper.assertTrue(level.getBlockState(grave).getValue(GravestoneBlock.FACING) == Direction.EAST, "It faces the way the spot was marked");
                    FallenSettler held = grave(helper, grave).grave().orElseThrow(() -> helper.assertionException("The Gravestone holds the dead settler"));
                    helper.assertTrue(held.settlerId().equals(fixture.victim().id()), "It holds the right one");
                    helper.assertTrue(fixture.entry().filter(entry -> entry.state() == DeadState.GRAVE && entry.pos().equals(grave)
                            && entry.claim().isEmpty()).isPresent(), "A grave on the record at the position of the stone: " + fixture.entry());
                    helper.assertTrue(sameSpots(GraveSpots.openSpots(SettlementData.get(level), fixture.mortuary()), helper.absolutePos(SPOT_B)),
                            "The used spot is gone from the list: " + GraveSpots.openSpots(SettlementData.get(level), fixture.mortuary()));
                    helper.assertTrue(stonesIn(fixture.storage()) == STONES - 1, "One Gravestone is used: " + stonesIn(fixture.storage()));
                    helper.assertFalse(TestUndertaker.carrying(undertaker), "The burial is over");
                    helper.assertTrue(fixture.living().isEmpty() && !UndertakerFetchGameTests.corpseOf(level, fixture.victim(), fixture.mortuary()),
                            "Neither alive nor a corpse");
                    helper.assertTrue(DoctorTreatmentGameTests.totalExp(undertaker, ModJobs.UNDERTAKER.get()) == 2 * UndertakerFetchGameTests.EXP_PER_STEP,
                            "100 EXP per Mortuary level for the recovery and again for the burial: "
                                    + DoctorTreatmentGameTests.totalExp(undertaker, ModJobs.UNDERTAKER.get()));
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /**
     * The burial takes the real 30 seconds: the Undertaker shows its own status, a bone and a bubble at the grave, and the Gravestone
     * does not stand before the time is up.
     */
    private static void ceremony(GameTestHelper helper) {
        Yard yard = yard(helper, STONES, true);
        Fixture fixture = yard.fixture();
        Settler undertaker = yard.undertaker();
        ServerLevel level = yard.level();
        BlockPos grave = stoneAt(helper, SPOT_A);
        long[] start = {UndertakerFetchGameTests.NO_CEREMONY};
        helper.startSequence()
                .thenExecute(() -> UndertakerFetchGameTests.decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.burying(undertaker), "It buries the dead settler"))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.ceremonyStart(undertaker) != UndertakerFetchGameTests.NO_CEREMONY,
                        "The ceremony at the grave starts: " + fixture.status()))
                .thenExecute(() -> {
                    start[0] = TestUndertaker.ceremonyStart(undertaker);
                    helper.assertTrue(fixture.status() == JobStatus.BURYING, "Its own status: " + fixture.status());
                    helper.assertTrue(undertaker.getItemBySlot(EquipmentSlot.MAINHAND).is(Items.BONE), "A bone in its hand");
                    helper.assertTrue(says(undertaker, ThoughtBubble.CARRYING, Items.BONE), "A carrying bubble");
                    helper.assertFalse(TestUndertaker.interruptible(level, undertaker), "No conversation meanwhile");
                    helper.assertFalse(TestUndertaker.teleportsWhenStuck(undertaker), "It is never teleported to a grave spot");
                })
                .thenWaitUntil(() -> helper.assertTrue(level.getGameTime() - start[0] >= UndertakerFetchGameTests.CEREMONY_TICKS - 100,
                        "The ceremony runs"))
                .thenExecute(() -> helper.assertTrue(level.getBlockState(grave).isAir() && TestUndertaker.burying(undertaker),
                        "No Gravestone before the 30 seconds are up"))
                .thenWaitUntil(() -> helper.assertTrue(standsAt(level, grave), "The Gravestone stands"))
                .thenExecute(() -> {
                    helper.assertTrue(level.getGameTime() - start[0] >= UndertakerFetchGameTests.CEREMONY_TICKS,
                            "After 30 seconds: " + (level.getGameTime() - start[0]));
                    helper.assertFalse(undertaker.getItemBySlot(EquipmentSlot.MAINHAND).is(Items.BONE), "The bone is put away");
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /** The gear goes to the drop-off before the walk to the grave, and the grave keeps the dead settler without it. */
    private static void gearGoesToTheDropOff(GameTestHelper helper) {
        Yard yard = yard(helper, STONES, true);
        Fixture fixture = yard.fixture();
        ServerLevel level = yard.level();
        BlockPos grave = stoneAt(helper, SPOT_A);
        helper.startSequence()
                .thenExecute(() -> UndertakerFetchGameTests.decide(yard.undertaker()))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.burying(yard.undertaker()), "It buries the dead settler"))
                .thenWaitUntil(() -> helper.assertTrue(hasTheGear(yard.dropOff()), "The gear is in the drop-off"))
                .thenExecute(() -> helper.assertTrue(level.getBlockState(grave).isAir(), "The gear comes first, then the grave"))
                .thenWaitUntil(() -> helper.assertTrue(standsAt(level, grave), "The Gravestone stands"))
                .thenExecute(() -> {
                    FallenSettler held = grave(helper, grave).grave().orElseThrow();
                    helper.assertTrue(held.gear(level).stream().allMatch(ItemStack::isEmpty), "The grave holds no gear: " + held.gear(level));
                    helper.assertTrue(hasTheGear(yard.dropOff()), "The gear is still in the drop-off, once");
                    helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(fixture.mortuary()).inflate(UndertakerFetchGameTests.SEARCH_RANGE))
                            .isEmpty(), "No gear dropped on the ground");
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /**
     * A full drop-off stops the burial where it is: the Undertaker shows it, keeps the gear and the dead settler, and goes on once
     * there is room again and the player asks it to try again.
     */
    private static void dropOffFull(GameTestHelper helper) {
        Yard yard = yard(helper, STONES, true);
        Fixture fixture = yard.fixture();
        Settler undertaker = yard.undertaker();
        ServerLevel level = yard.level();
        BlockPos grave = stoneAt(helper, SPOT_A);
        for (int slot = 0; slot < CHEST_SLOTS; slot++) {
            yard.dropOff().setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
        }
        helper.startSequence()
                .thenExecute(() -> UndertakerFetchGameTests.decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(fixture.status() == JobStatus.DROP_OFF_FULL, "The drop-off is full: " + fixture.status()))
                .thenExecute(() -> {
                    helper.assertTrue(TestUndertaker.burying(undertaker), "It still holds the dead settler");
                    helper.assertTrue(level.getBlockState(grave).isAir(), "No grave while the gear is not delivered");
                    helper.assertTrue(yard.dropOff().countItem(Items.IRON_SWORD) == 0, "The gear is not in the drop-off");
                    helper.assertTrue(fixture.entry().filter(entry -> entry.state() == DeadState.CARRIED).isPresent(), "Still carried on the record");
                    yard.dropOff().clearContent();
                    helper.assertTrue(undertaker.getWork().tryAgain(fixture.mortuary()), "The player asks it to try again");
                    UndertakerFetchGameTests.decide(undertaker);
                })
                .thenWaitUntil(() -> helper.assertTrue(standsAt(level, grave), "The Gravestone stands after the gear is delivered"))
                .thenExecute(() -> {
                    helper.assertTrue(hasTheGear(yard.dropOff()), "The gear is in the drop-off");
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    // ---------------------------------------------------------------- what blocks it

    /**
     * Without a Totem and without a Gravestone in the storage the Undertaker does not go for the corpse: the job is blocked with the
     * problem bubble. With a stone it fetches and buries.
     */
    private static void withoutAStone(GameTestHelper helper) {
        Yard yard = yard(helper, 0, true);
        Fixture fixture = yard.fixture();
        Settler undertaker = yard.undertaker();
        ServerLevel level = yard.level();
        BlockPos grave = stoneAt(helper, SPOT_A);
        helper.startSequence()
                .thenExecute(() -> UndertakerFetchGameTests.decide(undertaker))
                .thenExecute(() -> {
                    helper.assertTrue(fixture.status() == JobStatus.MISSING_INPUTS, "Missing materials: " + fixture.status());
                    helper.assertTrue(says(undertaker, ThoughtBubble.MISSING_INPUTS, ModItems.GRAVESTONE.get()),
                            "A problem bubble with the Gravestone: " + undertaker.getWork().recentThoughts());
                    helper.assertFalse(UndertakerFetchGameTests.busy(undertaker), "It does not go for the corpse");
                    helper.assertFalse(fixture.victim().corpse().isRemoved(), "The corpse lies where it lay");
                    helper.assertTrue(fixture.entry().filter(entry -> entry.state() == DeadState.CORPSE && entry.claim().isEmpty()).isPresent(),
                            "Not claimed: " + fixture.entry());
                    stones(fixture.storage(), 1);
                    helper.assertTrue(undertaker.getWork().tryAgain(fixture.mortuary()), "The player asks it to try again");
                    UndertakerFetchGameTests.decide(undertaker);
                })
                .thenWaitUntil(() -> helper.assertTrue(standsAt(level, grave), "With a Gravestone it fetches and buries"))
                .thenExecute(() -> {
                    helper.assertTrue(stonesIn(fixture.storage()) == 0, "The only stone is used: " + stonesIn(fixture.storage()));
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /** With a Gravestone but no grave spot the job is blocked with its own reason; a new spot lets it go on. */
    private static void withoutASpot(GameTestHelper helper) {
        Yard yard = yard(helper, STONES, false);
        Fixture fixture = yard.fixture();
        Settler undertaker = yard.undertaker();
        ServerLevel level = yard.level();
        BlockPos grave = stoneAt(helper, SPOT_A);
        helper.startSequence()
                .thenExecute(() -> UndertakerFetchGameTests.decide(undertaker))
                .thenExecute(() -> {
                    helper.assertTrue(fixture.status() == JobStatus.BLOCKED, "Blocked: " + fixture.status());
                    helper.assertTrue(says(undertaker, ThoughtBubble.BLOCKED, ModItems.GRAVESTONE.get()), "A problem bubble with the Gravestone: "
                            + undertaker.getWork().recentThoughts());
                    helper.assertFalse(UndertakerFetchGameTests.busy(undertaker), "It does not go for the corpse");
                    helper.assertFalse(fixture.victim().corpse().isRemoved(), "The corpse lies where it lay");
                    spot(helper, fixture, SPOT_A, Direction.SOUTH);
                    helper.assertTrue(undertaker.getWork().tryAgain(fixture.mortuary()), "The player asks it to try again");
                    UndertakerFetchGameTests.decide(undertaker);
                })
                .thenWaitUntil(() -> helper.assertTrue(standsAt(level, grave), "With a spot it fetches and buries"))
                .thenExecute(() -> {
                    helper.assertTrue(level.getBlockState(grave).getValue(GravestoneBlock.FACING) == Direction.SOUTH, "It faces the way the new spot was marked");
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /**
     * The Gravestone is taken out of the storage while the Undertaker is on its way to the spot: it does not wait with the dead settler
     * in its arms for the end of the window but lays it down, so the corpse is there for any Undertaker again, and it may talk to others
     * meanwhile. Once a stone is back it fetches and buries it.
     */
    private static void putsTheDeadDownWhenTheStoneIsGone(GameTestHelper helper) {
        Yard yard = yard(helper, 1, true);
        Fixture fixture = yard.fixture();
        Settler undertaker = yard.undertaker();
        ServerLevel level = yard.level();
        helper.startSequence()
                .thenExecute(() -> UndertakerFetchGameTests.decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.burying(undertaker), "It buries the dead settler"))
                .thenExecute(() -> {
                    fixture.storage().clearContent();
                    UndertakerFetchGameTests.decide(undertaker);
                })
                .thenWaitUntil(() -> helper.assertTrue(UndertakerFetchGameTests.corpseOf(level, fixture.victim(), fixture.mortuary()),
                        "A corpse lies there again: " + fixture.status()))
                .thenExecute(() -> {
                    helper.assertFalse(TestUndertaker.burying(undertaker), "The burial is over");
                    helper.assertFalse(TestUndertaker.carrying(undertaker), "It carries nobody: it may talk to others again");
                    helper.assertTrue(fixture.entry().filter(entry -> entry.state() == DeadState.CORPSE && entry.claim().isEmpty()).isPresent(),
                            "A corpse on the record, claimed by nobody: " + fixture.entry());
                    helper.assertFalse(standsAt(level, stoneAt(helper, SPOT_A)) || standsAt(level, stoneAt(helper, SPOT_B)), "No grave");
                    stones(fixture.storage(), 1);
                    helper.assertTrue(undertaker.getWork().tryAgain(fixture.mortuary()), "The player asks it to try again");
                    UndertakerFetchGameTests.decide(undertaker);
                })
                .thenWaitUntil(() -> helper.assertTrue(standsAt(level, stoneAt(helper, SPOT_A)), "With a new stone it fetches and buries it"))
                .thenExecute(() -> fixture.cleanUp(helper))
                .thenSucceed();
    }

    /** A spot with a block above it is left alone: nothing is destroyed and the next spot gets the grave. */
    private static void skipsABuiltOnSpot(GameTestHelper helper) {
        Yard yard = yard(helper, STONES, true);
        Fixture fixture = yard.fixture();
        ServerLevel level = yard.level();
        helper.setBlock(SPOT_A.above(), Blocks.DIRT);
        helper.startSequence()
                .thenExecute(() -> UndertakerFetchGameTests.decide(yard.undertaker()))
                .thenWaitUntil(() -> helper.assertTrue(standsAt(level, stoneAt(helper, SPOT_B)), "The grave goes to the next spot"))
                .thenExecute(() -> {
                    helper.assertTrue(level.getBlockState(stoneAt(helper, SPOT_A)).is(Blocks.DIRT), "The block above the first spot is untouched");
                    helper.assertTrue(level.getBlockState(stoneAt(helper, SPOT_B)).getValue(GravestoneBlock.FACING) == Direction.WEST, "Facing west as marked");
                    helper.assertTrue(sameSpots(GraveSpots.openSpots(SettlementData.get(level), fixture.mortuary()), helper.absolutePos(SPOT_A)),
                            "The built-on spot stays on the list for later");
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /** A block that appears on the spot while the Undertaker is on its way is never destroyed: it goes to the next spot. */
    private static void leavesASpotBuiltOnMidway(GameTestHelper helper) {
        Yard yard = yard(helper, STONES, true);
        Fixture fixture = yard.fixture();
        Settler undertaker = yard.undertaker();
        ServerLevel level = yard.level();
        helper.startSequence()
                .thenExecute(() -> UndertakerFetchGameTests.decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.burying(undertaker)
                        && ServiceGameTests.horizontalDistance(helper, undertaker, SPOT_A) < NEAR_THE_SPOT_BLOCKS, "It is on its way to the first spot"))
                .thenExecute(() -> helper.setBlock(SPOT_A.above(), Blocks.DIRT))
                .thenWaitUntil(() -> helper.assertTrue(standsAt(level, stoneAt(helper, SPOT_B)), "The grave goes to the next spot"))
                .thenExecute(() -> {
                    helper.assertTrue(level.getBlockState(stoneAt(helper, SPOT_A)).is(Blocks.DIRT), "The block above the first spot is untouched");
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    // ---------------------------------------------------------------- a restart and the ways it ends

    /**
     * The burial is saved with the settler: after a restart it goes on where it was, hands the gear in once and ends with the
     * Gravestone.
     */
    private static void resumesAfterARestart(GameTestHelper helper) {
        Yard yard = yard(helper, STONES, true);
        Fixture fixture = yard.fixture();
        Settler undertaker = yard.undertaker();
        ServerLevel level = yard.level();
        BlockPos grave = stoneAt(helper, SPOT_A);
        WorkSave.BuffersSnapshot[] saved = new WorkSave.BuffersSnapshot[1];
        helper.startSequence()
                .thenExecute(() -> UndertakerFetchGameTests.decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.burying(undertaker), "It buries the dead settler"))
                .thenExecute(() -> {
                    JsonOps ops = JsonOps.INSTANCE;
                    WorkSave.BuffersSnapshot snapshot = undertaker.getWork().snapshot();
                    saved[0] = WorkSave.BuffersSnapshot.CODEC.parse(ops, WorkSave.BuffersSnapshot.CODEC.encodeStart(ops, snapshot).getOrThrow()).getOrThrow();
                    CarriedDead carried = saved[0].carried().orElseThrow(() -> helper.assertionException("The burial is saved"));
                    helper.assertTrue(carried.burying() && carried.dead().settlerId().equals(fixture.victim().id())
                            && carried.mortuary().equals(fixture.mortuary()), "It is saved as a burial of the dead settler");
                    helper.assertTrue(carried.dead().gear(level).stream().allMatch(ItemStack::isEmpty), "The saved dead settler has no gear any more");
                    undertaker.getWork().restore(new WorkSave.BuffersSnapshot(snapshot.entries(), snapshot.workPlaces(), snapshot.scans(),
                            snapshot.catchUp(), snapshot.trip(), Optional.empty()));
                    helper.assertFalse(TestUndertaker.burying(undertaker), "Nothing to bury without the save");
                    undertaker.getWork().restore(saved[0]);
                    helper.assertTrue(TestUndertaker.burying(undertaker) && TestUndertaker.carriedId(undertaker).equals(Optional.of(fixture.victim().id())),
                            "It buries the dead settler again after the restart");
                })
                .thenWaitUntil(() -> helper.assertTrue(standsAt(level, grave), "The Gravestone stands"))
                .thenExecute(() -> {
                    helper.assertTrue(hasTheGear(yard.dropOff()), "The gear came to the drop-off, once");
                    helper.assertTrue(grave(helper, grave).grave().map(FallenSettler::settlerId).equals(Optional.of(fixture.victim().id())),
                            "The grave holds the dead settler");
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /** What a test does to end the burial, and what it expects: the dead settler lies as a corpse again, free for any Undertaker. */
    private static void putDownTest(GameTestHelper helper, Consumer<Yard> cause) {
        Yard yard = yard(helper, STONES, true);
        Fixture fixture = yard.fixture();
        ServerLevel level = yard.level();
        helper.startSequence()
                .thenExecute(() -> UndertakerFetchGameTests.decide(yard.undertaker()))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.burying(yard.undertaker()), "It buries the dead settler"))
                .thenExecute(() -> cause.accept(yard))
                .thenWaitUntil(() -> helper.assertTrue(UndertakerFetchGameTests.corpseOf(level, fixture.victim(), fixture.mortuary()), "A corpse lies there again"))
                .thenExecute(() -> {
                    helper.assertFalse(TestUndertaker.burying(yard.undertaker()), "The burial is over");
                    helper.assertTrue(fixture.entry().filter(entry -> entry.state() == DeadState.CORPSE && entry.claim().isEmpty()).isPresent(),
                            "A corpse on the record, claimed by nobody: " + fixture.entry());
                    helper.assertTrue(fixture.living().isEmpty(), "Not revived");
                    helper.assertFalse(standsAt(level, stoneAt(helper, SPOT_A)) || standsAt(level, stoneAt(helper, SPOT_B)), "No grave");
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    private static void putDownWithTheMortuary(GameTestHelper helper) {
        putDownTest(helper, yard -> yard.level().destroyBlock(yard.fixture().mortuary(), false));
    }

    private static void putDownAtItsDeath(GameTestHelper helper) {
        putDownTest(helper, yard -> yard.undertaker().kill(yard.level()));
    }

    private static void putDownWithTheJob(GameTestHelper helper) {
        putDownTest(helper, yard -> SettlementWorld.unassign(yard.level(), yard.fixture().mortuary(), yard.undertaker()));
    }

    /**
     * The window of the dead settler ends while the Undertaker buries it: the burial ends, the dead settler is off the record and the
     * players near it hear so. The clock is moved by hand, so the test has an environment of its own.
     */
    private static void endsWithTheWindow(GameTestHelper helper) {
        Yard yard = yard(helper, STONES, true);
        Fixture fixture = yard.fixture();
        Settler undertaker = yard.undertaker();
        ServerLevel level = yard.level();
        long clockBefore = level.getOverworldClockTime();
        long overTheWindow = (CorpseRules.get().windowDays() + 2L) * DayClock.DAY_TICKS;
        helper.startSequence()
                .thenExecute(() -> UndertakerFetchGameTests.decide(undertaker))
                .thenWaitUntil(() -> helper.assertTrue(TestUndertaker.burying(undertaker), "It buries the dead settler"))
                .thenExecute(() -> {
                    fixture.heard().clear();
                    UndertakerFetchGameTests.setClock(level, clockBefore + overTheWindow);
                })
                .thenWaitUntil(() -> helper.assertFalse(TestUndertaker.burying(undertaker), "The burial ends"))
                .thenExecute(() -> {
                    UndertakerFetchGameTests.setClock(level, clockBefore);
                    helper.assertTrue(fixture.entry().isEmpty(), "Off the record: " + fixture.entry());
                    helper.assertTrue(fixture.living().isEmpty() && !UndertakerFetchGameTests.corpseOf(level, fixture.victim(), fixture.mortuary()),
                            "Neither alive nor a corpse");
                    helper.assertFalse(standsAt(level, stoneAt(helper, SPOT_A)), "No grave");
                    helper.assertTrue(stonesIn(fixture.storage()) == STONES, "No Gravestone is used");
                    helper.assertTrue(UndertakerFetchGameTests.says(fixture.heard(), EXPIRED_LINE), "The players near it hear that it is gone: " + fixture.heard());
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /** With a Totem in the storage the Undertaker still revives, whatever the stock of Gravestones and the spots are. */
    private static void aTotemStillRevives(GameTestHelper helper) {
        Fixture fixture = UndertakerFetchGameTests.fixture(helper, UndertakerFetchGameTests.NEAR, 1);
        helper.startSequence()
                .thenExecute(() -> UndertakerFetchGameTests.decide(fixture.undertaker()))
                .thenWaitUntil(() -> helper.assertTrue(fixture.living().isPresent(), "The settler stands up: " + fixture.status()))
                .thenExecute(() -> {
                    helper.assertFalse(TestUndertaker.burying(fixture.undertaker()), "No burial");
                    helper.assertTrue(fixture.entry().isEmpty(), "Off the record of the dead: " + fixture.entry());
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

}
