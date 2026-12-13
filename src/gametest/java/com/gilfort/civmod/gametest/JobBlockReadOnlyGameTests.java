package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.logistics.EnchantMark;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.StockRule;
import com.gilfort.civmod.menu.CivMenu;
import com.gilfort.civmod.menu.ClerkTabData;
import com.gilfort.civmod.menu.DeliveryOrdersTab;
import com.gilfort.civmod.menu.FoundTabData;
import com.gilfort.civmod.menu.FuelTabData;
import com.gilfort.civmod.menu.JobBlockInfo;
import com.gilfort.civmod.menu.JobBlockMenu;
import com.gilfort.civmod.menu.JobBlockPayloads;
import com.gilfort.civmod.menu.MissionsTab;
import com.gilfort.civmod.menu.MissionsTabData;
import com.gilfort.civmod.menu.PatternsTabData;
import com.gilfort.civmod.menu.StorageTab;
import com.gilfort.civmod.menu.WorkersTab;
import com.gilfort.civmod.menu.WorkersTabData;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.ownership.Ownership;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.OneTimeOrders;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;

import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the read-only JobBlock windows (spec #490, ticket #494; vault {@code Systems/Settlement.md}, decisions of
 * 2026-12-11): a stranger can open every window and look, and the server refuses every change it sends, by payload, menu
 * button, slot click and item. A member keeps every function. Players are server players with their own names, put into
 * vanilla scoreboard teams ({@link OwnershipPlayer}); the founder's team mate is the member, as in {@link OwnershipGameTests}.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class JobBlockReadOnlyGameTests {

    private static final String REFUSED_KEY = "civmod.ownership.refused";
    private static final Identifier NO_MISSION = CivMod.id("not_a_mission");

    private JobBlockReadOnlyGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "jobblock_read_only_every_payload_is_guarded", JobBlockReadOnlyGameTests::everyPayloadIsGuarded);
            TestFunctions.register(helper, "jobblock_read_only_stock_rules_and_orders", JobBlockReadOnlyGameTests::stockRulesAndOrders);
            TestFunctions.register(helper, "jobblock_read_only_workers_and_buttons", JobBlockReadOnlyGameTests::workersAndButtons);
            TestFunctions.register(helper, "jobblock_read_only_missions", JobBlockReadOnlyGameTests::missions);
            TestFunctions.register(helper, "jobblock_read_only_storage_slots", JobBlockReadOnlyGameTests::storageSlots);
            TestFunctions.register(helper, "jobblock_read_only_pantry_slots", JobBlockReadOnlyGameTests::pantrySlots);
            TestFunctions.register(helper, "jobblock_read_only_delivery_order_slots", JobBlockReadOnlyGameTests::deliveryOrderSlots);
            TestFunctions.register(helper, "jobblock_read_only_upgrade_and_ledger", JobBlockReadOnlyGameTests::upgradeAndLedger);
            TestFunctions.register(helper, "jobblock_read_only_window_names_the_founder", JobBlockReadOnlyGameTests::windowNamesTheFounder);
            TestFunctions.register(helper, "jobblock_read_only_open_settlement_and_operator", JobBlockReadOnlyGameTests::openSettlementAndOperator);
        });
    }

    // ---------------------------------------------------------------- fixtures

    /** A settlement whose founder has one team mate; the stranger is in no team. */
    private record Cast(GameTestHelper helper, Settlement settlement, OwnershipPlayer founder, OwnershipPlayer mate, OwnershipPlayer stranger) {

        /** Founds the settlement of {@code pos} by a new founder who has a team mate, and adds a stranger. */
        static Cast of(GameTestHelper helper, BlockPos pos) {
            ServerLevel level = helper.getLevel();
            Settlement settlement = SettlementData.get(level).settlementAt(pos).orElseThrow();
            OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
            OwnershipPlayer mate = OwnershipPlayer.of(helper, "mate");
            OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
            Ownership.appoint(level, settlement, founder.getUUID(), founder.getName().getString());
            PlayerTeam team = level.getScoreboard().addPlayerTeam("ro_" + UUID.randomUUID().toString().substring(0, 8));
            level.getScoreboard().addPlayerToTeam(founder.getScoreboardName(), team);
            level.getScoreboard().addPlayerToTeam(mate.getScoreboardName(), team);
            return new Cast(helper, settlement, founder, mate, stranger);
        }
    }

    /** The window of the JobBlock at a position, as the server opens it for a player standing at the block. */
    private static JobBlockMenu open(GameTestHelper helper, BlockPos pos, Player player) {
        ServerLevel level = helper.getLevel();
        player.snapTo(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5);
        SettlementBlock block = JobBlockSite.blockAt(level, pos).orElseThrow();
        JobBlockMenu menu = new JobBlockMenu(1, player.getInventory(), (JobBlockEntity) level.getBlockEntity(pos), JobBlockInfo.of(block.jobType(), block.level()));
        player.containerMenu = menu;
        return menu;
    }

    /** The refusals a player has received so far. */
    private static long refusals(OwnershipPlayer player) {
        return player.overlays().stream().filter(message -> message.getContents() instanceof TranslatableContents contents
                && contents.getKey().equals(REFUSED_KEY)).count();
    }

    private static Slot inventorySlot(JobBlockMenu menu, int containerSlot) {
        return menu.slots.stream().filter(slot -> slot.container instanceof Inventory && slot.getContainerSlot() == containerSlot).findFirst().orElseThrow();
    }

    // ---------------------------------------------------------------- payloads

    /** One of every client to server payload of a JobBlock window that changes something, for a window with container id 1. */
    private static List<Consumer<Player>> everyChangingPayload() {
        UUID anyone = UUID.randomUUID();
        return List.of(
                player -> JobBlockPayloads.editRule(new ClerkTabData.Edit(1, 0, Optional.empty()), player),
                player -> JobBlockPayloads.order(new ClerkTabData.Order(1, ItemKey.of(Items.TORCH), 4, false), player),
                player -> JobBlockPayloads.withdraw(new ClerkTabData.Withdraw(1, anyone), player),
                player -> JobBlockPayloads.editPattern(new PatternsTabData.Edit.Clear(1, ModJobs.CLERK.get(), 0), player),
                player -> JobBlockPayloads.editFuel(new FuelTabData.Edit(1, FuelTabData.Op.CLEAR, 0, Items.COAL), player),
                player -> JobBlockPayloads.toggleExcluded(new FoundTabData.Toggle(1, ModJobs.MINER.get(), CivMod.id("stone")), player),
                player -> JobBlockPayloads.worker(new WorkersTab.Worker(1, anyone, false), player),
                player -> JobBlockPayloads.workerAuto(new WorkersTab.WorkerAuto(1, anyone, true), player),
                player -> JobBlockPayloads.autoAssignment(new WorkersTabData.Auto(1, ModJobs.DELIVERYMAN.get(), true), player),
                player -> JobBlockPayloads.markMission(new MissionsTabData.Mark(1, 0, NO_MISSION, true), player),
                player -> JobBlockPayloads.autoMission(new MissionsTabData.AutoMission(1, NO_MISSION, true), player),
                player -> JobBlockPayloads.assignMission(new MissionsTabData.Assign(1, 0, NO_MISSION, Optional.empty()), player));
    }

    /**
     * Every payload handler asks first, before it looks for its tab, so a stranger is refused by each of them (one action bar
     * message per payload) and a member by none. Looking at a settler (the click on a worker row that opens its window) is
     * no change and stays allowed.
     */
    private static void everyPayloadIsGuarded(GameTestHelper helper) {
        BlockPos clerk = helper.absolutePos(WorkersTabGameTests.CLERK);
        WorkersTabGameTests.clerkBlock(helper);
        Cast cast = Cast.of(helper, clerk);
        open(helper, clerk, cast.stranger());
        open(helper, clerk, cast.mate());
        List<Consumer<Player>> payloads = everyChangingPayload();

        payloads.forEach(payload -> payload.accept(cast.stranger()));
        payloads.forEach(payload -> payload.accept(cast.mate()));
        JobBlockPayloads.worker(new WorkersTab.Worker(1, UUID.randomUUID(), true), cast.stranger());

        helper.assertTrue(refusals(cast.stranger()) == payloads.size(), "One refusal per payload of a stranger: " + cast.stranger().overlays().size() + " of " + payloads.size());
        helper.assertTrue(cast.mate().overlays().isEmpty(), "A member is refused nothing: " + cast.mate().overlays());
        helper.succeed();
    }

    /** A stranger changes no stock rule and places or withdraws no order; a member does. */
    private static void stockRulesAndOrders(GameTestHelper helper) {
        BlockPos clerk = helper.absolutePos(WorkersTabGameTests.CLERK);
        WorkersTabGameTests.clerkBlock(helper);
        Cast cast = Cast.of(helper, clerk);
        JobBlockMenu strangerWindow = open(helper, clerk, cast.stranger());
        JobBlockMenu mateWindow = open(helper, clerk, cast.mate());
        StockRule rule = StockRule.minimum(0, ItemKey.of(Items.TORCH), 8, 0);

        JobBlockPayloads.editRule(new ClerkTabData.Edit(strangerWindow.containerId, 0, Optional.of(rule)), cast.stranger());
        JobBlockPayloads.order(new ClerkTabData.Order(strangerWindow.containerId, ItemKey.of(Items.COAL), 4, false), cast.stranger());
        JobBlockPayloads.order(new ClerkTabData.Order(strangerWindow.containerId, ItemKey.of(Items.IRON_PICKAXE), 1, true), cast.stranger());
        helper.assertTrue(cast.settlement().block(clerk).orElseThrow().stockRule(0).isEmpty(), "A stranger sets no rule");
        helper.assertTrue(Requests.byPriority(cast.settlement()).isEmpty(), "A stranger orders nothing: " + Requests.byPriority(cast.settlement()));

        JobBlockPayloads.order(new ClerkTabData.Order(mateWindow.containerId, ItemKey.of(Items.COAL), 4, false), cast.mate());
        helper.assertTrue(Requests.byPriority(cast.settlement()).size() == 1, "A member orders: " + Requests.byPriority(cast.settlement()));
        JobBlockPayloads.order(new ClerkTabData.Order(mateWindow.containerId, ItemKey.of(Items.IRON_PICKAXE), 1, true), cast.mate());
        helper.assertTrue(Requests.byPriority(cast.settlement()).stream().anyMatch(order -> order.mark() == EnchantMark.FROM_PLAYER),
                "and orders an enchanted piece: " + Requests.byPriority(cast.settlement()));
        Requests.byPriority(cast.settlement()).stream().filter(Request::marked).findFirst()
                .ifPresent(order -> OneTimeOrders.withdraw(SettlementData.get(helper.getLevel()), clerk, order.id()));
        UUID order = Requests.byPriority(cast.settlement()).get(0).id();
        JobBlockPayloads.withdraw(new ClerkTabData.Withdraw(strangerWindow.containerId, order), cast.stranger());
        helper.assertTrue(Requests.get(cast.settlement(), order).isPresent(), "A stranger withdraws no order");
        JobBlockPayloads.editRule(new ClerkTabData.Edit(mateWindow.containerId, 0, Optional.of(rule)), cast.mate());
        helper.assertTrue(cast.settlement().block(clerk).orElseThrow().stockRule(0).isPresent(), "A member sets a rule");
        JobBlockPayloads.editRule(new ClerkTabData.Edit(strangerWindow.containerId, 0, Optional.empty()), cast.stranger());
        helper.assertTrue(cast.settlement().block(clerk).orElseThrow().stockRule(0).isPresent(), "A stranger deletes no rule");
        helper.assertTrue(refusals(cast.stranger()) == 5 && cast.mate().overlays().isEmpty(), "Refused five times, with a message: " + cast.stranger().overlays());
        helper.succeed();
    }

    /**
     * The Workers tab: a stranger unassigns nobody and presses none of the tab's buttons, and can still switch tabs and open
     * a settler's window; a member does all of it.
     */
    private static void workersAndButtons(GameTestHelper helper) {
        BlockPos clerk = helper.absolutePos(WorkersTabGameTests.CLERK);
        Settlement settlement = WorkersTabGameTests.clerkBlock(helper);
        Settler worker = WorkersTabGameTests.settler(helper, settlement, "Walter", new BlockPos(3, 1, 3));
        WorkersTabGameTests.hire(helper, worker, ModJobs.DELIVERYMAN.get());
        Cast cast = Cast.of(helper, clerk);
        JobBlockMenu strangerWindow = open(helper, clerk, cast.stranger());
        JobBlockMenu mateWindow = open(helper, clerk, cast.mate());
        SettlementBlock block = settlement.block(clerk).orElseThrow();
        boolean supply = block.autoSupply();

        JobBlockPayloads.worker(new WorkersTab.Worker(strangerWindow.containerId, worker.getUUID(), false), cast.stranger());
        helper.assertTrue(block.assignee(worker.getUUID()).isPresent(), "A stranger unassigns nobody");
        helper.assertFalse(strangerWindow.clickMenuButton(cast.stranger(), strangerWindow.tab(WorkersTab.class).orElseThrow().supplyButtonId(!supply)),
                "A stranger's button press is not taken");
        helper.assertTrue(block.autoSupply() == supply, "A stranger switches no supply");
        helper.assertTrue(strangerWindow.clickMenuButton(cast.stranger(), CivMenu.tabButtonId(1)) && strangerWindow.getActiveTab() == 1,
                "A stranger switches the tab");
        helper.assertTrue(refusals(cast.stranger()) == 2, "Two refusals: " + cast.stranger().overlays());

        helper.assertTrue(mateWindow.clickMenuButton(cast.mate(), mateWindow.tab(WorkersTab.class).orElseThrow().supplyButtonId(!supply)) && block.autoSupply() == !supply,
                "A member switches the supply");
        JobBlockPayloads.worker(new WorkersTab.Worker(mateWindow.containerId, worker.getUUID(), false), cast.mate());
        helper.assertTrue(block.assignee(worker.getUUID()).isEmpty(), "A member unassigns");
        helper.assertTrue(cast.mate().overlays().isEmpty(), "A member is refused nothing");
        worker.discard();
        helper.succeed();
    }

    /** The Mission Board: a stranger changes no mark; a member does. */
    private static void missions(GameTestHelper helper) {
        Settler adventurer = MissionRunGameTests.adventurer(helper);
        BlockPos board = helper.absolutePos(MissionRunGameTests.BOARD);
        Cast cast = Cast.of(helper, board);
        JobBlockMenu strangerWindow = open(helper, board, cast.stranger());
        JobBlockMenu mateWindow = open(helper, board, cast.mate());
        MissionsTabData start = MissionsTabGameTests.sees(mateWindow);
        int index = 0;
        while (!start.offer().get(index).marked()) {
            index++;
        }
        Identifier mission = start.offer().get(index).mission();

        JobBlockPayloads.markMission(new MissionsTabData.Mark(strangerWindow.containerId, index, mission, false), cast.stranger());
        helper.assertTrue(MissionsTabGameTests.sees(mateWindow).offer().get(index).marked(), "A stranger unmarks nothing");
        JobBlockPayloads.markMission(new MissionsTabData.Mark(mateWindow.containerId, index, mission, false), cast.mate());
        helper.assertFalse(MissionsTabGameTests.sees(mateWindow).offer().get(index).marked(), "A member unmarks");
        helper.assertTrue(refusals(cast.stranger()) == 1 && cast.mate().overlays().isEmpty(), "One refusal, for the stranger");
        helper.assertTrue(strangerWindow.tab(MissionsTab.class).isPresent(), "The stranger's window has the Mission Board tab");
        adventurer.discard();
        helper.succeed();
    }

    // ---------------------------------------------------------------- slots

    /**
     * A JobBlock with storage slots: a stranger takes nothing out and puts nothing in, by click, shift-click, number key or
     * double click; a member does.
     */
    private static void storageSlots(GameTestHelper helper) {
        BlockPos pos = helper.absolutePos(new BlockPos(1, 1, 1));
        TestSettlements.setBlock(helper, new BlockPos(1, 1, 1), ModBlocks.LUMBERJACK_BLOCK.get());
        Cast cast = Cast.of(helper, pos);
        JobBlockEntity storage = (JobBlockEntity) helper.getLevel().getBlockEntity(pos);
        storage.setItem(0, new ItemStack(Items.COAL, 5));
        JobBlockMenu window = open(helper, pos, cast.stranger());
        window.setActiveTab(window.tab(StorageTab.class).orElseThrow().index());
        Slot hotbar = inventorySlot(window, 0);

        window.clicked(0, 0, ContainerInput.PICKUP, cast.stranger());
        helper.assertTrue(window.getCarried().isEmpty() && storage.getItem(0).getCount() == 5, "A stranger picks nothing up");
        window.setCarried(new ItemStack(Items.DIRT, 3));
        window.clicked(1, 0, ContainerInput.PICKUP, cast.stranger());
        helper.assertTrue(storage.getItem(1).isEmpty() && window.getCarried().getCount() == 3, "A stranger puts nothing in");
        window.clicked(2, 1, ContainerInput.PICKUP, cast.stranger());
        helper.assertTrue(storage.getItem(2).isEmpty(), "Nor one item with a right click");
        window.setCarried(new ItemStack(Items.COAL, 1));
        window.clicked(hotbar.index, 0, ContainerInput.PICKUP_ALL, cast.stranger());
        helper.assertTrue(storage.getItem(0).getCount() == 5, "A double click collects nothing from the storage");
        window.setCarried(ItemStack.EMPTY);
        window.clicked(0, 0, ContainerInput.SWAP, cast.stranger());
        helper.assertTrue(hotbar.getItem().isEmpty() && storage.getItem(0).getCount() == 5, "A number key moves nothing out");
        hotbar.set(new ItemStack(Items.STICK, 2));
        window.clicked(hotbar.index, 0, ContainerInput.QUICK_MOVE, cast.stranger());
        helper.assertTrue(hotbar.getItem().getCount() == 2 && storage.getItem(1).isEmpty(), "Shift-click moves nothing in");
        window.clicked(0, 0, ContainerInput.QUICK_MOVE, cast.stranger());
        helper.assertTrue(storage.getItem(0).getCount() == 5, "Shift-click moves nothing out");
        helper.assertTrue(refusals(cast.stranger()) >= 6, "Every refusal sends the message: " + refusals(cast.stranger()));

        JobBlockMenu mateWindow = open(helper, pos, cast.mate());
        mateWindow.setActiveTab(mateWindow.tab(StorageTab.class).orElseThrow().index());
        mateWindow.clicked(0, 0, ContainerInput.PICKUP, cast.mate());
        helper.assertTrue(mateWindow.getCarried().getCount() == 5 && storage.getItem(0).isEmpty(), "A member picks the stack up");
        mateWindow.clicked(1, 0, ContainerInput.PICKUP, cast.mate());
        helper.assertTrue(storage.getItem(1).getCount() == 5, "A member puts it back");
        helper.assertTrue(cast.mate().overlays().isEmpty(), "A member is refused nothing");
        helper.succeed();
    }

    /** The Pantry takes food from a member only, and gives it to a member only. */
    private static void pantrySlots(GameTestHelper helper) {
        BlockPos pos = helper.absolutePos(new BlockPos(1, 1, 1));
        TestSettlements.setBlock(helper, new BlockPos(1, 1, 1), ModBlocks.PANTRY_BLOCK.get());
        Cast cast = Cast.of(helper, pos);
        JobBlockEntity pantry = (JobBlockEntity) helper.getLevel().getBlockEntity(pos);
        pantry.setItem(0, new ItemStack(Items.BREAD, 4));
        JobBlockMenu window = open(helper, pos, cast.stranger());
        window.setActiveTab(window.tab(StorageTab.class).orElseThrow().index());

        window.setCarried(new ItemStack(Items.BREAD, 2));
        window.clicked(1, 0, ContainerInput.PICKUP, cast.stranger());
        helper.assertTrue(pantry.getItem(1).isEmpty() && window.getCarried().getCount() == 2, "A stranger stocks no food");
        window.setCarried(ItemStack.EMPTY);
        window.clicked(0, 0, ContainerInput.PICKUP, cast.stranger());
        helper.assertTrue(window.getCarried().isEmpty() && pantry.getItem(0).getCount() == 4, "A stranger takes no food");

        JobBlockMenu mateWindow = open(helper, pos, cast.mate());
        mateWindow.setActiveTab(mateWindow.tab(StorageTab.class).orElseThrow().index());
        mateWindow.clicked(0, 0, ContainerInput.PICKUP, cast.mate());
        helper.assertTrue(mateWindow.getCarried().getCount() == 4, "A member takes the food");
        helper.succeed();
    }

    /** The Clerk's Delivery Orders slots: a stranger puts no slip in and takes none out. */
    private static void deliveryOrderSlots(GameTestHelper helper) {
        BlockPos clerk = helper.absolutePos(WorkersTabGameTests.CLERK);
        WorkersTabGameTests.clerkBlock(helper);
        Cast cast = Cast.of(helper, clerk);
        JobBlockMenu window = open(helper, clerk, cast.stranger());
        DeliveryOrdersTab orders = window.tab(DeliveryOrdersTab.class).orElseThrow();
        window.setActiveTab(orders.index());
        List<Slot> slips = window.slots.stream().filter(slot -> slot.container.getContainerSize() == com.gilfort.civmod.settlement.DeliveryOrders.MAX_SLOTS).toList();
        ItemStack slip = ShiftClickGameTests.filledSlip(clerk, 1);

        window.setCarried(slip.copy());
        window.clicked(slips.get(0).index, 0, ContainerInput.PICKUP, cast.stranger());
        helper.assertTrue(!slips.get(0).hasItem(), "A stranger puts no slip in");
        inventorySlot(window, 0).set(slip.copy());
        window.clicked(inventorySlot(window, 0).index, 0, ContainerInput.QUICK_MOVE, cast.stranger());
        helper.assertTrue(!slips.get(0).hasItem(), "Nor by shift-click");

        JobBlockMenu mateWindow = open(helper, clerk, cast.mate());
        mateWindow.setActiveTab(orders.index());
        List<Slot> mateSlips = mateWindow.slots.stream().filter(slot -> slot.container.getContainerSize() == com.gilfort.civmod.settlement.DeliveryOrders.MAX_SLOTS).toList();
        mateWindow.setCarried(slip.copy());
        mateWindow.clicked(mateSlips.get(0).index, 0, ContainerInput.PICKUP, cast.mate());
        helper.assertTrue(mateSlips.get(0).hasItem(), "A member puts a slip in");
        window.setCarried(ItemStack.EMPTY);
        window.clicked(slips.get(0).index, 0, ContainerInput.PICKUP, cast.stranger());
        helper.assertTrue(window.getCarried().isEmpty() && mateSlips.get(0).hasItem(), "A stranger takes no slip out");
        helper.succeed();
    }

    // ---------------------------------------------------------------- items

    /** A Ledger and an Upgrade item on a JobBlock change it for a member and are kept by a stranger. */
    private static void upgradeAndLedger(GameTestHelper helper) {
        BlockPos clerk = helper.absolutePos(WorkersTabGameTests.CLERK);
        WorkersTabGameTests.clerkBlock(helper);
        Cast cast = Cast.of(helper, clerk);
        JobBlockEntity entity = (JobBlockEntity) helper.getLevel().getBlockEntity(clerk);
        int ledgers = entity.getLedgers();
        int level = entity.getJobLevel();
        ItemStack ledger = new ItemStack(ModItems.LEDGER.get());
        ItemStack upgrade = new ItemStack(ModItems.JOB_BLOCK_UPGRADE_3.get());

        use(helper, cast.stranger(), clerk, ledger);
        use(helper, cast.stranger(), clerk, upgrade);
        helper.assertTrue(entity.getLedgers() == ledgers && ledger.getCount() == 1, "A stranger's Ledger changes nothing and is kept");
        helper.assertTrue(entity.getJobLevel() == level && upgrade.getCount() == 1, "A stranger's Upgrade item changes nothing and is kept");
        helper.assertTrue(refusals(cast.stranger()) == 2, "Both refused with a message: " + cast.stranger().overlays());

        use(helper, cast.mate(), clerk, ledger);
        helper.assertTrue(entity.getLedgers() == ledgers + 1, "A member's Ledger counts");
        helper.succeed();
    }

    private static void use(GameTestHelper helper, Player player, BlockPos pos, ItemStack stack) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        helper.getLevel().getBlockState(pos).useItemOn(stack, helper.getLevel(), player, InteractionHand.MAIN_HAND, hit);
    }

    // ---------------------------------------------------------------- the look

    /** A stranger's window knows who manages the settlement (the "Managed by ..." header); a member's window has no header. */
    private static void windowNamesTheFounder(GameTestHelper helper) {
        BlockPos clerk = helper.absolutePos(WorkersTabGameTests.CLERK);
        WorkersTabGameTests.clerkBlock(helper);
        Cast cast = Cast.of(helper, clerk);
        JobBlockEntity entity = (JobBlockEntity) helper.getLevel().getBlockEntity(clerk);
        cast.stranger().snapTo(clerk.getX() + 0.5, clerk.getY() + 1, clerk.getZ() + 0.5);

        JobBlockMenu strangerWindow = (JobBlockMenu) entity.createMenu(1, cast.stranger().getInventory(), cast.stranger());
        JobBlockMenu mateWindow = (JobBlockMenu) entity.createMenu(2, cast.mate().getInventory(), cast.mate());
        helper.assertTrue(strangerWindow.access().managedBy().equals(Optional.of(cast.founder().getName().getString())),
                "The stranger's window names the founder: " + strangerWindow.access());
        helper.assertTrue(strangerWindow.isReadOnly(), "The stranger's window is read only");
        helper.assertTrue(mateWindow.access().managedBy().isEmpty() && !mateWindow.isReadOnly(), "The member's window is not");
        helper.succeed();
    }

    /** A settlement without a founder and an operator keep every function, whoever they are. */
    private static void openSettlementAndOperator(GameTestHelper helper) {
        BlockPos clerk = helper.absolutePos(WorkersTabGameTests.CLERK);
        WorkersTabGameTests.clerkBlock(helper);
        OwnershipPlayer anyone = OwnershipPlayer.of(helper, "anyone");
        OwnershipPlayer operator = OwnershipPlayer.of(helper, "op", net.minecraft.world.level.GameType.SURVIVAL, true);
        JobBlockMenu anyoneWindow = open(helper, clerk, anyone);

        JobBlockPayloads.order(new ClerkTabData.Order(anyoneWindow.containerId, ItemKey.of(Items.COAL), 4, false), anyone);
        helper.assertTrue(Requests.byPriority(SettlementData.get(helper.getLevel()).settlementAt(clerk).orElseThrow()).size() == 1, "Without a founder anyone orders");
        helper.assertFalse(anyoneWindow.isReadOnly(), "Without a founder the window is not read only");

        Cast cast = Cast.of(helper, clerk);
        JobBlockMenu operatorWindow = open(helper, clerk, operator);
        JobBlockPayloads.order(new ClerkTabData.Order(operatorWindow.containerId, ItemKey.of(Items.TORCH), 4, false), operator);
        helper.assertTrue(Requests.byPriority(cast.settlement()).size() == 2 && operator.overlays().isEmpty(), "An operator orders at a settlement of somebody else");
        helper.succeed();
    }
}
