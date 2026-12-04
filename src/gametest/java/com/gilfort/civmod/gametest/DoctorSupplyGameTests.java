package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.job.TestDoctor;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Holds;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Doctor's supply (vault {@code Jobs/Doctor.md}, spec #368, ticket #371): water bottles, kelp and potions
 * from the Home Clerk into the collect inventory, the requests for what is missing and the empty bottles. The Infirmary is
 * on level 5 (8 water bottles, 64 kelp, 8 healing and 8 regeneration potions) unless a test sets another level.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class DoctorSupplyGameTests {

    private static final BlockPos STORE = new BlockPos(4, 1, 1);
    private static final BlockPos INFIRMARY = new BlockPos(1, 1, 8);
    private static final BlockPos COLLECT_CHEST = new BlockPos(3, 1, 8);
    private static final BlockPos DROP_CHEST = new BlockPos(5, 1, 8);
    /** The corner of the test floor that is furthest from the test origin. */
    private static final BlockPos FAR_CORNER = new BlockPos(8, 1, 12);

    private DoctorSupplyGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "doctor_supply_from_store", DoctorSupplyGameTests::fromStore);
            register(helper, "doctor_supply_asks_for_missing", DoctorSupplyGameTests::asksForMissing);
            register(helper, "doctor_supply_arrives_after_asking", DoctorSupplyGameTests::arrivesAfterAsking);
            register(helper, "doctor_supply_made_for_doctor", DoctorSupplyGameTests::madeForDoctor);
            register(helper, "doctor_supply_empty_bottle", DoctorSupplyGameTests::emptyBottle);
            register(helper, "doctor_supply_shared_by_doctors", DoctorSupplyGameTests::sharedByDoctors);
            register(helper, "doctor_supply_requests_end", DoctorSupplyGameTests::requestsEnd);
            register(helper, "doctor_supply_claimed_part_is_coming", DoctorSupplyGameTests::claimedPartIsComing);
            register(helper, "doctor_supply_refill_below_half", DoctorSupplyGameTests::refillBelowHalf);
            register(helper, "doctor_supply_empties_in_one_trip", DoctorSupplyGameTests::emptiesInOneTrip);
            register(helper, "doctor_supply_empties_after_work", DoctorSupplyGameTests::emptiesAfterWork);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** A working Clerk with its store and, some blocks away, a Doctor at its Infirmary that collects in a chest. */
    record Ward(GameTestHelper helper, Settlement settlement, BlockPos clerk, BlockPos infirmary, Settler doctor, List<long[]> forced) {

        ReservedFor me() {
            return ReservedFor.settler(doctor.getUUID());
        }

        /** The requests the Doctor posted. */
        List<Request> requests() {
            return settlement.requests().stream().filter(request -> request.reservedFor().filter(me()::equals).isPresent()).toList();
        }

        int collected(Predicate<ItemStack> kind) {
            return count(helper, COLLECT_CHEST, kind);
        }

        int stored(Predicate<ItemStack> kind) {
            return count(helper, STORE, kind);
        }

        void decide() {
            doctor.getWork().decideNow(helper.getLevel());
        }

        void close() {
            doctor.discard();
            forced.forEach(chunk -> helper.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false));
        }
    }

    private static Ward ward(GameTestHelper helper, ItemStack... store) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, FAR_CORNER);
        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        put(helper, STORE, store);
        for (int x = 0; x <= FAR_CORNER.getX(); x++) {
            for (int z = 0; z <= FAR_CORNER.getZ(); z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        TestSettlements.setBlock(helper, INFIRMARY, ModBlocks.INFIRMARY.get());
        BlockPos infirmary = helper.absolutePos(INFIRMARY);
        SettlementData data = SettlementData.get(level);
        setInfirmaryLevel(helper, 5);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        helper.setBlock(COLLECT_CHEST, Blocks.CHEST);
        helper.assertTrue(JobAssignments.cyclePoint(data, infirmary, helper.absolutePos(COLLECT_CHEST), false, true)
                == JobAssignments.PointResult.COLLECT, "The collect inventory is set");
        return new Ward(helper, settlement, clerk, infirmary, doctor(helper, "Doc", new BlockPos(2, 1, 7)), forced);
    }

    /** A fed settler next to the Infirmary that takes the Doctor job there. */
    private static Settler doctor(GameTestHelper helper, String name, BlockPos spawn) {
        BlockPos infirmary = helper.absolutePos(INFIRMARY);
        Settler settler = GathererGameTests.settler(helper, infirmary, spawn, name);
        settler.getFood().setLevel(20);
        settler.getFood().setMorningDay(Math.floorDiv(helper.getLevel().getOverworldClockTime(), 24000L));
        helper.assertTrue(SettlementWorld.assign(helper.getLevel(), infirmary, settler, ModJobs.DOCTOR.get()) == JobAssignments.AssignResult.OK,
                "Doctor assigned");
        return settler;
    }

    /** Sets the Infirmary level on the block as well, which otherwise puts its own level back into the settlement. */
    private static void setInfirmaryLevel(GameTestHelper helper, int level) {
        helper.getBlockEntity(INFIRMARY, JobBlockEntity.class).setJobLevel(level);
        SettlementManager.setLevel(SettlementData.get(helper.getLevel()), helper.absolutePos(INFIRMARY), level, SettlementManager.Listener.NONE);
    }

    /** Fills the collect chest with exactly these stacks. */
    private static void refill(GameTestHelper helper, ItemStack... stacks) {
        ((Container) helper.getLevel().getBlockEntity(helper.absolutePos(COLLECT_CHEST))).clearContent();
        put(helper, COLLECT_CHEST, stacks);
    }

    private static void put(GameTestHelper helper, BlockPos chest, ItemStack... stacks) {
        Container container = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(chest));
        for (ItemStack stack : stacks) {
            for (int slot = 0; slot < container.getContainerSize(); slot++) {
                if (container.getItem(slot).isEmpty()) {
                    container.setItem(slot, stack.copy());
                    break;
                }
            }
        }
    }

    private static int count(GameTestHelper helper, BlockPos chest, Predicate<ItemStack> kind) {
        Container container = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(chest));
        int count = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            if (kind.test(container.getItem(slot))) {
                count += container.getItem(slot).getCount();
            }
        }
        return count;
    }

    private static ItemStack potion(Holder<Potion> potion) {
        return PotionContents.createItemStack(Items.POTION, potion);
    }

    private static Predicate<ItemStack> isPotion(Holder<Potion> potion) {
        return ItemKey.of(potion(potion))::matches;
    }

    private static ItemStack[] bottles(Holder<Potion> potion, int count) {
        ItemStack[] stacks = new ItemStack[count];
        for (int i = 0; i < count; i++) {
            stacks[i] = potion(potion);
        }
        return stacks;
    }

    private static ItemStack[] join(ItemStack[]... parts) {
        return java.util.Arrays.stream(parts).flatMap(java.util.Arrays::stream).toArray(ItemStack[]::new);
    }

    /**
     * The store holds more than a level 3 Doctor takes, healing and regeneration in two strengths each, and potions it has no
     * use for. The Doctor ends up with 4 water bottles, 64 kelp, 4 healing and 4 regeneration potions in its collect chest;
     * the splash, lingering and awkward potions stay in the store and nothing is asked for.
     */
    private static void fromStore(GameTestHelper helper) {
        ItemStack splash = PotionContents.createItemStack(Items.SPLASH_POTION, Potions.HEALING);
        ItemStack lingering = PotionContents.createItemStack(Items.LINGERING_POTION, Potions.REGENERATION);
        Ward ward = ward(helper, join(
                bottles(Potions.WATER, 5), new ItemStack[] {new ItemStack(Items.KELP, 64), new ItemStack(Items.KELP, 6), splash, lingering,
                        potion(Potions.AWKWARD)},
                bottles(Potions.HEALING, 2), bottles(Potions.STRONG_HEALING, 3),
                bottles(Potions.REGENERATION, 2), bottles(Potions.LONG_REGENERATION, 3)));
        setInfirmaryLevel(helper, 3);
        Predicate<ItemStack> healing = isPotion(Potions.HEALING).or(isPotion(Potions.STRONG_HEALING));
        Predicate<ItemStack> regeneration = isPotion(Potions.REGENERATION).or(isPotion(Potions.LONG_REGENERATION));
        helper.succeedWhen(() -> {
            ward.decide();
            helper.assertValueEqual(ward.collected(isPotion(Potions.WATER)), 4, "Water bottles");
            helper.assertValueEqual(ward.collected(stack -> stack.is(Items.KELP)), 64, "Kelp");
            helper.assertValueEqual(ward.collected(healing), 4, "Healing potions");
            helper.assertValueEqual(ward.collected(regeneration), 4, "Regeneration potions");
            helper.assertValueEqual(ward.stored(stack -> stack.is(Items.SPLASH_POTION) || stack.is(Items.LINGERING_POTION)
                    || isPotion(Potions.AWKWARD).test(stack)), 3, "Potions the Doctor has no use for stay in the store");
            helper.assertTrue(ward.requests().isEmpty(), "Nothing is asked for: " + ward.requests());
            ward.close();
        });
    }

    /**
     * With an empty store the Doctor asks its Home Clerk for each kind it lacks, reserved for itself, as the plain potion.
     * What already lies in its chest counts, a potion without healing effect does not, and neither does a Regeneration
     * potion too short for a single heal, which is never opened.
     */
    private static void asksForMissing(GameTestHelper helper) {
        Ward ward = ward(helper);
        ItemStack tooShort = new ItemStack(Items.POTION);
        tooShort.set(DataComponents.POTION_CONTENTS, new PotionContents(Optional.empty(), Optional.empty(),
                List.of(new MobEffectInstance(MobEffects.REGENERATION, 40)), Optional.empty()));
        put(helper, COLLECT_CHEST, potion(Potions.WATER), potion(Potions.STRONG_HEALING), potion(Potions.AWKWARD), tooShort);
        helper.succeedWhen(() -> {
            ward.decide();
            helper.assertValueEqual(ward.requests().size(), 4, "One request per kind");
            assertAsked(helper, ward, potion(Potions.WATER), 7);
            assertAsked(helper, ward, new ItemStack(Items.KELP), 64);
            assertAsked(helper, ward, potion(Potions.HEALING), 7);
            assertAsked(helper, ward, potion(Potions.REGENERATION), 8);
            helper.assertTrue(ward.requests().stream().allMatch(request -> request.target().equals(Optional.of(ward.clerk()))),
                    "They go to the Home Clerk");
            ward.decide();
            helper.assertValueEqual(ward.requests().size(), 4, "Nothing is asked twice");
            ward.close();
        });
    }

    private static void assertAsked(GameTestHelper helper, Ward ward, ItemStack item, int amount) {
        helper.assertTrue(ward.requests().stream().anyMatch(request -> request.item().matches(item) && request.amount() == amount),
                amount + " of " + ItemKey.of(item) + " asked for: " + ward.requests());
    }

    /**
     * Kelp that a collecting Job brings to the store after the Doctor asked is taken from there: the request shrinks by it
     * and is gone once nothing is open. A stronger potion than the asked one counts too.
     */
    private static void arrivesAfterAsking(GameTestHelper helper) {
        Ward ward = ward(helper);
        Predicate<ItemStack> kelp = stack -> stack.is(Items.KELP);
        helper.startSequence()
                .thenExecute(() -> {
                    ward.decide();
                    helper.assertValueEqual(ward.requests().size(), 4, "Asked for everything");
                    put(helper, STORE, new ItemStack(Items.KELP, 3), potion(Potions.STRONG_HEALING));
                })
                .thenWaitUntil(() -> {
                    ward.decide();
                    helper.assertValueEqual(ward.collected(kelp), 3, "Kelp taken from the store");
                    helper.assertValueEqual(ward.collected(isPotion(Potions.STRONG_HEALING)), 1, "The strong potion taken from the store");
                    assertAsked(helper, ward, new ItemStack(Items.KELP), 61);
                    assertAsked(helper, ward, potion(Potions.HEALING), 7);
                })
                .thenExecute(() -> put(helper, STORE, new ItemStack(Items.KELP, 64)))
                .thenWaitUntil(() -> {
                    ward.decide();
                    helper.assertValueEqual(ward.collected(kelp), 64, "Filled up to 64, not more");
                    helper.assertValueEqual(ward.stored(kelp), 3, "The rest stays in the store");
                    helper.assertTrue(ward.requests().stream().noneMatch(request -> request.item().is(Items.KELP)),
                            "No kelp asked for: " + ward.requests());
                })
                .thenExecute(ward::close)
                .thenSucceed();
    }

    /**
     * What a producer made for the Doctor waits at the Clerk held for it: the water bottles are handed over and the potions
     * of the other kinds stay free and are not mixed up with them.
     */
    private static void madeForDoctor(GameTestHelper helper) {
        Ward ward = ward(helper);
        ward.decide();
        put(helper, STORE, bottles(Potions.WATER, 2));
        Holds.hold(ward.settlement(), ward.clerk(), ward.me(), ItemKey.of(potion(Potions.WATER)), 2);
        ward.decide();
        helper.assertValueEqual(ward.collected(isPotion(Potions.WATER)), 2, "The held water bottles are handed over");
        helper.assertTrue(Holds.heldFor(ward.settlement(), ward.me()).isEmpty(), "Nothing is held any more");
        assertAsked(helper, ward, potion(Potions.HEALING), 8);
        assertAsked(helper, ward, potion(Potions.REGENERATION), 8);
        ward.close();
        helper.succeed();
    }

    /**
     * A used dose takes a water bottle and kelp from the collect chest; on level 1 (2 water bottles) a single empty glass
     * bottle already goes to the drop-off point. Without kelp no dose is there and the water bottle stays.
     */
    private static void emptyBottle(GameTestHelper helper) {
        Ward ward = ward(helper);
        setInfirmaryLevel(helper, 1);
        dropChest(ward);
        put(helper, COLLECT_CHEST, potion(Potions.WATER), potion(Potions.WATER), new ItemStack(Items.KELP));
        helper.assertTrue(TestDoctor.useDose(helper.getLevel(), ward.doctor(), ward.infirmary()), "A dose is used");
        helper.assertValueEqual(ward.collected(isPotion(Potions.WATER)), 1, "One water bottle is left");
        helper.assertValueEqual(ward.collected(stack -> stack.is(Items.KELP)), 0, "The kelp is used up");
        helper.assertFalse(TestDoctor.useDose(helper.getLevel(), ward.doctor(), ward.infirmary()), "No kelp, no dose");
        helper.assertValueEqual(ward.collected(isPotion(Potions.WATER)), 1, "The water bottle stays");
        helper.succeedWhen(() -> {
            helper.assertValueEqual(count(helper, DROP_CHEST, stack -> stack.is(Items.GLASS_BOTTLE)), 1, "The empty bottle at the drop-off point");
            ward.close();
        });
    }

    /** Sets the drop-off point of the Infirmary to a chest, keeping the collect chest. */
    private static void dropChest(Ward ward) {
        ward.helper().setBlock(DROP_CHEST, Blocks.CHEST);
        point(ward, DROP_CHEST, JobAssignments.PointResult.COLLECT);
        point(ward, DROP_CHEST, JobAssignments.PointResult.DROP_OFF);
        point(ward, COLLECT_CHEST, JobAssignments.PointResult.COLLECT);
    }

    private static void point(Ward ward, BlockPos chest, JobAssignments.PointResult expected) {
        JobAssignments.PointResult result = JobAssignments.cyclePoint(SettlementData.get(ward.helper().getLevel()), ward.infirmary(),
                ward.helper().absolutePos(chest), false, true);
        ward.helper().assertTrue(result == expected, "Point " + expected + ": " + result);
    }

    /**
     * The stock belongs to the Infirmary: on level 3 (4 bottles of each kind) a second Doctor there asks for nothing the
     * first one asked for already.
     */
    private static void sharedByDoctors(GameTestHelper helper) {
        Ward ward = ward(helper);
        setInfirmaryLevel(helper, 3);
        Settler second = doctor(helper, "Second", new BlockPos(2, 1, 9));
        ward.decide();
        second.getWork().decideNow(helper.getLevel());
        helper.assertValueEqual(ward.settlement().requests().size(), 4, "One request per kind for the Infirmary: " + ward.settlement().requests());
        assertAsked(helper, ward, potion(Potions.WATER), 4);
        assertAsked(helper, ward, new ItemStack(Items.KELP), 64);
        assertAsked(helper, ward, potion(Potions.HEALING), 4);
        second.discard();
        ward.close();
        helper.succeed();
    }

    /**
     * What a producer already works on is coming: the store gives only the rest of the 8 water bottles, so the Doctor does
     * not end up with more once the producer delivers.
     */
    private static void claimedPartIsComing(GameTestHelper helper) {
        Ward ward = ward(helper);
        Predicate<ItemStack> water = isPotion(Potions.WATER);
        helper.startSequence()
                .thenExecute(() -> {
                    ward.decide();
                    Request asked = ward.requests().stream().filter(request -> request.item().matches(potion(Potions.WATER))).findFirst().orElseThrow();
                    Requests.claim(SettlementData.get(helper.getLevel()), ward.settlement(), asked.id(), UUID.randomUUID(), "Bottler", 5);
                    put(helper, STORE, bottles(Potions.WATER, 8));
                })
                .thenWaitUntil(() -> {
                    ward.decide();
                    helper.assertValueEqual(ward.collected(water), 3, "Only what nobody works on");
                })
                .thenIdle(5)
                .thenExecute(() -> {
                    ward.decide();
                    helper.assertValueEqual(ward.collected(water), 3, "Still 3: the other 5 are coming");
                    helper.assertValueEqual(ward.stored(water), 5, "The rest stays in the store");
                    ward.close();
                })
                .thenSucceed();
    }

    /** A request shrinks and ends as the stock of its kind fills up, here by hand, and every request ends with the Doctor's job. */
    private static void requestsEnd(GameTestHelper helper) {
        Ward ward = ward(helper);
        helper.startSequence()
                .thenExecute(() -> {
                    ward.decide();
                    helper.assertValueEqual(ward.requests().size(), 4, "Asked for everything");
                    put(helper, COLLECT_CHEST, new ItemStack(Items.KELP, 3));
                })
                .thenWaitUntil(() -> {
                    ward.decide();
                    assertAsked(helper, ward, new ItemStack(Items.KELP), 61);
                })
                .thenExecute(() -> put(helper, COLLECT_CHEST, new ItemStack(Items.KELP, 61)))
                .thenWaitUntil(() -> {
                    ward.decide();
                    helper.assertValueEqual(ward.requests().size(), 3, "The request for kelp ends");
                })
                .thenExecute(() -> {
                    ward.doctor().removeJob(ward.infirmary());
                    helper.assertTrue(ward.requests().isEmpty(), "Every request ends with the job: " + ward.requests());
                    ward.close();
                })
                .thenSucceed();
    }

    /**
     * Nothing is asked for while a kind is at half its number or more: 4 of 8 water bottles and 32 of 64 kelp are enough.
     * Below half the Doctor asks for the whole rest.
     */
    private static void refillBelowHalf(GameTestHelper helper) {
        Ward ward = ward(helper);
        helper.startSequence()
                .thenExecute(() -> refill(helper, join(bottles(Potions.WATER, 4), bottles(Potions.HEALING, 7), bottles(Potions.REGENERATION, 8),
                        new ItemStack[] {new ItemStack(Items.KELP, 32)})))
                // The new chest content is seen from the next ticks on.
                .thenIdle(2)
                .thenExecute(() -> {
                    ward.decide();
                    helper.assertTrue(ward.requests().isEmpty(), "Half or more of everything: " + ward.requests());
                    refill(helper, join(bottles(Potions.WATER, 3), bottles(Potions.HEALING, 7), bottles(Potions.REGENERATION, 8),
                            new ItemStack[] {new ItemStack(Items.KELP, 31)}));
                })
                .thenWaitUntil(() -> {
                    ward.decide();
                    assertAsked(helper, ward, potion(Potions.WATER), 5);
                    assertAsked(helper, ward, new ItemStack(Items.KELP), 33);
                    helper.assertValueEqual(ward.requests().size(), 2, "Only the kinds below half");
                })
                .thenExecute(ward::close)
                .thenSucceed();
    }

    /**
     * The empties of three doses stay with the Doctor; with the fourth, half of its 8 water bottles, it carries all four to
     * the drop-off point in one trip.
     */
    private static void emptiesInOneTrip(GameTestHelper helper) {
        Ward ward = ward(helper);
        dropChest(ward);
        put(helper, COLLECT_CHEST, join(bottles(Potions.WATER, 8), new ItemStack[] {new ItemStack(Items.KELP, 64)}));
        Predicate<ItemStack> empty = stack -> stack.is(Items.GLASS_BOTTLE);
        for (int dose = 0; dose < 3; dose++) {
            helper.assertTrue(TestDoctor.useDose(helper.getLevel(), ward.doctor(), ward.infirmary()), "Dose " + dose);
        }
        helper.startSequence()
                .thenExecute(ward::decide)
                // Long enough that a trip would have arrived.
                .thenIdle(500)
                .thenExecute(() -> {
                    helper.assertValueEqual(count(helper, DROP_CHEST, empty), 0, "Three empties are not worth a trip");
                    helper.assertTrue(TestDoctor.useDose(helper.getLevel(), ward.doctor(), ward.infirmary()), "Fourth dose");
                })
                .thenWaitUntil(() -> helper.assertValueEqual(count(helper, DROP_CHEST, empty), 4, "All four at the drop-off point"))
                .thenExecute(ward::close)
                .thenSucceed();
    }

    /** After the work day a single empty bottle goes to the drop-off point too, however few are worth a trip before. */
    private static void emptiesAfterWork(GameTestHelper helper) {
        Ward ward = ward(helper);
        dropChest(ward);
        put(helper, COLLECT_CHEST, potion(Potions.WATER), new ItemStack(Items.KELP));
        helper.assertTrue(TestDoctor.useDose(helper.getLevel(), ward.doctor(), ward.infirmary()), "A dose");
        helper.succeedWhen(() -> {
            ward.decide();
            helper.assertValueEqual(count(helper, DROP_CHEST, stack -> stack.is(Items.GLASS_BOTTLE)), 1, "At the drop-off point");
            ward.close();
        });
    }
}
