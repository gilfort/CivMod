package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.gametest.InnGameTests.Inn;
import com.gilfort.civmod.inn.InnRules;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.menu.JobBlockInfo;
import com.gilfort.civmod.menu.JobBlockMenu;
import com.gilfort.civmod.menu.StorageTab;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.ownership.Ownership;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.registries.RegisterEvent;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;

/**
 * GameTests for the till of the Pantry (vault {@code Systems/NPC Population.md}): a visitor pays for an evening on which it ate or
 * drank. The visitor stands next to the Pantry without AI, and the tests call its decisions themselves.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class TillGameTests {

    private TillGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "inn_till_meal_pays_once", TillGameTests::mealPaysOnce);
            register(helper, "inn_till_nothing_pays_nothing", TillGameTests::nothingPaysNothing);
            register(helper, "inn_till_full_loses_the_emerald", TillGameTests::fullTill);
            register(helper, "inn_till_drink_pays_once", TillGameTests::drinkPaysOnce);
            register(helper, "inn_till_price_from_data", TillGameTests::priceFromData);
            register(helper, "inn_till_no_stock_hopper_empties_it", TillGameTests::noStockButHopper);
            register(helper, "inn_till_window", TillGameTests::window);
            register(helper, "inn_till_drops_with_the_block", TillGameTests::dropsWithTheBlock);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    static JobBlockEntity pantry(GameTestHelper helper, BlockPos pos) {
        return (JobBlockEntity) helper.getLevel().getBlockEntity(pos);
    }

    static ItemStack till(JobBlockEntity pantry) {
        return pantry.getItem(pantry.tillSlot().orElseThrow());
    }

    /** A visitor of a fresh inn that stands next to the Pantry, without AI. */
    private static Settler guest(GameTestHelper helper, Inn inn) {
        Settler visitor = VisitorDayGameTests.oneVisitor(helper, inn);
        VisitorDayGameTests.place(helper, visitor, new BlockPos(1, 1, 2), new double[] {VisitorDayGameTests.NOTHING});
        return visitor;
    }

    private static void eveningOf(GameTestHelper helper, Settler visitor, long day) {
        InnGameTests.setClock(helper.getLevel(), day, VisitorDayGameTests.EVENING_MEAL);
        visitor.visitorDay().decideNow(helper.getLevel());
    }

    /** A visitor that ate pays one emerald, once on that evening, and again on the next one. */
    private static void mealPaysOnce(GameTestHelper helper) {
        Inn inn = VisitorDayGameTests.newInn(helper);
        JobBlockEntity pantry = pantry(helper, inn.pantry());
        pantry.setItem(0, new ItemStack(Items.BREAD, 5));
        long day = InnGameTests.today(helper);
        Settler visitor = guest(helper, inn);

        helper.assertTrue(till(pantry).isEmpty(), "Nothing is paid before the meal: " + till(pantry));
        eveningOf(helper, visitor, day);
        eveningOf(helper, visitor, day);
        helper.assertTrue(pantry.getItem(0).getCount() == 4, "It ate once: " + pantry.getItem(0));
        helper.assertTrue(till(pantry).is(Items.EMERALD) && till(pantry).getCount() == 1, "One emerald an evening: " + till(pantry));

        eveningOf(helper, visitor, day + 1);
        helper.assertTrue(till(pantry).getCount() == 2, "The next evening it pays again: " + till(pantry));
        InnGameTests.end(helper, inn);
    }

    /** A visitor that finds nothing to eat or drink pays nothing. */
    private static void nothingPaysNothing(GameTestHelper helper) {
        Inn inn = VisitorDayGameTests.newInn(helper);
        JobBlockEntity pantry = pantry(helper, inn.pantry());
        long day = InnGameTests.today(helper);
        Settler visitor = guest(helper, inn);

        eveningOf(helper, visitor, day);
        eveningOf(helper, visitor, day);
        helper.assertTrue(till(pantry).isEmpty(), "Nothing got, nothing paid: " + till(pantry));
        InnGameTests.end(helper, inn);
    }

    /** With a full till the visitor still eats, and its emerald is lost. */
    private static void fullTill(GameTestHelper helper) {
        Inn inn = VisitorDayGameTests.newInn(helper);
        JobBlockEntity pantry = pantry(helper, inn.pantry());
        pantry.setItem(0, new ItemStack(Items.BREAD, 5));
        pantry.setItem(pantry.tillSlot().orElseThrow(), new ItemStack(Items.EMERALD, 64));
        long day = InnGameTests.today(helper);
        Settler visitor = guest(helper, inn);

        eveningOf(helper, visitor, day);
        helper.assertTrue(pantry.getItem(0).getCount() == 4, "It eats all the same: " + pantry.getItem(0));
        helper.assertTrue(till(pantry).getCount() == 64, "The till holds one stack: " + till(pantry));
        InnGameTests.end(helper, inn);
    }

    /** A visitor that found nothing to eat pays with its first beer, and not again with the second. */
    private static void drinkPaysOnce(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(-8, 0, -8), new BlockPos(15, 0, 15));
        Inn inn = VisitorDayGameTests.newInn(helper);
        JobBlockEntity pantry = pantry(helper, inn.pantry());
        pantry.setItem(0, new ItemStack(ModItems.BEER.get(), 3));
        long day = InnGameTests.today(helper);
        VisitorDayGameTests.oneVisitor(helper, inn);
        helper.startSequence()
                .thenExecute(() -> InnGameTests.setClock(level, day, VisitorDayGameTests.EVENING_MEAL))
                .thenWaitUntil(() -> helper.assertTrue(pantry.getItem(0).getCount() == 2, "It fetches a beer: " + pantry.getItem(0)))
                .thenExecute(() -> helper.assertTrue(till(pantry).getCount() == 1, "It pays for the beer: " + till(pantry)))
                .thenWaitUntil(() -> helper.assertTrue(pantry.getItem(0).getCount() < 2, "It fetches another: " + pantry.getItem(0)))
                .thenExecute(() -> {
                    helper.assertTrue(till(pantry).getCount() == 1, "Once an evening: " + till(pantry));
                    InnGameTests.cleanUp(helper, inn);
                    forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
                })
                .thenSucceed();
    }

    /** The price is the one of the inn's data file. */
    private static void priceFromData(GameTestHelper helper) {
        InnRules rules = InnRules.merge(List.of(JsonParser.parseString("{\"evening_price\": 3}")));
        helper.assertTrue(InnRules.merge(List.of()).eveningPrice() == 1, "One emerald without a file");
        Inn inn = VisitorDayGameTests.newInn(helper);
        JobBlockEntity pantry = pantry(helper, inn.pantry());
        pantry.setItem(0, new ItemStack(Items.BREAD, 5));
        long day = InnGameTests.today(helper);
        Settler visitor = guest(helper, inn);

        InnRules current = InnRules.get();
        InnRules.use(new InnRules(current.baseChance(), current.reputationScale(), current.bedsPerLevel(), current.minStayDays(),
                current.maxStayDays(), current.extendChance(), current.extendDays(), current.minLevelCap(), current.defaultPriceAmount(),
                rules.eveningPrice()));
        eveningOf(helper, visitor, day);
        helper.assertTrue(till(pantry).getCount() == 3, "The price of the data file: " + till(pantry));
        InnGameTests.end(helper, inn);
    }

    /**
     * The emeralds are not stock of the settlement, nothing can be put into the till, and a hopper below the Pantry takes them
     * before the food.
     */
    private static void noStockButHopper(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = TavernGameTests.pantry(helper);
        JobBlockEntity pantry = pantry(helper, pos);
        pantry.setItem(0, new ItemStack(Items.BREAD, 4));
        pantry.payIntoTill(2);
        int till = pantry.tillSlot().orElseThrow();

        Stock stock = ClerkStorage.stock(level, pos, true);
        helper.assertTrue(!stock.contains(item -> item.is(Items.EMERALD)) && stock.contains(item -> item.is(Items.BREAD)),
                "The till is no stock: " + stock.counts());
        helper.assertFalse(pantry.canPlaceItem(till, new ItemStack(Items.EMERALD)), "Nothing goes into the till");
        ResourceHandler<ItemResource> side = level.getCapability(Capabilities.Item.BLOCK, pos, Direction.DOWN);
        try (Transaction transaction = Transaction.openRoot()) {
            helper.assertTrue(side.insert(ItemResource.of(Items.EMERALD), 5, transaction) == 0, "No pipe puts emeralds in");
            helper.assertTrue(side.extract(ItemResource.of(Items.EMERALD), 5, transaction) == 2, "A pipe takes them out");
        }

        BlockPos below = pos.below();
        level.setBlockAndUpdate(below, Blocks.HOPPER.defaultBlockState());
        HopperBlockEntity hopper = (HopperBlockEntity) level.getBlockEntity(below);
        HopperBlockEntity.suckInItems(level, hopper);
        helper.assertTrue(hopper.getItem(0).is(Items.EMERALD), "The hopper takes an emerald first: " + hopper.getItem(0));
        helper.assertTrue(pantry.getItem(till).getCount() == 1 && pantry.getItem(0).getCount() == 4, "One emerald left the till");
        HopperBlockEntity.suckInItems(level, hopper);
        HopperBlockEntity.suckInItems(level, hopper);
        helper.assertTrue(pantry.getItem(till).isEmpty() && pantry.getItem(0).getCount() == 3, "Then the food, as before");
        level.setBlockAndUpdate(below, Blocks.STONE.defaultBlockState());
        helper.succeed();
    }

    /** In the Pantry window a member takes the emeralds, a stranger only sees them, and nobody puts anything in. */
    private static void window(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = TavernGameTests.pantry(helper);
        JobBlockEntity pantry = pantry(helper, pos);
        pantry.payIntoTill(5);
        Settlement settlement = SettlementData.get(level).settlementAt(pos).orElseThrow();
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        Ownership.appoint(level, settlement, founder.getUUID(), founder.getName().getString());

        JobBlockMenu strange = open(helper, pos, stranger);
        Slot till = tillSlot(helper, strange, pantry);
        helper.assertTrue(till.isActive() && till.getItem().getCount() == 5, "A stranger sees the till: " + till.getItem());
        strange.clicked(till.index, 0, ContainerInput.PICKUP, stranger);
        strange.clicked(till.index, 0, ContainerInput.QUICK_MOVE, stranger);
        helper.assertTrue(strange.getCarried().isEmpty() && till.getItem().getCount() == 5, "A stranger takes nothing: " + till.getItem());

        JobBlockMenu own = open(helper, pos, founder);
        Slot mine = tillSlot(helper, own, pantry);
        helper.assertFalse(mine.mayPlace(new ItemStack(Items.EMERALD)) || mine.mayPlace(new ItemStack(Items.BREAD)), "Nothing goes in");
        own.clicked(mine.index, 0, ContainerInput.QUICK_MOVE, founder);
        helper.assertTrue(mine.getItem().isEmpty() && founder.getInventory().countItem(Items.EMERALD) == 5,
                "Shift-click takes the emeralds: " + mine.getItem());
        Slot inventory = own.slots.stream().filter(slot -> slot.container == founder.getInventory()
                && slot.getItem().is(Items.EMERALD)).findFirst().orElseThrow();
        own.clicked(inventory.index, 0, ContainerInput.QUICK_MOVE, founder);
        helper.assertTrue(mine.getItem().isEmpty() && founder.getInventory().countItem(Items.EMERALD) == 5,
                "Shift-click puts no emerald back");
        helper.succeed();
    }

    /** An upgrade keeps the emeralds in the till, and a broken Pantry drops them. */
    private static void dropsWithTheBlock(GameTestHelper helper) {
        BlockPos pos = TavernGameTests.pantry(helper);
        JobBlockEntity pantry = pantry(helper, pos);
        pantry.payIntoTill(3);
        pantry.setJobLevel(2);
        helper.assertTrue(till(pantry).getCount() == 3 && pantry.getItem(27).isEmpty(), "The till moves behind the new slots: " + till(pantry));
        helper.getLevel().destroyBlock(pos, false);
        int dropped = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(3.0),
                item -> item.getItem().is(Items.EMERALD)).stream().mapToInt(item -> item.getItem().getCount()).sum();
        helper.assertTrue(dropped == 3, "Three emeralds lie there: " + dropped);
        helper.succeed();
    }

    private static JobBlockMenu open(GameTestHelper helper, BlockPos pos, Player player) {
        player.snapTo(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5);
        SettlementBlock block = JobBlockSite.blockAt(helper.getLevel(), pos).orElseThrow();
        JobBlockMenu menu = new JobBlockMenu(1, player.getInventory(), pantry(helper, pos), JobBlockInfo.of(block.jobType(), block.level()));
        player.containerMenu = menu;
        menu.setActiveTab(menu.tab(StorageTab.class).orElseThrow().index());
        return menu;
    }

    private static Slot tillSlot(GameTestHelper helper, JobBlockMenu menu, JobBlockEntity pantry) {
        return menu.slots.stream().filter(slot -> slot.container == pantry && slot.getContainerSlot() == pantry.tillSlot().orElseThrow())
                .findFirst().orElseThrow(() -> helper.assertionException("The window has no till slot"));
    }
}
