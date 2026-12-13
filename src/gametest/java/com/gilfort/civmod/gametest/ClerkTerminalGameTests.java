package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.ClerkTerminal;
import com.gilfort.civmod.logistics.EnchantMark;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.StockRule;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.menu.StorageTerminal;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.OneTimeOrders;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.StockRules;
import com.gilfort.civmod.settlement.TestAssignments;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;
import net.neoforged.neoforge.transfer.item.ItemResource;

/**
 * GameTests for the Clerk's storage terminal (#174): the list, taking and storing, the shift, the pause of the rule
 * checks and the deltas.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ClerkTerminalGameTests {

    private static final UUID VIEWER = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

    private ClerkTerminalGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "storage_terminal_entries", ClerkTerminalGameTests::entries);
            register(helper, "storage_terminal_use", ClerkTerminalGameTests::use);
            register(helper, "storage_terminal_take_one", ClerkTerminalGameTests::takeOne);
            register(helper, "storage_terminal_take_one_no_exp", ClerkTerminalGameTests::takeOneNoExp);
            register(helper, "storage_terminal_closed", ClerkTerminalGameTests::closed);
            register(helper, "storage_terminal_pauses_checks", ClerkTerminalGameTests::pausesChecks);
            register(helper, "storage_terminal_delta", ClerkTerminalGameTests::delta);
            register(helper, "storage_terminal_amount_text", ClerkTerminalGameTests::amountText);
            register(helper, "storage_terminal_order", ClerkTerminalGameTests::order);
            register(helper, "storage_terminal_order_enchanted", ClerkTerminalGameTests::orderEnchanted);
            register(helper, "storage_terminal_order_refused", ClerkTerminalGameTests::orderRefused);
            register(helper, "storage_terminal_order_other_window", ClerkTerminalGameTests::orderOtherWindow);
            register(helper, "storage_terminal_order_off_shift", ClerkTerminalGameTests::orderOffShift);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    private static Container chest(GameTestHelper helper) {
        return (Container) helper.getLevel().getBlockEntity(helper.absolutePos(new BlockPos(4, 1, 1)));
    }

    private static ItemStack named(String name, int count) {
        ItemStack stack = new ItemStack(Items.STICK, count);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        return stack;
    }

    /** Settler Clara as the working Clerk, and her settler window as a player next to her has it open. */
    private record Counter(BlockPos clerk, Settlement settlement, Settler clara, SettlerMenu menu) {
    }

    /** Opens Clara's window for the player on the Storage tab, as the tick of the open window does. */
    private static Counter counter(GameTestHelper helper, Player player) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ClerkGameTests.clerkWithStorage(helper);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        Settler clara = ClerkGameTests.settler(helper, new BlockPos(2, 1, 4), data, settlement);
        helper.assertTrue(TestAssignments.assign(data, clerk, clara.getUUID(), "Clara", settlement.id(), List.of(), ModJobs.CLERK.get())
                == JobAssignments.AssignResult.OK, "Clerk assigned");
        clara.addJob(new SettlerJob(ModJobs.CLERK.get(), clerk));
        player.snapTo(clara.getX(), clara.getY(), clara.getZ());
        SettlerMenu menu = new SettlerMenu(1, player.getInventory(), clara, SettlerInfo.of(clara));
        menu.terminal().update(level, player.getUUID(), Optional.of(clerk), true, menu.containerId, DayClock.dayTime(level));
        return new Counter(clerk, settlement, clara, menu);
    }

    /** Closes the window and frees the Clerk JobBlock. */
    private static void close(GameTestHelper helper, Counter counter, Player player) {
        counter.menu().removed(player);
        TestAssignments.unassign(SettlementData.get(helper.getLevel()), counter.clerk());
        counter.clara().discard();
    }

    /** The order panel posts the one-time order of the Stock tab's Once area to the settler's Clerk. */
    private static void order(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Counter counter = counter(helper, player);

        helper.assertTrue(counter.menu().terminalOrder(player, ItemKey.of(Items.TORCH), 8, EnchantMark.NONE), "On shift next to Clara: ordered");

        List<Request> orders = Requests.oneTime(counter.settlement(), counter.clerk());
        helper.assertTrue(orders.size() == 1 && orders.getFirst().item().is(Items.TORCH) && orders.getFirst().amount() == 8,
                "Eight torches for this Clerk: " + orders);
        close(helper, counter, player);
        helper.succeed();
    }

    /** The box "enchanted" of the order panel: the order posts an order from the player for the plain piece; an item that cannot be enchanted is refused. */
    private static void orderEnchanted(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Counter counter = counter(helper, player);
        ItemKey pickaxe = ItemKey.of(Items.IRON_PICKAXE);

        helper.assertTrue(counter.menu().terminalOrder(player, pickaxe, 2, EnchantMark.ofPlayerOrder(true)), "The box checked: ordered");
        helper.assertFalse(counter.menu().terminalOrder(player, ItemKey.of(Items.TORCH), 1, EnchantMark.ofPlayerOrder(true)), "A torch cannot be enchanted: refused");
        helper.assertTrue(counter.menu().terminalOrder(player, pickaxe, 1, EnchantMark.ofPlayerOrder(false)), "The box unchecked: a plain order");

        List<Request> orders = Requests.oneTime(counter.settlement(), counter.clerk());
        helper.assertTrue(orders.size() == 2, "Two orders: " + orders);
        helper.assertTrue(orders.stream().anyMatch(order -> order.item().equals(pickaxe) && order.amount() == 2 && order.mark() == EnchantMark.FROM_PLAYER),
                "Two iron pickaxes from the player, enchanted: " + orders);
        helper.assertTrue(orders.stream().anyMatch(order -> order.item().equals(pickaxe) && order.amount() == 1 && order.mark() == EnchantMark.NONE),
                "and a plain one: " + orders);
        close(helper, counter, player);
        helper.succeed();
    }

    /** Wrong tab, too far away, no Clerk job and an amount out of bounds: no order. */
    private static void orderRefused(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = TestPlayers.add(helper, helper.absoluteVec(new Vec3(2.5, 1.0, 4.5)));
        Counter counter = counter(helper, player);
        SettlerMenu menu = counter.menu();
        ItemKey torch = ItemKey.of(Items.TORCH);

        menu.setActiveTab(SettlerMenu.TAB_OVERVIEW);
        helper.assertFalse(menu.terminalOrder(player, torch, 1, EnchantMark.NONE), "Another tab: refused");
        menu.setActiveTab(SettlerMenu.TAB_STORAGE);

        player.snapTo(counter.clara().getX() + 9, counter.clara().getY(), counter.clara().getZ());
        helper.assertFalse(menu.terminalOrder(player, torch, 1, EnchantMark.NONE), "Nine blocks away: refused");
        player.snapTo(counter.clara().getX(), counter.clara().getY(), counter.clara().getZ());

        helper.assertFalse(menu.terminalOrder(player, torch, 0, EnchantMark.NONE), "Amount 0: refused");
        helper.assertFalse(menu.terminalOrder(player, torch, -4, EnchantMark.NONE), "A negative amount: refused");
        helper.assertFalse(menu.terminalOrder(player, torch, OneTimeOrders.MAX_AMOUNT + 1, EnchantMark.NONE), "Above the limit: refused");
        helper.assertFalse(menu.terminalOrder(player, ItemKey.EMPTY, 1, EnchantMark.NONE), "No item: refused");
        helper.assertTrue(Requests.oneTime(counter.settlement(), counter.clerk()).isEmpty(), "Nothing posted so far");

        helper.assertTrue(menu.terminalOrder(player, torch, 1, EnchantMark.NONE) && menu.terminalOrder(player, torch, OneTimeOrders.MAX_AMOUNT, EnchantMark.NONE),
                "Both ends of the amount range are fine");

        // The Clerk loses the job: the next tick of the window closes the storage.
        counter.clara().setJobs(List.of());
        menu.terminal().update(level, player.getUUID(), Optional.empty(), true, menu.containerId, DayClock.dayTime(level));
        helper.assertFalse(menu.terminalOrder(player, torch, 1, EnchantMark.NONE), "No Clerk job: refused");
        helper.assertTrue(Requests.oneTime(counter.settlement(), counter.clerk()).size() == 2, "Still two orders");
        close(helper, counter, player);
        TestPlayers.remove(player);
        helper.succeed();
    }

    /** An order packet that names another window, or arrives without an open settler window, posts nothing. */
    private static void orderOtherWindow(GameTestHelper helper) {
        ServerPlayer player = TestPlayers.add(helper, helper.absoluteVec(new Vec3(2.5, 1.0, 4.5)));
        Counter counter = counter(helper, player);
        SettlerMenu menu = counter.menu();
        ItemKey torch = ItemKey.of(Items.TORCH);

        player.containerMenu = menu;
        helper.assertFalse(new StorageTerminal.Order(menu.containerId + 1, torch, 1, false).place(player), "Another container id: refused");
        player.containerMenu = player.inventoryMenu;
        helper.assertFalse(new StorageTerminal.Order(menu.containerId, torch, 1, false).place(player), "No settler window open: refused");
        helper.assertTrue(Requests.oneTime(counter.settlement(), counter.clerk()).isEmpty(), "Nothing posted");

        player.containerMenu = menu;
        helper.assertTrue(new StorageTerminal.Order(menu.containerId, torch, 2, false).place(player), "The packet of the open window orders");
        helper.assertTrue(Requests.oneTime(counter.settlement(), counter.clerk()).size() == 1, "One order");
        close(helper, counter, player);
        TestPlayers.remove(player);
        helper.succeed();
    }

    /** After the Clerk's shift the terminal takes no order. */
    private static void orderOffShift(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Counter counter = counter(helper, player);

        helper.assertFalse(counter.menu().terminalOrder(player, ItemKey.of(Items.TORCH), 8, EnchantMark.NONE), "Off shift: refused");

        helper.assertTrue(Requests.oneTime(counter.settlement(), counter.clerk()).isEmpty(), "Nothing posted");
        close(helper, counter, player);
        helper.succeed();
    }

    /** Opens the Storage tab of the Clerk for the viewer and returns the first sync. */
    private static StorageTerminal.Sync open(GameTestHelper helper, StorageTerminal terminal, BlockPos clerk, long dayTime) {
        return terminal.update(helper.getLevel(), VIEWER, Optional.of(clerk), true, 1, dayTime).orElseThrow();
    }

    /** Stacks with different components are separate entries; the same resource in several slots adds up. */
    private static void entries(GameTestHelper helper) {
        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        Container chest = chest(helper);
        chest.setItem(0, new ItemStack(Items.STICK, 3));
        chest.setItem(1, new ItemStack(Items.STICK, 4));
        chest.setItem(2, named("Wand", 2));
        StorageTerminal terminal = new StorageTerminal(true);
        StorageTerminal.Sync sync = open(helper, terminal, clerk, ClerkGameTests.MORNING);
        helper.assertTrue(sync.full() && sync.open(), "The first sync is the full list of a Clerk on shift");
        helper.assertTrue(sync.entries().size() == 2, "A plain and a named stick are two entries: " + sync.entries().size());
        long plain = sync.entries().stream().filter(entry -> !entry.icon().has(DataComponents.CUSTOM_NAME)).mapToLong(StorageTerminal.Entry::amount).sum();
        helper.assertTrue(plain == 7, "Two slots of plain sticks add up: " + plain);
        // Leaving the tab and coming back at once sends the full list at once.
        terminal.update(helper.getLevel(), VIEWER, Optional.of(clerk), false, 1, ClerkGameTests.MORNING);
        StorageTerminal.Sync again = terminal.update(helper.getLevel(), VIEWER, Optional.of(clerk), true, 1, ClerkGameTests.MORNING).orElse(null);
        helper.assertTrue(again != null && again.full() && again.entries().size() == 2, "Reopening sends the full list again");
        terminal.stop(VIEWER);
        helper.succeed();
    }

    /** Take a stack, half a stack, store one and all; what does not fit stays with the player. */
    private static void use(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        Container chest = chest(helper);
        chest.setItem(0, new ItemStack(Items.COBBLESTONE, 64));
        chest.setItem(1, new ItemStack(Items.COBBLESTONE, 36));
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        StorageTerminal terminal = new StorageTerminal(true);
        open(helper, terminal, clerk, ClerkGameTests.MORNING);
        ItemStack cobble = new ItemStack(Items.COBBLESTONE);

        terminal.click(player, level, ClerkGameTests.MORNING, cobble, StorageTerminal.Action.TAKE_STACK);
        helper.assertTrue(player.containerMenu.getCarried().getCount() == 64, "A left click takes a stack: " + player.containerMenu.getCarried());
        terminal.click(player, level, ClerkGameTests.MORNING, cobble, StorageTerminal.Action.TAKE_STACK);
        helper.assertTrue(player.containerMenu.getCarried().getCount() == 64, "With an item on the cursor nothing is taken");

        terminal.click(player, level, ClerkGameTests.MORNING, ItemStack.EMPTY, StorageTerminal.Action.STORE_ONE);
        helper.assertTrue(player.containerMenu.getCarried().getCount() == 63, "A right click with an item stores one");
        terminal.click(player, level, ClerkGameTests.MORNING, ItemStack.EMPTY, StorageTerminal.Action.STORE);
        helper.assertTrue(player.containerMenu.getCarried().isEmpty(), "A click with an item stores it all");
        // Storing follows the delivery order of the linked containers.
        helper.assertTrue(ClerkStorage.stock(level, clerk, true).count(ItemKey.of(Items.COBBLESTONE)) == 100, "Everything is back");

        terminal.click(player, level, ClerkGameTests.MORNING, cobble, StorageTerminal.Action.TAKE_HALF);
        helper.assertTrue(player.containerMenu.getCarried().getCount() == 32, "A right click takes half a stack");
        player.containerMenu.setCarried(ItemStack.EMPTY);

        terminal.click(player, level, ClerkGameTests.MORNING, cobble, StorageTerminal.Action.TAKE_TO_INVENTORY);
        helper.assertTrue(player.getInventory().countItem(Items.COBBLESTONE) == 64, "A shift-click moves a stack into the inventory");
        terminal.stop(VIEWER);
        helper.succeed();
    }

    /** Take one: 1 on an empty cursor, 1 more of the same item, never above the maximum stack, never what is not there. */
    private static void takeOne(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        Container chest = chest(helper);
        chest.setItem(0, new ItemStack(Items.COBBLESTONE, 64));
        chest.setItem(1, new ItemStack(Items.COBBLESTONE, 10));
        chest.setItem(2, new ItemStack(Items.BREAD, 1));
        chest.setItem(3, named("Wand", 5));
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        StorageTerminal terminal = new StorageTerminal(true);
        open(helper, terminal, clerk, ClerkGameTests.MORNING);
        ItemStack cobble = new ItemStack(Items.COBBLESTONE);

        terminal.click(player, level, ClerkGameTests.MORNING, cobble, StorageTerminal.Action.TAKE_ONE);
        helper.assertTrue(player.containerMenu.getCarried().is(Items.COBBLESTONE) && player.containerMenu.getCarried().getCount() == 1,
                "An empty cursor gets exactly 1: " + player.containerMenu.getCarried());
        helper.assertTrue(count(chest, Items.COBBLESTONE) == 73, "The storage lost 1: " + count(chest, Items.COBBLESTONE));
        terminal.click(player, level, ClerkGameTests.MORNING, cobble, StorageTerminal.Action.TAKE_ONE);
        terminal.click(player, level, ClerkGameTests.MORNING, cobble, StorageTerminal.Action.TAKE_ONE);
        helper.assertTrue(player.containerMenu.getCarried().getCount() == 3, "Each further click adds 1: " + player.containerMenu.getCarried());
        helper.assertTrue(count(chest, Items.COBBLESTONE) == 71, "The storage lost 3 in all: " + count(chest, Items.COBBLESTONE));

        // The maximum stack size stops it.
        player.containerMenu.setCarried(new ItemStack(Items.COBBLESTONE, 63));
        terminal.click(player, level, ClerkGameTests.MORNING, cobble, StorageTerminal.Action.TAKE_ONE);
        helper.assertTrue(player.containerMenu.getCarried().getCount() == 64, "Up to the maximum stack: " + player.containerMenu.getCarried());
        int before = count(chest, Items.COBBLESTONE);
        terminal.click(player, level, ClerkGameTests.MORNING, cobble, StorageTerminal.Action.TAKE_ONE);
        helper.assertTrue(player.containerMenu.getCarried().getCount() == 64 && count(chest, Items.COBBLESTONE) == before,
                "A full cursor stack: nothing happens");

        // A different item, or the same item with other components, does nothing.
        player.containerMenu.setCarried(new ItemStack(Items.BREAD, 2));
        terminal.click(player, level, ClerkGameTests.MORNING, cobble, StorageTerminal.Action.TAKE_ONE);
        helper.assertTrue(player.containerMenu.getCarried().is(Items.BREAD) && player.containerMenu.getCarried().getCount() == 2
                && count(chest, Items.COBBLESTONE) == before, "A different item on the cursor: nothing happens");
        player.containerMenu.setCarried(new ItemStack(Items.STICK, 2));
        terminal.click(player, level, ClerkGameTests.MORNING, named("Wand", 1), StorageTerminal.Action.TAKE_ONE);
        helper.assertTrue(player.containerMenu.getCarried().getCount() == 2 && count(chest, Items.STICK) == 5,
                "Same item, other components: nothing happens");

        // Never more than the storage holds: the last bread goes, then the entry is gone.
        player.containerMenu.setCarried(ItemStack.EMPTY);
        ItemStack bread = new ItemStack(Items.BREAD);
        terminal.click(player, level, ClerkGameTests.MORNING, bread, StorageTerminal.Action.TAKE_ONE);
        terminal.click(player, level, ClerkGameTests.MORNING, bread, StorageTerminal.Action.TAKE_ONE);
        helper.assertTrue(player.containerMenu.getCarried().getCount() == 1 && count(chest, Items.BREAD) == 0,
                "Only what the storage holds: " + player.containerMenu.getCarried());

        // An entry the storage no longer holds, and free space.
        player.containerMenu.setCarried(ItemStack.EMPTY);
        terminal.click(player, level, ClerkGameTests.MORNING, new ItemStack(Items.DIAMOND), StorageTerminal.Action.TAKE_ONE);
        terminal.click(player, level, ClerkGameTests.MORNING, ItemStack.EMPTY, StorageTerminal.Action.TAKE_ONE);
        helper.assertTrue(player.containerMenu.getCarried().isEmpty(), "A missing entry gives nothing: " + player.containerMenu.getCarried());
        terminal.stop(VIEWER);
        helper.succeed();
    }

    /** Taking through the terminal gives the Clerk no EXP, take one included. */
    private static void takeOneNoExp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ClerkGameTests.clerkWithStorage(helper);
        chest(helper).setItem(0, new ItemStack(Items.COBBLESTONE, 10));
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        Settler clara = ClerkGameTests.settler(helper, new BlockPos(2, 1, 4), data, settlement);
        helper.assertTrue(TestAssignments.assign(data, clerk, clara.getUUID(), "Clara", settlement.id(), List.of(), ModJobs.CLERK.get())
                == JobAssignments.AssignResult.OK, "Clerk assigned");
        clara.addJob(new SettlerJob(ModJobs.CLERK.get(), clerk));
        int before = clara.getSkills().get(ModJobs.CLERK.get()).exp();
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        StorageTerminal terminal = new StorageTerminal(true);
        open(helper, terminal, clerk, ClerkGameTests.MORNING);
        ItemStack cobble = new ItemStack(Items.COBBLESTONE);
        terminal.click(player, level, ClerkGameTests.MORNING, cobble, StorageTerminal.Action.TAKE_ONE);
        terminal.click(player, level, ClerkGameTests.MORNING, cobble, StorageTerminal.Action.TAKE_ONE);
        helper.assertTrue(player.containerMenu.getCarried().getCount() == 2, "Two taken: " + player.containerMenu.getCarried());
        helper.assertTrue(clara.getSkills().get(ModJobs.CLERK.get()).exp() == before && clara.getSkills().get(ModJobs.CLERK.get()).level() == 1,
                "No EXP for the Clerk");
        terminal.stop(VIEWER);
        TestAssignments.unassign(data, clerk);
        helper.succeed();
    }

    /** Outside the Clerk's shift the list stays but is closed; clicks do nothing, and the flag flips when the shift ends. */
    private static void closed(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        chest(helper).setItem(0, new ItemStack(Items.BREAD, 5));
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        StorageTerminal terminal = new StorageTerminal(true);
        helper.assertTrue(open(helper, terminal, clerk, ClerkGameTests.MORNING).open(), "On shift: open");

        // The next sync is due after a second: the ticks before it send nothing.
        for (int i = 0; i < StorageTerminal.SYNC_INTERVAL - 1; i++) {
            terminal.update(level, VIEWER, Optional.of(clerk), true, 1, ClerkGameTests.EVENING);
        }
        StorageTerminal.Sync evening = terminal.update(level, VIEWER, Optional.of(clerk), true, 1, ClerkGameTests.EVENING).orElse(null);
        helper.assertTrue(evening != null && !evening.open() && !terminal.onShift(), "The shift ended: the closed state is sent");
        terminal.click(player, level, ClerkGameTests.EVENING, new ItemStack(Items.BREAD), StorageTerminal.Action.TAKE_STACK);
        helper.assertTrue(player.containerMenu.getCarried().isEmpty() && count(chest(helper), Items.BREAD) == 5, "Closed: nothing is taken");
        terminal.click(player, level, ClerkGameTests.EVENING, new ItemStack(Items.BREAD), StorageTerminal.Action.TAKE_ONE);
        helper.assertTrue(player.containerMenu.getCarried().isEmpty() && count(chest(helper), Items.BREAD) == 5, "Closed: take one does nothing");
        helper.assertTrue(terminal.usable(level, ClerkGameTests.EVENING).isEmpty(), "Closed: no usable storage");
        terminal.stop(VIEWER);
        helper.succeed();
    }

    /** An open Storage tab pauses the Clerk's rule checks; closing it checks once. */
    private static void pausesChecks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        helper.assertTrue(StockRules.setRule(data, clerk, StockRule.minimum(0, ItemKey.of(Items.TORCH), 10, 0)), "Rule set");

        ClerkTerminal.open(level, clerk, VIEWER);
        helper.assertTrue(ClerkTerminal.viewed(level, clerk), "Viewed");
        StockRules.check(level, clerk, ClerkGameTests.MORNING);
        helper.assertTrue(Requests.byPriority(settlement).isEmpty(), "Open tab: no request");

        ClerkTerminal.close(level, clerk, VIEWER);
        helper.assertFalse(ClerkTerminal.viewed(level, clerk), "Not viewed any more");
        helper.assertTrue(Requests.byPriority(settlement).size() == 1, "Closing checks once: " + Requests.byPriority(settlement));
        helper.succeed();
    }

    /** After the full list only what changed is sent, and a vanished item is sent with amount 0. */
    private static void delta(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        Container chest = chest(helper);
        chest.setItem(0, new ItemStack(Items.BREAD, 5));
        chest.setItem(1, new ItemStack(Items.APPLE, 2));
        StorageTerminal terminal = new StorageTerminal(true);
        open(helper, terminal, clerk, ClerkGameTests.MORNING);

        chest.setItem(0, new ItemStack(Items.BREAD, 9));
        chest.setItem(1, ItemStack.EMPTY);
        chest.setItem(2, new ItemStack(Items.CARROT, 1));
        List<StorageTerminal.Entry> changed = null;
        for (int i = 0; i <= StorageTerminal.SYNC_INTERVAL && changed == null; i++) {
            Optional<StorageTerminal.Sync> sync = terminal.update(level, VIEWER, Optional.of(clerk), true, 1, ClerkGameTests.MORNING);
            changed = sync.map(StorageTerminal.Sync::entries).orElse(null);
            helper.assertTrue(sync.isEmpty() || !sync.get().full(), "A later sync is a delta");
        }
        helper.assertTrue(changed != null && changed.size() == 3, "Bread changed, apple gone, carrot new: " + changed);
        helper.assertTrue(changed.stream().anyMatch(entry -> entry.icon().is(Items.APPLE) && entry.amount() == 0L), "The apple is gone");
        helper.assertTrue(changed.stream().noneMatch(entry -> entry.icon().is(Items.COBBLESTONE)), "Unchanged items are not sent");
        helper.assertTrue(terminal.entries().get(ItemResource.of(new ItemStack(Items.BREAD))) == 9L, "The sent state is kept");
        terminal.stop(VIEWER);
        helper.succeed();
    }

    /** Amounts below 1,000 as they are, then "1.2k", "12k", "1.2M". */
    private static void amountText(GameTestHelper helper) {
        helper.assertValueEqual(StorageTerminal.shortAmount(7L), "7", "7");
        helper.assertValueEqual(StorageTerminal.shortAmount(999L), "999", "999");
        helper.assertValueEqual(StorageTerminal.shortAmount(1000L), "1k", "1,000");
        helper.assertValueEqual(StorageTerminal.shortAmount(1234L), "1.2k", "1,234");
        helper.assertValueEqual(StorageTerminal.shortAmount(12345L), "12k", "12,345");
        helper.assertValueEqual(StorageTerminal.shortAmount(1_234_567L), "1.2M", "1,234,567");
        helper.succeed();
    }

    private static int count(Container container, net.minecraft.world.item.Item item) {
        int count = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            if (container.getItem(i).is(item)) {
                count += container.getItem(i).getCount();
            }
        }
        return count;
    }
}
