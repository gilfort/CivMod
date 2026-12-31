package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.ResourceCollectionProfile;
import com.gilfort.civmod.api.ScanResult;
import com.gilfort.civmod.job.AnimalFarmerProfile;
import com.gilfort.civmod.job.JobDrops;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Holds;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the food cost of the Animal Farmer (vault {@code Jobs/Animal Farmer.md}, decisions of 2026-11-15 and
 * 2026-12-30): every roll uses up 2 Animal Feed from the collect inventory, here a chest at the edge of the pen.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class AnimalFarmerFoodGameTests {

    private static final BlockPos CHEST = new BlockPos(8, 1, 8);
    private static final BlockPos ANIMAL = new BlockPos(6, 1, 6);
    private static final BlockPos OTHER_ANIMAL = new BlockPos(6, 1, 3);
    private static final int FOOD_PER_ROLL = 2;

    private AnimalFarmerFoodGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "animal_farmer_food_cost", AnimalFarmerFoodGameTests::costPerRoll);
            register(helper, "animal_farmer_food_every_animal", AnimalFarmerFoodGameTests::everyAnimal);
            register(helper, "animal_farmer_food_one_supply", AnimalFarmerFoodGameTests::oneSupply);
            register(helper, "animal_farmer_food_modded", AnimalFarmerFoodGameTests::moddedAnimal);
            register(helper, "animal_farmer_food_no_food_bubble", AnimalFarmerFoodGameTests::noFoodBubble);
            register(helper, "animal_farmer_food_held_for_farmer", AnimalFarmerFoodGameTests::heldForFarmer);
            register(helper, "animal_farmer_food_from_store", AnimalFarmerFoodGameTests::fromStore);
            register(helper, "animal_farmer_food_arrives_after_asking", AnimalFarmerFoodGameTests::arrivesAfterAsking);
            register(helper, "animal_farmer_food_job_removed", AnimalFarmerFoodGameTests::jobRemoved);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    private static AnimalFarmerProfile farmer() {
        return (AnimalFarmerProfile) AnimalFarmerGameTests.profile();
    }

    /** Whether the farmer could roll something but has no food for any of it. */
    static boolean noFood(ResourceCollectionProfile.Context context, JobDrops.Tools tools) {
        return farmer().needs(context, tools).stuck();
    }

    /** Whether the farmer would ask for shears. */
    static boolean asksShears(ResourceCollectionProfile.Context context, JobDrops.Tools tools) {
        return farmer().needs(context, tools).missing().stream().anyMatch(need -> need.items().contains(Items.SHEARS));
    }

    /** So many Animal Feed. */
    static ItemStack feed(int count) {
        return new ItemStack(ModItems.ANIMAL_FEED.get(), count);
    }

    /** Food for every roll without end: for tests that look at the loot and not at the cost. */
    static JobDrops.Tools endless() {
        return new JobDrops.Tools() {
            @Override
            public Optional<ItemStack> find(Predicate<ItemStack> kind) {
                return Optional.empty();
            }

            @Override
            public void wear(Predicate<ItemStack> kind) {
            }

            @Override
            public int count(Predicate<ItemStack> kind) {
                return Integer.MAX_VALUE;
            }

            @Override
            public boolean take(Predicate<ItemStack> kind, int amount) {
                return true;
            }
        };
    }

    /** A chest at the edge of the pen holding the given stacks: the collect inventory of these tests. */
    static BlockPos chest(GameTestHelper helper, ItemStack... stock) {
        helper.setBlock(CHEST, Blocks.CHEST);
        Container chest = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(CHEST));
        chest.clearContent();
        for (int i = 0; i < stock.length; i++) {
            chest.setItem(i, stock[i].copy());
        }
        return helper.absolutePos(CHEST);
    }

    static int inChest(GameTestHelper helper, Predicate<ItemStack> kind) {
        Container chest = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(CHEST));
        int count = 0;
        for (int i = 0; i < chest.getContainerSize(); i++) {
            if (kind.test(chest.getItem(i))) {
                count += chest.getItem(i).getCount();
            }
        }
        return count;
    }

    static int inChest(GameTestHelper helper, Item item) {
        return inChest(helper, stack -> stack.is(item));
    }

    static JobDrops.Tools collect(GameTestHelper helper, BlockPos chest) {
        ServerLevel level = helper.getLevel();
        return JobDrops.Tools.of(level, null, () -> ClerkStorage.stock(level, chest, true));
    }

    static ScanResult scan(GameTestHelper helper) {
        return AnimalFarmerGameTests.profile().createScan(helper.absolutePos(AnimalFarmerGameTests.HAY), 10).runAll(helper.getLevel());
    }

    /** One roll: a cow in the pen, 5 Animal Feed in the chest. Each roll uses up 2 and gives loot; 1 is not enough. */
    private static void costPerRoll(GameTestHelper helper) {
        BlockPos jobBlock = AnimalFarmerGameTests.pen(helper);
        AnimalFarmerGameTests.animal(helper, EntityTypes.COW, ANIMAL, false);
        BlockPos chest = chest(helper, feed(5));
        Settler settler = GathererGameTests.settler(helper, jobBlock, new BlockPos(3, 1, 2), "Herder");
        ResourceCollectionProfile.Context context = AnimalFarmerGameTests.context(helper, settler, scan(helper), Set.of());
        JobDrops.Tools tools = collect(helper, chest);
        helper.assertFalse(noFood(context, tools), "Feed is there");
        for (int expected = 3; expected >= 1; expected -= FOOD_PER_ROLL) {
            List<ItemStack> loot = farmer().produce(context, tools).orElseThrow().stacks();
            helper.assertFalse(loot.isEmpty(), "A roll with food gives loot");
            helper.assertValueEqual(inChest(helper, ModItems.ANIMAL_FEED.get()), expected, "A roll uses up 2 Animal Feed");
        }
        helper.assertTrue(noFood(context, tools), "One Animal Feed is not enough for a roll");
        helper.assertTrue(farmer().produce(context, tools).isEmpty(), "Without food no loot is given");
        helper.assertValueEqual(inChest(helper, ModItems.ANIMAL_FEED.get()), 1, "Nothing is used up without a roll");
        settler.discard();
        helper.succeed();
    }

    /** Every counted animal eats Animal Feed, and none takes the food that breeds it. */
    private static void everyAnimal(GameTestHelper helper) {
        BlockPos jobBlock = AnimalFarmerGameTests.pen(helper);
        Settler settler = GathererGameTests.settler(helper, jobBlock, new BlockPos(3, 1, 2), "Herder");
        eatsFeed(helper, settler, EntityTypes.COW, Items.WHEAT);
        eatsFeed(helper, settler, EntityTypes.SHEEP, Items.WHEAT);
        eatsFeed(helper, settler, EntityTypes.PIG, Items.CARROT);
        eatsFeed(helper, settler, EntityTypes.CHICKEN, Items.WHEAT_SEEDS);
        eatsFeed(helper, settler, EntityTypes.GOAT, Items.WHEAT);
        eatsFeed(helper, settler, EntityTypes.RABBIT, Items.CARROT);
        eatsFeed(helper, settler, EntityTypes.MOOSHROOM, Items.WHEAT);
        settler.discard();
        helper.succeed();
    }

    private static void eatsFeed(GameTestHelper helper, Settler settler, EntityType<? extends Animal> type, Item breedingFood) {
        Animal animal = AnimalFarmerGameTests.animal(helper, type, ANIMAL, false);
        ResourceCollectionProfile.Context context = AnimalFarmerGameTests.context(helper, settler, scan(helper), Set.of());
        String name = type.getDescriptionId();
        BlockPos chest = chest(helper, new ItemStack(breedingFood, 10));
        helper.assertTrue(noFood(context, collect(helper, chest)), name + " is not fed with " + breedingFood);
        helper.assertTrue(farmer().produce(context, collect(helper, chest)).isEmpty(), name + " gives nothing for " + breedingFood);
        helper.assertTrue(animal.isFood(new ItemStack(breedingFood)) && !animal.isFood(feed(1)), name + " still breeds as before");
        chest = chest(helper, feed(FOOD_PER_ROLL));
        helper.assertTrue(farmer().produce(context, collect(helper, chest)).isPresent(), name + " eats Animal Feed");
        helper.assertValueEqual(inChest(helper, ModItems.ANIMAL_FEED.get()), 0, name + " used up its feed");
        animal.discard();
    }

    /** One supply feeds different animals: a cow and a pig share it, and every roll costs 2. */
    private static void oneSupply(GameTestHelper helper) {
        BlockPos jobBlock = AnimalFarmerGameTests.pen(helper);
        AnimalFarmerGameTests.animal(helper, EntityTypes.COW, ANIMAL, false);
        AnimalFarmerGameTests.animal(helper, EntityTypes.PIG, OTHER_ANIMAL, false);
        BlockPos chest = chest(helper, feed(64), feed(64), feed(64));
        Settler settler = GathererGameTests.settler(helper, jobBlock, new BlockPos(3, 1, 2), "Herder");
        ResourceCollectionProfile.Context context = AnimalFarmerGameTests.context(helper, settler, scan(helper), Set.of());
        JobDrops.Tools tools = collect(helper, chest);
        int rolls = 60;
        List<ItemStack> loot = new ArrayList<>();
        for (int i = 0; i < rolls; i++) {
            loot.addAll(farmer().produce(context, tools).orElseThrow().stacks());
        }
        helper.assertTrue(loot.stream().anyMatch(stack -> stack.is(Items.PORKCHOP)), "The pig is rolled");
        helper.assertTrue(loot.stream().anyMatch(stack -> stack.is(Items.BEEF)), "The cow is rolled");
        helper.assertValueEqual(inChest(helper, ModItems.ANIMAL_FEED.get()), 192 - rolls * FOOD_PER_ROLL, "Every roll cost 2");
        settler.discard();
        helper.succeed();
    }

    /**
     * An animal the mod does not know: the armadillo (counted through a drop pool entry of the test pack) eats Animal Feed
     * like any other, not its own breeding food.
     */
    private static void moddedAnimal(GameTestHelper helper) {
        BlockPos jobBlock = AnimalFarmerGameTests.pen(helper);
        AnimalFarmerGameTests.animal(helper, EntityTypes.ARMADILLO, ANIMAL, false);
        Settler settler = GathererGameTests.settler(helper, jobBlock, new BlockPos(3, 1, 2), "Herder");
        ResourceCollectionProfile.Context context = AnimalFarmerGameTests.context(helper, settler, scan(helper), Set.of());
        BlockPos chest = chest(helper, new ItemStack(Items.SPIDER_EYE, 10));
        helper.assertTrue(noFood(context, collect(helper, chest)), "Spider eyes do not feed an armadillo");
        chest = chest(helper, feed(FOOD_PER_ROLL));
        List<ItemStack> loot = farmer().produce(context, collect(helper, chest)).orElseThrow().stacks();
        helper.assertTrue(loot.stream().anyMatch(stack -> stack.is(Items.ARMADILLO_SCUTE)), "A scute for two Animal Feed: " + loot);
        helper.assertValueEqual(inChest(helper, ModItems.ANIMAL_FEED.get()), 0, "The feed is used up");
        settler.discard();
        helper.succeed();
    }

    // ---------------------------------------------------------------- the farmer at work

    private static final BlockPos STORE = new BlockPos(4, 1, 1);
    private static final BlockPos FARM_BLOCK = new BlockPos(1, 1, 13);
    private static final BlockPos FARM_HAY = new BlockPos(4, 1, 15);
    private static final BlockPos FARM_ANIMAL = new BlockPos(6, 1, 16);
    private static final BlockPos COLLECT_CHEST = new BlockPos(3, 1, 13);
    /** The corner of the farm that is furthest from the test origin. */
    private static final BlockPos FARM_FAR_CORNER = new BlockPos(9, 1, 21);

    /** Where the farmer of a {@link #farm} collects. */
    enum Collect {
        /** At the Home Clerk. */
        CLERK,
        /** At a chest next to its JobBlock. */
        CHEST
    }

    /** The live set-up: a working Clerk with its chest, a Gatherer JobBlock 12 blocks away and a pen with a hay bale. */
    record Farm(Settler settler, BlockPos jobBlock, BlockPos clerk, Settlement settlement, List<long[]> forced) {

        ReservedFor me() {
            return ReservedFor.settler(settler.getUUID());
        }

        /** The requests the farmer posted. */
        List<Request> requests() {
            return settlement.requests().stream().filter(request -> request.reservedFor().filter(me()::equals).isPresent()).toList();
        }

        void close(ServerLevel level) {
            settler.discard();
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
        }
    }

    /**
     * An Animal Farmer with an axe and one animal of the given type in its pen; the Clerk's store holds the given stacks.
     *
     * @param where where the farmer collects
     */
    static Farm farm(GameTestHelper helper, EntityType<? extends Animal> type, Collect where, ItemStack... store) {
        ServerLevel level = helper.getLevel();
        // The farm reaches from the Clerk at the origin to z 20: every block of it must lie in an entity-ticking chunk.
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, FARM_FAR_CORNER);
        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        Container chest = (Container) level.getBlockEntity(helper.absolutePos(STORE));
        for (int i = 0; i < store.length; i++) {
            chest.setItem(i, store[i].copy());
        }
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 21; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.GRASS_BLOCK);
            }
        }
        helper.setBlock(FARM_HAY, Blocks.HAY_BLOCK);
        AnimalFarmerGameTests.animal(helper, type, FARM_ANIMAL, false);
        BlockPos jobBlock = helper.absolutePos(FARM_BLOCK);
        TestSettlements.place(helper, jobBlock, ModJobs.GATHERER.get(), 5);
        SettlementData data = SettlementData.get(level);
        TestAssignments.setStationType(data, jobBlock, 1, Items.HAY_BLOCK);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        Settler settler = GathererGameTests.settler(helper, jobBlock, new BlockPos(3, 1, 12), "Herder");
        helper.assertTrue(TestAssignments.assign(data, jobBlock, settler.getUUID(), "Herder", settlement.id(), List.of(), ModJobs.ANIMAL_FARMER.get())
                == JobAssignments.AssignResult.OK, "Farmer assigned");
        settler.addJob(new SettlerJob(ModJobs.ANIMAL_FARMER.get(), jobBlock));
        // Fed, and its morning routine is done: it goes to work at once.
        settler.getFood().setLevel(20);
        settler.getFood().setMorningDay(Math.floorDiv(level.getOverworldClockTime(), 24000L));
        settler.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.STONE_AXE));
        BlockPos collect = clerk;
        if (where == Collect.CHEST) {
            helper.setBlock(COLLECT_CHEST, Blocks.CHEST);
            collect = helper.absolutePos(COLLECT_CHEST);
        }
        helper.assertTrue(JobAssignments.cyclePoint(data, jobBlock, collect, false, true) == JobAssignments.PointResult.COLLECT, "The collect inventory is set");
        return new Farm(settler, jobBlock, clerk, settlement, forced);
    }

    static boolean gaveLoot(Farm farm, Item... items) {
        return Arrays.stream(items).anyMatch(item -> farm.settler().getWork().buffer(farm.jobBlock()).counts().containsKey(ItemKey.of(item)));
    }

    /**
     * A farmer without any food for its cow stops with the status "No food" and the problem bubble, and asks its Home Clerk
     * for 16 Animal Feed, reserved for itself. It does not stall silently, and the bubble shows the feed.
     */
    private static void noFoodBubble(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Farm farm = farm(helper, EntityTypes.COW, Collect.CLERK);
        // The job is blocked for half a minute at a time and the status falls back to idle in between: remember that it showed.
        AtomicBoolean sawStatus = new AtomicBoolean();
        helper.onEachTick(() -> {
            if (farm.settler().getWork().status(farm.jobBlock()) == JobStatus.NO_FOOD) {
                sawStatus.set(true);
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(sawStatus.get(), "Status " + farm.settler().getWork().status(farm.jobBlock()) + " at " + farm.settler().blockPosition()
                    + " requests " + farm.settlement().requests() + " thoughts " + farm.settler().getWork().recentThoughts());
            helper.assertTrue(farm.settler().getWork().recentThoughts().stream().anyMatch(show -> show.bubble() == ThoughtBubble.NO_FOOD && show.on()
                    && ModItems.ANIMAL_FEED.get().equals(show.icon())),
                    "The problem bubble shows: " + farm.settler().getWork().recentThoughts());
            helper.assertTrue(farm.requests().stream().anyMatch(request -> request.item().is(ModItems.ANIMAL_FEED.get()) && request.amount() == 16
                    && request.target().equals(Optional.of(farm.clerk()))), "A request for Animal Feed reached the Home Clerk: " + farm.settlement().requests());
            helper.assertFalse(gaveLoot(farm, Items.BEEF, Items.LEATHER), "No loot without food");
            farm.close(level);
        });
    }

    /**
     * Food that arrived for the farmer (held for it in the Home Clerk, which is its collect inventory) is released to it;
     * it works and every roll uses up 2 of it. Nothing more is asked for.
     */
    private static void heldForFarmer(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Farm farm = farm(helper, EntityTypes.COW, Collect.CLERK, feed(8));
        Holds.hold(farm.settlement(), farm.clerk(), farm.me(), ItemKey.of(ModItems.ANIMAL_FEED.get()), 8);
        helper.succeedWhen(() -> {
            helper.assertTrue(gaveLoot(farm, Items.BEEF, Items.LEATHER), "No loot yet, status " + farm.settler().getWork().status(farm.jobBlock()));
            int left = ClerkStorage.stock(level, farm.clerk(), true).count(stack -> stack.is(ModItems.ANIMAL_FEED.get()));
            helper.assertTrue(left < 8 && left % FOOD_PER_ROLL == 0, "Rolls used up feed in pairs: " + left + " left");
            helper.assertTrue(Holds.heldFor(farm.settlement(), farm.me()).isEmpty() && farm.requests().isEmpty(), "Nothing held and nothing asked for");
            farm.close(level);
        });
    }

    /**
     * The farmer loses its Job: its requests for food and what is held for it end.
     */
    private static void jobRemoved(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Farm farm = farm(helper, EntityTypes.COW, Collect.CLERK);
        SettlementData data = SettlementData.get(level);
        Requests.postReserved(data, farm.settlement(), ItemKey.of(ModItems.ANIMAL_FEED.get()), 16, farm.clerk(), farm.me());
        Holds.hold(farm.settlement(), farm.clerk(), farm.me(), ItemKey.of(ModItems.ANIMAL_FEED.get()), 4);
        helper.assertFalse(farm.requests().isEmpty() || Holds.heldFor(farm.settlement(), farm.me()).isEmpty(), "Set-up: a request and a hold");
        farm.settler().removeJob(farm.jobBlock());
        helper.assertTrue(farm.requests().isEmpty(), "The request for food is withdrawn: " + farm.requests());
        helper.assertTrue(Holds.heldFor(farm.settlement(), farm.me()).isEmpty(), "Nothing is held for the settler: " + Holds.heldFor(farm.settlement(), farm.me()));
        farm.close(level);
        helper.succeed();
    }

    /**
     * Food that reaches the store after the farmer asked for it is taken from there, and the request ends: no producer
     * of this settlement takes the request.
     */
    private static void arrivesAfterAsking(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Farm farm = farm(helper, EntityTypes.COW, Collect.CHEST);
        Container store = (Container) level.getBlockEntity(helper.absolutePos(STORE));
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(farm.requests().size() == 1, "Asks for Animal Feed: " + farm.settlement().requests()))
                .thenExecute(() -> store.setItem(0, feed(32)))
                .thenWaitUntil(() -> {
                    helper.assertTrue(((Container) level.getBlockEntity(helper.absolutePos(COLLECT_CHEST))).hasAnyMatching(stack -> stack.is(ModItems.ANIMAL_FEED.get())),
                            "The feed is in the collect chest, status " + farm.settler().getWork().status(farm.jobBlock()));
                    helper.assertTrue(farm.requests().isEmpty(), "The request is covered: " + farm.requests());
                })
                .thenExecute(() -> farm.close(level))
                .thenSucceed();
    }

    /**
     * Food that lies in the Clerk's store is used before any is asked for: the farmer carries it into its collect chest
     * (no Deliveryman serves the Clerk) and works with it.
     */
    private static void fromStore(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Farm farm = farm(helper, EntityTypes.PIG, Collect.CHEST, feed(8));
        helper.succeedWhen(() -> {
            helper.assertTrue(gaveLoot(farm, Items.PORKCHOP), "No loot yet, status " + farm.settler().getWork().status(farm.jobBlock()));
            helper.assertTrue(farm.settlement().requests().isEmpty(), "Nothing is asked for: " + farm.settlement().requests());
            helper.assertTrue(((Container) level.getBlockEntity(helper.absolutePos(COLLECT_CHEST))).hasAnyMatching(stack -> stack.is(ModItems.ANIMAL_FEED.get())),
                    "The feed is in the collect chest");
            farm.close(level);
        });
    }
}
