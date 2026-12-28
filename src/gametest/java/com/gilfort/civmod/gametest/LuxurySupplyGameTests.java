package com.gilfort.civmod.gametest;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.luxury.HomePart;
import com.gilfort.civmod.luxury.Luxury;
import com.gilfort.civmod.luxury.LuxuryPossessions;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerBeds;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Patterns;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the luxury supply (vault {@code Systems/Needs.md}, decisions of 2026-12-28): a settler below the luxury its tier asks
 * gets possessions through its Home Clerk. The seam is the settler's need check on the settlement level: what lies in its luxury
 * slots, in the store and in the requests afterwards.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class LuxurySupplyGameTests {

    /** Skill 30 is tier 2, which asks for no luxury. */
    private static final int TIER_2_SKILL = 30;
    /** Skill 45 is tier 3: a score of 3. */
    private static final int TIER_3_SKILL = 45;
    /** Skill 65 is tier 4: a score of 6. */
    private static final int TIER_4_SKILL = 65;
    /** Skill 85 is tier 5: a score of 10. */
    private static final int TIER_5_SKILL = 85;
    /** Work time of the previous workday a catch-up of the Baker covers. */
    private static final long WORK_TICKS = 4000L;
    /** A carpet, a light and the quiet bed. */
    private static final Set<HomePart> FOUR_POINTS = Set.of(HomePart.CARPET, HomePart.LIGHT, HomePart.BED_SPACING);

    private LuxurySupplyGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "luxury_supply_one_item", LuxurySupplyGameTests::oneItem);
            TestFunctions.register(helper, "luxury_supply_order", LuxurySupplyGameTests::order);
            TestFunctions.register(helper, "luxury_supply_request", LuxurySupplyGameTests::request);
            TestFunctions.register(helper, "luxury_supply_producible_first", LuxurySupplyGameTests::producibleFirst);
            TestFunctions.register(helper, "luxury_supply_nothing", LuxurySupplyGameTests::nothing);
            TestFunctions.register(helper, "luxury_supply_request_ends", LuxurySupplyGameTests::requestEnds);
            TestFunctions.register(helper, "luxury_supply_catch_up", LuxurySupplyGameTests::catchUp);
            TestFunctions.register(helper, "luxury_supply_collect_stays", LuxurySupplyGameTests::collectStays);
            TestFunctions.register(helper, "luxury_supply_delivery", LuxurySupplyGameTests::delivery);
        });
    }

    // ---------------------------------------------------------------- layout

    private static BlockPos clerk(GameTestHelper helper, Item... stock) {
        return ToolSupplyGameTests.clerkWith(helper, Arrays.stream(stock).map(ItemStack::new).toList());
    }

    /** A Miner of the skill with its tool and clothes, whose Home Clerk is the working Clerk. */
    private static Settler settler(GameTestHelper helper, int skill) {
        Settler settler = ToolSupplyGameTests.toolWorker(helper, new BlockPos(1, 1, 13), ModJobs.MINER.get(), skill,
                new ItemStack(Items.DIAMOND_PICKAXE));
        // The tool tests give their workers possessions: these start with none.
        for (int slot = 0; slot < Settler.LUXURY_SIZE; slot++) {
            settler.getInventory().setItem(Settler.LUXURY_START + slot, ItemStack.EMPTY);
        }
        BlockPos chest = new BlockPos(3, 1, 13);
        helper.setBlock(chest, Blocks.CHEST);
        helper.assertTrue(JobAssignments.cyclePoint(SettlementData.get(helper.getLevel()), ToolSupplyGameTests.jobBlock(settler),
                helper.absolutePos(chest), false, true) == JobAssignments.PointResult.COLLECT, "The chest is the collect inventory");
        return settler;
    }

    /** A home the settler does not look at again. */
    private static void home(Settler settler, Set<HomePart> parts) {
        settler.getWork().setLuxury(new Luxury(Long.MAX_VALUE, parts, 0, -1));
    }

    private static long today(ServerLevel level) {
        return DayClock.day(level.getOverworldClockTime());
    }

    /** The need check of a day: the luxury supply with its hourly search runs inside. */
    private static void check(GameTestHelper helper, Settler settler, long day) {
        settler.getWork().checkNeedsNow(helper.getLevel(), day);
    }

    private static List<Item> slots(Settler settler) {
        Container inventory = settler.getInventory();
        return IntStream.range(Settler.LUXURY_START, Settler.LUXURY_START + Settler.LUXURY_SIZE)
                .mapToObj(inventory::getItem).filter(stack -> !stack.isEmpty()).map(ItemStack::getItem).toList();
    }

    private static int free(GameTestHelper helper, BlockPos clerk, Item item) {
        return ToolSupplyGameTests.free(helper.getLevel(), clerk, item);
    }

    private static List<Request> luxuryRequests(Settlement settlement) {
        return settlement.requests().stream()
                .filter(request -> request.reservedFor().isPresent() && request.item().toStack().is(LuxuryPossessions.GOODS)).toList();
    }

    private static boolean met(GameTestHelper helper, Settler settler, int tier) {
        return settler.getWork().needsReport(helper.getLevel()).rows().stream()
                .filter(row -> row.tier() == tier && ((TranslatableContents) row.name().getContents()).getKey().equals("civmod.need.luxury"))
                .findFirst().orElseThrow().met();
    }

    // ---------------------------------------------------------------- tests

    /** End to end: a tier 4 settler with a home of 4 points gets one item from the store, the ornament, and meets the need. */
    private static void oneItem(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = clerk(helper, Items.CAKE, Items.BOOK, Items.GOLD_INGOT);
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler settler = settler(helper, TIER_4_SKILL);
        // A home it has not looked at yet: the morning check finds the bed and what is around it.
        settler.getWork().setLuxury(Luxury.START);
        TestSettlements.cover(helper, settler);
        BlockPos head = helper.absolutePos(new BlockPos(5, 1, 5));
        BlockState bed = Blocks.BED.pick(DyeColor.RED).defaultBlockState().setValue(BedBlock.FACING, Direction.NORTH);
        level.setBlock(head.south(), bed.setValue(BedBlock.PART, BedPart.FOOT), Block.UPDATE_ALL);
        level.setBlock(head, bed.setValue(BedBlock.PART, BedPart.HEAD), Block.UPDATE_ALL);
        SettlementData data = SettlementData.get(level);
        SettlerBeds.assign(level, data, data.settlementAt(ToolSupplyGameTests.jobBlock(settler)), settler.getUUID(), head);
        BlockPos foot = new BlockPos(5, 1, 6);
        LuxuryGameTests.put(helper, foot.west(), Blocks.CARPET.pick(DyeColor.RED).defaultBlockState());
        LuxuryGameTests.put(helper, foot.east(), Blocks.TORCH.defaultBlockState());

        check(helper, settler, today(level));

        helper.assertTrue(slots(settler).equals(List.of(Items.GOLD_INGOT)), "One item, the ornament: " + slots(settler));
        helper.assertTrue(met(helper, settler, 4), "The need of tier 4 is met");
        helper.assertTrue(free(helper, clerk, Items.BOOK) == 1 && free(helper, clerk, Items.CAKE) == 1
                && free(helper, clerk, Items.GOLD_INGOT) == 0, "The rest stays: " + ClerkStorage.stock(level, clerk, true).counts());
        helper.assertTrue(luxuryRequests(settlement).isEmpty(), "Nothing is ordered: " + settlement.requests());
        ToolSupplyGameTests.finish(helper, settler);
    }

    /**
     * Ornament before book before food, only groups it lacks, and no more than the tier asks: tier 3 without a home takes two items,
     * one of which it owns already; tier 5 takes all three and stops at 6 points.
     */
    private static void order(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = clerk(helper, Items.CAKE, Items.BOOK, Items.GOLD_INGOT, Items.AMETHYST_SHARD, Items.GOLD_INGOT, Items.BOOK,
                Items.PUMPKIN_PIE);
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler settler = settler(helper, TIER_3_SKILL);
        home(settler, Set.of());
        settler.getInventory().setItem(Settler.LUXURY_START, new ItemStack(Items.AMETHYST_SHARD));
        long day = today(level);

        check(helper, settler, day);
        helper.assertTrue(slots(settler).equals(List.of(Items.AMETHYST_SHARD, Items.BOOK)), "A book, no second ornament: " + slots(settler));
        helper.assertTrue(free(helper, clerk, Items.GOLD_INGOT) == 2 && free(helper, clerk, Items.CAKE) == 1, "Nothing else is taken");

        settler.getSkills().set(ModJobs.MINER.get(), new SettlerSkills.Skill(TIER_5_SKILL, 0));
        check(helper, settler, day + 1);
        helper.assertTrue(slots(settler).size() == 3 && (slots(settler).contains(Items.CAKE) || slots(settler).contains(Items.PUMPKIN_PIE)),
                "Tier 5 takes the food too: " + slots(settler));
        helper.assertTrue(luxuryRequests(settlement).isEmpty(), "6 points, nothing more is asked: " + settlement.requests());
        ToolSupplyGameTests.finish(helper, settler);
    }

    /**
     * What the store lacks is ordered like a tool: one request for the missing group at the Home Clerk. What comes to the store
     * meanwhile is taken, through the collect chest, and the request ends.
     */
    private static void request(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = clerk(helper);
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler settler = settler(helper, TIER_4_SKILL);
        home(settler, FOUR_POINTS);
        long day = today(level);

        check(helper, settler, day);
        List<Request> asked = luxuryRequests(settlement);
        helper.assertTrue(asked.size() == 1 && asked.getFirst().item().is(Items.GOLD_INGOT) && asked.getFirst().amount() == 1
                && asked.getFirst().target().orElseThrow().equals(clerk), "One ornament for the Home Clerk: " + settlement.requests());
        check(helper, settler, day + 1);
        helper.assertTrue(luxuryRequests(settlement).equals(asked), "No second request: " + settlement.requests());

        ClerkStorage.stock(level, clerk, true).insert(new ItemStack(Items.WRITTEN_BOOK));
        check(helper, settler, day + 2);
        helper.assertTrue(slots(settler).equals(List.of(Items.WRITTEN_BOOK)), "The book from the store: " + slots(settler));
        helper.assertTrue(luxuryRequests(settlement).isEmpty(), "The ornament is not needed any more: " + settlement.requests());
        ToolSupplyGameTests.finish(helper, settler);
    }

    /** A group a producer can make is ordered before one nobody can; what the producer makes reaches the slot. */
    private static void producibleFirst(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = clerk(helper, Items.PUMPKIN, Items.SUGAR, Items.EGG);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        BlockPos bakery = BakerGameTests.bakery(helper, new BlockPos(1, 1, 5));
        helper.setBlock(new BlockPos(3, 1, 5), Blocks.CRAFTING_TABLE);
        Settler baker = ToolSupplyGameTests.worker(helper, data, settlement, bakery, new BlockPos(2, 1, 7), "Bertha", BakerGameTests.baker());
        Patterns.setOutput(level, bakery, BakerGameTests.baker(), 0, ItemKey.of(Items.PUMPKIN_PIE));
        Settler settler = settler(helper, TIER_4_SKILL);
        home(settler, FOUR_POINTS);

        long day = today(level);
        check(helper, settler, day);
        List<Request> asked = luxuryRequests(settlement);
        helper.assertTrue(asked.size() == 1 && asked.getFirst().item().is(Items.PUMPKIN_PIE), "The pie: " + settlement.requests());

        CraftspersonGameTests.catchUp(level, baker, WORK_TICKS);
        helper.assertTrue(luxuryRequests(settlement).isEmpty(), "The Baker finished it (status " + baker.getWork().status(bakery) + "): "
                + settlement.requests());
        check(helper, settler, day + 1);
        helper.assertTrue(slots(settler).equals(List.of(Items.PUMPKIN_PIE)), "The pie in its slot: " + slots(settler));
        ToolSupplyGameTests.cleanUp(helper, settler, baker);
        TestAssignments.unassign(data, clerk);
        helper.succeed();
    }

    /** Tier 2 fetches nothing, nor does a settler with enough luxury, nor one whose Home Clerk has "Auto supply" off. */
    private static void nothing(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = clerk(helper, Items.GOLD_INGOT);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler settler = settler(helper, TIER_2_SKILL);
        home(settler, Set.of());
        long day = today(level);

        check(helper, settler, day);
        helper.assertTrue(slots(settler).isEmpty() && luxuryRequests(settlement).isEmpty(), "Tier 2: " + settlement.requests());

        settler.getSkills().set(ModJobs.MINER.get(), new SettlerSkills.Skill(TIER_3_SKILL, 0));
        home(settler, FOUR_POINTS);
        check(helper, settler, day + 1);
        helper.assertTrue(slots(settler).isEmpty() && luxuryRequests(settlement).isEmpty(), "The home is enough: " + settlement.requests());

        home(settler, Set.of());
        JobAssignments.setAutoSupply(data, clerk, false);
        check(helper, settler, day + 2);
        helper.assertTrue(slots(settler).isEmpty() && luxuryRequests(settlement).isEmpty() && free(helper, clerk, Items.GOLD_INGOT) == 1,
                "Auto supply off: " + settlement.requests());

        JobAssignments.setAutoSupply(data, clerk, true);
        check(helper, settler, day + 3);
        helper.assertTrue(slots(settler).equals(List.of(Items.GOLD_INGOT)), "On again: " + slots(settler));
        ToolSupplyGameTests.finish(helper, settler);
    }

    /** What is fetched during a catch-up loses a day on each missed day that follows. */
    private static void catchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = clerk(helper, Items.CAKE);
        Settler settler = settler(helper, TIER_3_SKILL);
        home(settler, Set.of());
        long dayStart = Math.floorDiv(level.getOverworldClockTime(), DayClock.DAY_TICKS) * DayClock.DAY_TICKS;
        settler.getWork().setCatchUp(dayStart - 2 * DayClock.DAY_TICKS, dayStart);
        CatchUp.runNow(level, List.of(settler));
        ItemStack cake = settler.getInventory().getItem(Settler.LUXURY_START);
        helper.assertTrue(cake.is(Items.CAKE) && cake.get(ModDataComponents.LUXURY_LIFE.get()).daysLeft() == 2 && free(helper, clerk, Items.CAKE) == 0,
                "Fetched on the first missed day, a day older on the second: " + cake + " " + cake.get(ModDataComponents.LUXURY_LIFE.get()));
        ToolSupplyGameTests.finish(helper, settler);
    }

    /** Books and ingots that lie free in the collect inventory are a Job's ingredients: the settler leaves them there. */
    private static void collectStays(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = clerk(helper);
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler settler = settler(helper, TIER_4_SKILL);
        home(settler, FOUR_POINTS);
        Container chest = (Container) level.getBlockEntity(helper.absolutePos(new BlockPos(3, 1, 13)));
        chest.setItem(0, new ItemStack(Items.GOLD_INGOT));
        chest.setItem(1, new ItemStack(Items.BOOK));

        check(helper, settler, today(level));

        helper.assertTrue(slots(settler).isEmpty() && chest.getItem(0).is(Items.GOLD_INGOT) && chest.getItem(1).is(Items.BOOK),
                "Both stay: " + slots(settler));
        helper.assertTrue(luxuryRequests(settlement).size() == 1, "An ornament is ordered instead: " + settlement.requests());
        ToolSupplyGameTests.finish(helper, settler);
    }

    /**
     * With a Deliveryman the item held for the settler is carried into its collect inventory and stays held there: the settler
     * takes that one and leaves a free one of the same group.
     */
    private static void delivery(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = clerk(helper, Items.GOLD_INGOT);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler settler = settler(helper, TIER_4_SKILL);
        home(settler, FOUR_POINTS);
        Container chest = (Container) level.getBlockEntity(helper.absolutePos(new BlockPos(3, 1, 13)));
        chest.setItem(0, new ItemStack(Items.AMETHYST_SHARD));
        Settler dora = ToolSupplyGameTests.settler(helper, data, settlement, new BlockPos(2, 1, 3), "Dora");
        dora.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.BREAD, 16));
        ResultDeliveryGameTests.deliveryman(helper, clerk, dora.getUUID());
        dora.addJob(new SettlerJob(ModJobs.DELIVERYMAN.get(), clerk));
        long day = today(level);

        check(helper, settler, day);
        helper.assertTrue(slots(settler).isEmpty() && settlement.deliveries().stream().anyMatch(task -> task.input().isPresent()),
                "A delivery is on its way: " + settlement.deliveries());
        long dayStart = Math.floorDiv(level.getOverworldClockTime(), DayClock.DAY_TICKS) * DayClock.DAY_TICKS;
        dora.getWork().setCatchUp(dayStart - DayClock.DAY_TICKS, dayStart - DayClock.DAY_TICKS + WORK_TICKS);
        CatchUp.runNow(level, List.of(dora));
        check(helper, settler, day + 1);

        helper.assertTrue(slots(settler).equals(List.of(Items.GOLD_INGOT)), "The delivered ingot: " + slots(settler));
        helper.assertTrue(chest.getItem(0).is(Items.AMETHYST_SHARD), "The free shard stays: " + chest.getItem(0));
        helper.assertTrue(luxuryRequests(settlement).isEmpty(), "Nothing is ordered: " + settlement.requests());
        ToolSupplyGameTests.cleanUp(helper, settler, dora);
        TestAssignments.unassign(data, clerk);
        helper.succeed();
    }

    /** The requests end when the player fills the slots by hand and when the Job goes away. */
    private static void requestEnds(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = clerk(helper);
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler settler = settler(helper, TIER_3_SKILL);
        home(settler, Set.of());
        long day = today(level);

        check(helper, settler, day);
        helper.assertTrue(luxuryRequests(settlement).size() == 2, "Two groups: " + settlement.requests());
        settler.getInventory().setItem(Settler.LUXURY_START, new ItemStack(Items.GOLD_INGOT));
        check(helper, settler, day + 1);
        helper.assertTrue(luxuryRequests(settlement).size() == 1, "One ornament by hand, one request left: " + settlement.requests());
        BlockPos jobBlock = ToolSupplyGameTests.jobBlock(settler);
        settler.removeJob(jobBlock);
        helper.assertTrue(luxuryRequests(settlement).isEmpty(), "The Job is gone: " + settlement.requests());
        SettlementData data = SettlementData.get(level);
        settler.discard();
        SettlementManager.remove(data, jobBlock, 0L, SettlementManager.Listener.NONE);
        helper.succeed();
    }
}
