package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.gametest.InnGameTests.Inn;
import com.gilfort.civmod.inn.InnRules;
import com.gilfort.civmod.inn.Inns;
import com.gilfort.civmod.inn.VisitorOffer;
import com.gilfort.civmod.item.JobPicker;
import com.gilfort.civmod.item.ScrollBinding;
import com.gilfort.civmod.logistics.DeliverySlip;
import com.gilfort.civmod.logistics.EnchantMark;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.menu.CivMenu;
import com.gilfort.civmod.menu.CraftingFill;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.menu.StorageTerminal;
import com.gilfort.civmod.npc.Corpse;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.SettlerJobs;
import com.gilfort.civmod.ownership.Ownership;
import com.gilfort.civmod.ownership.WindowAccess;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModClothing;
import com.gilfort.civmod.registry.ModClothing.ClothSet;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.equipment.ArmorType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the settler windows and interactions for strangers (spec #490, ticket #496; vault {@code Systems/Settlement.md},
 * decisions of 2026-12-11): a stranger opens a settler window and looks, and feeds, heals, talks to and revives settlers. Every
 * change is refused by the server with an action bar message: job buttons and payloads, dismissing, the Clerk's storage tab, the
 * settler's slots, hiring, dressing, handing over a Delivery Slip and the Scroll of Assignment. A member keeps every function. Players
 * are server players put into vanilla scoreboard teams ({@link OwnershipPlayer}), as in {@link JobBlockReadOnlyGameTests}.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class SettlerStrangerGameTests {

    private static final String REFUSED_KEY = "civmod.ownership.refused";
    private static final BlockPos CHEST = new BlockPos(4, 1, 1);
    private static final BlockPos NEAR_BED = new BlockPos(1, 1, 6);

    private SettlerStrangerGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "settler_stranger_window_names_the_founder", SettlerStrangerGameTests::windowNamesTheFounder);
            TestFunctions.register(helper, "settler_stranger_every_payload_is_guarded", SettlerStrangerGameTests::everyPayloadIsGuarded);
            TestFunctions.register(helper, "settler_stranger_job_buttons", SettlerStrangerGameTests::jobButtons);
            TestFunctions.register(helper, "settler_stranger_clerk_storage", SettlerStrangerGameTests::clerkStorage);
            TestFunctions.register(helper, "settler_stranger_inventory_slots", SettlerStrangerGameTests::inventorySlots);
            TestFunctions.register(helper, "settler_stranger_helps", SettlerStrangerGameTests::helps);
            TestFunctions.register(helper, "settler_stranger_revives", SettlerStrangerGameTests::revives);
            TestFunctions.register(helper, "settler_stranger_dress_and_slip", SettlerStrangerGameTests::dressAndSlip);
            TestFunctions.register(helper, "settler_stranger_scroll_assigns_nothing", SettlerStrangerGameTests::scrollAssignsNothing);
            TestFunctions.register(helper, "settler_stranger_scroll_changes_no_points", SettlerStrangerGameTests::scrollChangesNoPoints);
            TestFunctions.register(helper, "settler_stranger_visitor_hire_and_ask", SettlerStrangerGameTests::visitorHireAndAsk);
            TestFunctions.register(helper, "settler_stranger_open_settlement_and_operator", SettlerStrangerGameTests::openSettlementAndOperator);
        });
    }

    // ---------------------------------------------------------------- fixtures

    /** A settlement whose founder has one team mate; the stranger is in no team. */
    private record Cast(Settlement settlement, OwnershipPlayer founder, OwnershipPlayer mate, OwnershipPlayer stranger) {

        static Cast of(GameTestHelper helper, Settlement settlement) {
            ServerLevel level = helper.getLevel();
            OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
            OwnershipPlayer mate = OwnershipPlayer.of(helper, "mate");
            OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
            Ownership.appoint(level, settlement, founder.getUUID(), founder.getName().getString());
            PlayerTeam team = level.getScoreboard().addPlayerTeam("ss_" + UUID.randomUUID().toString().substring(0, 8));
            level.getScoreboard().addPlayerToTeam(founder.getScoreboardName(), team);
            level.getScoreboard().addPlayerToTeam(mate.getScoreboardName(), team);
            return new Cast(settlement, founder, mate, stranger);
        }
    }

    /** A Clerk with a chest, and Clara, the working Clerk; the cast owns the settlement. */
    private record Counter(Cast cast, BlockPos clerk, Settler clara) {

        static Counter of(GameTestHelper helper) {
            return of(helper, true);
        }

        /** @param withFounder whether the settlement has a founder; without one it is open to everyone */
        static Counter of(GameTestHelper helper, boolean withFounder) {
            ServerLevel level = helper.getLevel();
            BlockPos clerk = ClerkGameTests.clerkWithStorage(helper);
            SettlementData data = SettlementData.get(level);
            Settlement settlement = data.settlementAt(clerk).orElseThrow();
            Settler clara = ClerkGameTests.settler(helper, new BlockPos(2, 1, 4), data, settlement);
            helper.assertTrue(TestAssignments.assign(data, clerk, clara.getUUID(), "Clara", settlement.id(), List.of(), ModJobs.CLERK.get())
                    == JobAssignments.AssignResult.OK, "Clerk assigned");
            clara.addJob(new SettlerJob(ModJobs.CLERK.get(), clerk));
            Cast cast = withFounder ? Cast.of(helper, settlement)
                    : new Cast(settlement, OwnershipPlayer.of(helper, "founder"), OwnershipPlayer.of(helper, "mate"), OwnershipPlayer.of(helper, "stranger"));
            return new Counter(cast, clerk, clara);
        }

        /** Clara's window as the server opens it for a player at her side, on the Storage tab as the tick of the open window has it. */
        SettlerMenu open(ServerLevel level, OwnershipPlayer player, int containerId) {
            player.snapTo(clara.getX(), clara.getY(), clara.getZ());
            SettlerMenu menu = new SettlerMenu(containerId, player.getInventory(), clara, SettlerInfo.of(clara));
            player.containerMenu = menu;
            menu.terminal().update(level, player.getUUID(), Optional.of(clerk), true, menu.containerId, DayClock.dayTime(level));
            return menu;
        }

        void end(GameTestHelper helper) {
            TestAssignments.unassign(SettlementData.get(helper.getLevel()), clerk);
            clara.discard();
            helper.succeed();
        }
    }

    /** The refusals a player has received so far. */
    private static long refusals(OwnershipPlayer player) {
        return player.overlays().stream().filter(message -> message.getContents() instanceof TranslatableContents contents
                && contents.getKey().equals(REFUSED_KEY)).count();
    }

    private static Container chest(GameTestHelper helper) {
        return (Container) helper.getLevel().getBlockEntity(helper.absolutePos(CHEST));
    }

    private static Slot inventorySlot(SettlerMenu menu, int containerSlot) {
        return menu.slots.stream().filter(slot -> slot.container instanceof Inventory && slot.getContainerSlot() == containerSlot).findFirst().orElseThrow();
    }

    private static Slot settlerSlot(SettlerMenu menu, int containerSlot) {
        return menu.slots.stream().filter(slot -> !(slot.container instanceof Inventory) && slot.getContainerSlot() == containerSlot).findFirst().orElseThrow();
    }

    // ---------------------------------------------------------------- the window

    /**
     * The window opens for a stranger with the founder's name, a member's window has no name, and the name takes the same way to
     * the client as the rest of the opening data.
     */
    private static void windowNamesTheFounder(GameTestHelper helper) {
        Counter counter = Counter.of(helper);
        Cast cast = counter.cast();

        counter.clara().openWindow(cast.stranger(), Optional.empty());
        SettlerMenu strangerWindow = (SettlerMenu) cast.stranger().containerMenu;
        helper.assertTrue(strangerWindow.isReadOnly(), "A stranger's window is read only");
        helper.assertTrue(strangerWindow.access().managedBy().equals(Ownership.founderName(helper.getLevel(), cast.settlement())),
                "It names the founder: " + strangerWindow.access());
        helper.assertTrue(strangerWindow.isLocked(settlerSlot(strangerWindow, 0)) && !strangerWindow.isLocked(inventorySlot(strangerWindow, 0)),
                "The settler's slots are locked, the player's own are not");
        counter.clara().openWindow(cast.mate(), Optional.empty());
        helper.assertFalse(((SettlerMenu) cast.mate().containerMenu).isReadOnly(), "A team mate's window is not");

        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        SettlerMenu.writeOpeningData(buffer, SettlerInfo.of(counter.clara()), strangerWindow.access());
        SettlerMenu client = new SettlerMenu(7, cast.stranger().getInventory(), buffer);
        helper.assertTrue(client.isReadOnly() && client.access().equals(strangerWindow.access()), "The client's window is read only too: " + client.access());
        helper.assertTrue(client.access().header().isPresent(), "And has the header");
        counter.end(helper);
    }

    /** A settlement without a founder and an operator: the window has every function, as before. */
    private static void openSettlementAndOperator(GameTestHelper helper) {
        Counter counter = Counter.of(helper, false);
        OwnershipPlayer anyone = OwnershipPlayer.of(helper, "anyone");
        OwnershipPlayer operator = OwnershipPlayer.of(helper, "operator", GameType.SURVIVAL, true);
        SettlerMenu open = counter.open(helper.getLevel(), anyone, 1);
        helper.assertTrue(open.access().equals(WindowAccess.FULL), "A settlement without a founder is open: " + open.access());
        helper.assertTrue(counter.clara().getJobs().size() == 1, "Clara has her job");
        open.clickMenuButton(anyone, SettlerJobs.REMOVE);
        helper.assertTrue(counter.clara().getJobs().isEmpty() && anyone.overlays().isEmpty(), "Anybody removes the job there");

        counter.clara().addJob(new SettlerJob(ModJobs.CLERK.get(), counter.clerk()));
        Ownership.appoint(helper.getLevel(), counter.cast().settlement(), UUID.randomUUID(), "Somebody");
        SettlerMenu operatorWindow = counter.open(helper.getLevel(), operator, 2);
        helper.assertTrue(operatorWindow.access().equals(WindowAccess.FULL), "An operator manages every settlement: " + operatorWindow.access());
        operatorWindow.clickMenuButton(operator, SettlerJobs.REMOVE);
        helper.assertTrue(counter.clara().getJobs().isEmpty() && operator.overlays().isEmpty(), "An operator removes the job");
        helper.assertTrue(counter.cast().settlement().origins().founder().isPresent() && counter.open(helper.getLevel(), anyone, 3).isReadOnly(),
                "The settlement has a founder now, and a player in no team is a stranger");
        counter.end(helper);
    }

    // ---------------------------------------------------------------- payloads and buttons

    /** One of every client to server payload and menu button of a settler window that changes something. */
    private static List<Consumer<OwnershipPlayer>> everyChange(Counter counter, SettlerMenu[] window, ItemStack scroll) {
        int id = 1;
        Settler clara = counter.clara();
        BlockPos clerk = counter.clerk();
        UUID holder = UUID.randomUUID();
        return List.of(
                player -> new SettlerMenu.SwitchJob(id, 0, ModJobs.CLERK.get()).handle(player),
                player -> new SettlerMenu.TryAgain(id, 0).handle(player),
                player -> new StorageTerminal.Click(id, new ItemStack(Items.COBBLESTONE), StorageTerminal.Action.TAKE_STACK).handle(player),
                player -> new StorageTerminal.Order(id, ItemKey.of(Items.TORCH), 4, false).handle(player),
                player -> new CraftingFill(id, List.of(List.of(new ItemStack(Items.STICK))), false, Optional.empty()).handle(player),
                player -> {
                    player.setItemInHand(InteractionHand.MAIN_HAND, scroll.copy());
                    JobPicker.choose(player, new JobPicker.Choose(clerk, clara.getId(), ModJobs.DELIVERYMAN.get()));
                },
                player -> {
                    player.setItemInHand(InteractionHand.MAIN_HAND, scroll.copy());
                    JobPicker.replace(player, new JobPicker.Replace(clerk, clara.getId(), ModJobs.DELIVERYMAN.get(), holder));
                },
                player -> window[0].clickMenuButton(player, SettlerJobs.MOVE_UP),
                player -> window[0].clickMenuButton(player, SettlerJobs.MOVE_DOWN),
                player -> window[0].clickMenuButton(player, SettlerMenu.BUTTON_ASK_STAY),
                player -> window[0].clickMenuButton(player, SettlerMenu.BUTTON_DISMISS),
                player -> window[0].clickMenuButton(player, SettlerJobs.REMOVE));
    }

    private static ItemStack scrollBoundTo(BlockPos jobBlock) {
        ItemStack scroll = new ItemStack(ModItems.SCROLL_OF_ASSIGNMENT.get());
        scroll.set(ModDataComponents.SCROLL_BINDING.get(), ScrollBinding.jobBlock(jobBlock, "Clerk"));
        return scroll;
    }

    /**
     * Every payload handler and menu button asks first, before it looks at the window's state, so a stranger is refused by each of
     * them (one action bar message each) and a member by none. Looking (switching tabs, opening the Administrator window) is no
     * change and is not asked.
     */
    private static void everyPayloadIsGuarded(GameTestHelper helper) {
        Counter counter = Counter.of(helper);
        Cast cast = counter.cast();
        ServerLevel level = helper.getLevel();
        SettlerMenu[] window = new SettlerMenu[1];
        List<Consumer<OwnershipPlayer>> changes = everyChange(counter, window, scrollBoundTo(counter.clerk()));

        window[0] = counter.open(level, cast.stranger(), 1);
        changes.forEach(change -> change.accept(cast.stranger()));
        helper.assertTrue(window[0].clickMenuButton(cast.stranger(), CivMenu.tabButtonId(SettlerMenu.TAB_NEEDS)) && window[0].getActiveTab() == SettlerMenu.TAB_NEEDS,
                "A stranger switches the tab");
        helper.assertTrue(refusals(cast.stranger()) == changes.size(),
                "One refusal per change of a stranger: " + refusals(cast.stranger()) + " of " + changes.size());
        helper.assertTrue(counter.clara().getJobs().size() == 1 && counter.clara().jobAt(counter.clerk()).isPresent(), "Clara keeps her job");

        window[0] = counter.open(level, cast.mate(), 1);
        changes.subList(0, changes.size() - 1).forEach(change -> change.accept(cast.mate()));
        helper.assertTrue(cast.mate().overlays().stream().noneMatch(message -> message.getContents() instanceof TranslatableContents contents
                && contents.getKey().equals(REFUSED_KEY)), "A member is refused nothing: " + cast.mate().overlays());
        counter.end(helper);
    }

    /** The job buttons: a stranger moves and removes nothing; a member does. */
    private static void jobButtons(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TestSettlements.setBlock(helper, new BlockPos(1, 1, 1), ModBlocks.LUMBERJACK_BLOCK.get());
        TestSettlements.setBlock(helper, new BlockPos(4, 1, 1), ModBlocks.MINER_BLOCK.get());
        BlockPos lumber = helper.absolutePos(new BlockPos(1, 1, 1));
        BlockPos miner = helper.absolutePos(new BlockPos(4, 1, 1));
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(lumber).orElseThrow();
        Settler settler = ClerkGameTests.settler(helper, new BlockPos(2, 1, 3), data, settlement);
        helper.assertTrue(SettlementWorld.assign(level, lumber, settler, ModJobs.LUMBERJACK.get()) == JobAssignments.AssignResult.OK, "Lumberjack");
        helper.assertTrue(SettlementWorld.assign(level, miner, settler, ModJobs.MINER.get()) == JobAssignments.AssignResult.OK, "Miner");
        List<SettlerJob> before = List.copyOf(settler.getJobs());
        Cast cast = Cast.of(helper, settlement);
        cast.stranger().snapTo(settler.getX(), settler.getY(), settler.getZ());
        cast.mate().snapTo(settler.getX(), settler.getY(), settler.getZ());
        SettlerMenu strangerWindow = new SettlerMenu(1, cast.stranger().getInventory(), settler, SettlerInfo.of(settler));
        SettlerMenu mateWindow = new SettlerMenu(2, cast.mate().getInventory(), settler, SettlerInfo.of(settler));

        helper.assertFalse(strangerWindow.clickMenuButton(cast.stranger(), SettlerJobs.MOVE_DOWN), "A stranger's button press is not taken");
        strangerWindow.clickMenuButton(cast.stranger(), SettlerJobs.REMOVE);
        helper.assertTrue(settler.getJobs().equals(before) && strangerWindow.getInfo().jobs().equals(before), "A stranger moves and removes nothing: " + settler.getJobs());
        helper.assertTrue(refusals(cast.stranger()) == 2, "Two refusals: " + cast.stranger().overlays());

        helper.assertTrue(mateWindow.clickMenuButton(cast.mate(), SettlerJobs.MOVE_DOWN) && settler.getJobs().get(0).equals(before.get(1)), "A member moves the job: " + settler.getJobs());
        mateWindow.clickMenuButton(cast.mate(), SettlerJobs.REMOVE);
        helper.assertTrue(settler.getJobs().size() == 1, "A member removes a job: " + settler.getJobs());
        helper.assertTrue(cast.mate().overlays().isEmpty(), "A member is refused nothing");
        SettlementWorld.setJobs(level, settler, List.of());
        settler.discard();
        helper.succeed();
    }

    // ---------------------------------------------------------------- Clerk storage

    /**
     * The Clerk's storage tab: a stranger takes nothing with a click, a shift-click or a number, stores nothing and orders nothing;
     * a member does all of it.
     */
    private static void clerkStorage(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Counter counter = Counter.of(helper);
        Cast cast = counter.cast();
        chest(helper).setItem(0, new ItemStack(Items.COBBLESTONE, 64));
        SettlerMenu strangerWindow = counter.open(level, cast.stranger(), 1);
        ItemStack cobble = new ItemStack(Items.COBBLESTONE);

        new StorageTerminal.Click(1, cobble, StorageTerminal.Action.TAKE_STACK).handle(cast.stranger());
        new StorageTerminal.Click(1, cobble, StorageTerminal.Action.TAKE_TO_INVENTORY).handle(cast.stranger());
        helper.assertTrue(strangerWindow.getCarried().isEmpty() && cast.stranger().getInventory().countItem(Items.COBBLESTONE) == 0
                && chest(helper).getItem(0).getCount() == 64, "A stranger takes nothing out");
        strangerWindow.setCarried(new ItemStack(Items.DIRT, 5));
        new StorageTerminal.Click(1, ItemStack.EMPTY, StorageTerminal.Action.STORE).handle(cast.stranger());
        helper.assertTrue(strangerWindow.getCarried().getCount() == 5 && chest(helper).countItem(Items.DIRT) == 0, "A stranger stores nothing");
        strangerWindow.setCarried(ItemStack.EMPTY);
        new StorageTerminal.Order(1, ItemKey.of(Items.TORCH), 4, false).handle(cast.stranger());
        new StorageTerminal.Order(1, ItemKey.of(Items.IRON_PICKAXE), 1, true).handle(cast.stranger());
        helper.assertTrue(Requests.oneTime(counter.cast().settlement(), counter.clerk()).isEmpty(), "A stranger orders nothing, not even an enchanted piece");

        Slot hotbar = inventorySlot(strangerWindow, 0);
        hotbar.set(new ItemStack(Items.STICK, 2));
        strangerWindow.clicked(hotbar.index, 0, ContainerInput.QUICK_MOVE, cast.stranger());
        helper.assertTrue(hotbar.getItem().getCount() == 2 && chest(helper).countItem(Items.STICK) == 0, "Shift-click stores nothing");
        helper.assertTrue(refusals(cast.stranger()) == 6, "Every refusal sends the message: " + refusals(cast.stranger()));

        SettlerMenu mateWindow = counter.open(level, cast.mate(), 2);
        new StorageTerminal.Click(2, cobble, StorageTerminal.Action.TAKE_STACK).handle(cast.mate());
        helper.assertTrue(mateWindow.getCarried().getCount() == 64 && chest(helper).countItem(Items.COBBLESTONE) == 0, "A member takes the stack");
        new StorageTerminal.Click(2, ItemStack.EMPTY, StorageTerminal.Action.STORE).handle(cast.mate());
        helper.assertTrue(mateWindow.getCarried().isEmpty() && chest(helper).countItem(Items.COBBLESTONE) == 64, "and stores it again");
        new StorageTerminal.Order(2, ItemKey.of(Items.TORCH), 4, false).handle(cast.mate());
        helper.assertTrue(Requests.oneTime(counter.cast().settlement(), counter.clerk()).size() == 1, "and orders");
        new StorageTerminal.Order(2, ItemKey.of(Items.IRON_PICKAXE), 1, true).handle(cast.mate());
        helper.assertTrue(Requests.oneTime(counter.cast().settlement(), counter.clerk()).stream().anyMatch(order -> order.mark() == EnchantMark.FROM_PLAYER),
                "and orders an enchanted piece");
        Slot mateHotbar = inventorySlot(mateWindow, 0);
        mateHotbar.set(new ItemStack(Items.STICK, 2));
        mateWindow.clicked(mateHotbar.index, 0, ContainerInput.QUICK_MOVE, cast.mate());
        helper.assertTrue(chest(helper).countItem(Items.STICK) == 2, "and shift-clicks into the storage");
        helper.assertTrue(cast.mate().overlays().isEmpty(), "A member is refused nothing");
        counter.end(helper);
    }

    // ---------------------------------------------------------------- slots

    /** The settler's belt, offhand and pockets: a stranger takes and puts nothing, by click, shift-click, double click or number key. */
    private static void inventorySlots(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Counter counter = Counter.of(helper);
        Cast cast = counter.cast();
        Settler clara = counter.clara();
        clara.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.COAL, 5));
        SettlerMenu window = counter.open(level, cast.stranger(), 1);
        window.setActiveTab(SettlerMenu.TAB_INVENTORY);
        Slot pocket = settlerSlot(window, Settler.POCKETS_START);
        Slot belt = settlerSlot(window, Settler.BELT_START);
        Slot hotbar = inventorySlot(window, 0);

        window.clicked(pocket.index, 0, ContainerInput.PICKUP, cast.stranger());
        helper.assertTrue(window.getCarried().isEmpty() && pocket.getItem().getCount() == 5, "A stranger picks nothing up");
        window.setCarried(new ItemStack(Items.IRON_PICKAXE));
        window.clicked(belt.index, 0, ContainerInput.PICKUP, cast.stranger());
        helper.assertTrue(belt.getItem().isEmpty() && window.getCarried().is(Items.IRON_PICKAXE), "A stranger puts no tool in the belt");
        helper.assertFalse(belt.mayPlace(new ItemStack(Items.IRON_PICKAXE)), "The belt takes no tool from a stranger");
        window.setCarried(new ItemStack(Items.COAL, 1));
        window.clicked(hotbar.index, 0, ContainerInput.PICKUP_ALL, cast.stranger());
        helper.assertTrue(pocket.getItem().getCount() == 5, "A double click collects nothing from the pockets");
        window.setCarried(ItemStack.EMPTY);
        window.clicked(pocket.index, 0, ContainerInput.SWAP, cast.stranger());
        helper.assertTrue(hotbar.getItem().isEmpty() && pocket.getItem().getCount() == 5, "A number key moves nothing out");
        hotbar.set(new ItemStack(Items.STICK, 2));
        window.clicked(hotbar.index, 0, ContainerInput.QUICK_MOVE, cast.stranger());
        helper.assertTrue(hotbar.getItem().getCount() == 2, "Shift-click moves nothing in");
        window.clicked(pocket.index, 0, ContainerInput.QUICK_MOVE, cast.stranger());
        helper.assertTrue(pocket.getItem().getCount() == 5, "Shift-click moves nothing out");
        helper.assertTrue(refusals(cast.stranger()) == 5, "Every click on a locked slot sends the message: " + refusals(cast.stranger()));

        SettlerMenu mateWindow = counter.open(level, cast.mate(), 2);
        mateWindow.setActiveTab(SettlerMenu.TAB_INVENTORY);
        Slot matePocket = settlerSlot(mateWindow, Settler.POCKETS_START);
        mateWindow.clicked(matePocket.index, 0, ContainerInput.PICKUP, cast.mate());
        helper.assertTrue(mateWindow.getCarried().getCount() == 5 && matePocket.getItem().isEmpty(), "A member picks the stack up");
        Slot mateBelt = settlerSlot(mateWindow, Settler.BELT_START);
        mateWindow.setCarried(new ItemStack(Items.IRON_PICKAXE));
        mateWindow.clicked(mateBelt.index, 0, ContainerInput.PICKUP, cast.mate());
        helper.assertTrue(mateBelt.getItem().is(Items.IRON_PICKAXE), "and puts a tool in the belt");
        helper.assertTrue(cast.mate().overlays().isEmpty(), "A member is refused nothing");
        counter.end(helper);
    }

    // ---------------------------------------------------------------- interactions

    private static void click(OwnershipPlayer player, Entity target, ItemStack held, boolean sneaking) {
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        player.setShiftKeyDown(sneaking);
        player.interactOn(target, InteractionHand.MAIN_HAND, target.position());
    }

    /** A stranger feeds, heals and talks to a settler and opens its window, and is refused nothing. */
    private static void helps(GameTestHelper helper) {
        Counter counter = Counter.of(helper);
        Cast cast = counter.cast();
        OwnershipPlayer stranger = cast.stranger();
        Settler clara = counter.clara();
        stranger.snapTo(clara.getX() + 1, clara.getY(), clara.getZ());

        ItemStack bread = new ItemStack(Items.BREAD, 3);
        clara.getFood().setAppetite(1.0F);
        click(stranger, clara, bread, false);
        helper.assertTrue(bread.getCount() == 2, "A stranger feeds: " + bread);

        clara.setHealth(clara.getMaxHealth() / 2);
        ItemStack apple = new ItemStack(Items.GOLDEN_APPLE, 2);
        click(stranger, clara, apple, false);
        helper.assertTrue(apple.getCount() == 1 && clara.hasEffect(MobEffects.REGENERATION), "A stranger heals: " + apple);

        click(stranger, clara, ItemStack.EMPTY, true);
        helper.assertFalse(stranger.chat().isEmpty(), "A stranger talks to it: " + stranger.chat());

        click(stranger, clara, ItemStack.EMPTY, false);
        helper.assertTrue(stranger.containerMenu instanceof SettlerMenu window && window.isReadOnly(), "A plain click opens the window, read only");
        helper.assertTrue(stranger.overlays().isEmpty(), "Nothing is refused: " + stranger.overlays());
        counter.end(helper);
    }

    /** A stranger revives a dead settler at its corpse with a revival item, as a member does. */
    private static void revives(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Counter counter = Counter.of(helper);
        Cast cast = counter.cast();
        Settler clara = counter.clara();
        UUID id = clara.getUUID();
        clara.kill(level);
        Corpse corpse = CorpseGameTests.onlyCorpse(helper, clara.blockPosition());
        cast.stranger().snapTo(corpse.getX() + 1, corpse.getY(), corpse.getZ());

        ItemStack totem = new ItemStack(Items.TOTEM_OF_UNDYING, 2);
        click(cast.stranger(), corpse, totem, false);

        helper.assertTrue(corpse.isRemoved() && level.getEntity(id) instanceof Settler revived && revived.isAlive(), "The settler is back");
        helper.assertTrue(totem.getCount() == 1 && cast.stranger().overlays().isEmpty(), "The totem is used up and nothing is refused: " + cast.stranger().overlays());
        if (level.getEntity(id) instanceof Settler revived) {
            TestAssignments.unassign(SettlementData.get(level), counter.clerk());
            revived.discard();
        }
        helper.succeed();
    }

    /** Dressing a settler and handing a Delivery Slip to its post: refused for a stranger, as before for a member. */
    private static void dressAndSlip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Counter counter = Counter.of(helper);
        Cast cast = counter.cast();
        Settler clara = counter.clara();
        ItemStack helmet = new ItemStack(ModClothing.piece(ClothSet.SIMPLE, ArmorType.HELMET).get());
        BlockPos chest = helper.absolutePos(CHEST);
        DeliverySlip slip = new DeliverySlip(UUID.randomUUID(), Optional.of(chest), List.of(counter.clerk()), false, List.of(), DeliverySlip.Variant.NEAREST, 0, 0,
                DeliverySlip.Status.OK);
        ItemStack slipItem = new ItemStack(ModItems.DELIVERY_SLIP.get());
        slipItem.set(ModDataComponents.DELIVERY_SLIP.get(), slip);
        SettlementBlock post = JobBlockSite.blockAt(level, counter.clerk()).orElseThrow();
        cast.stranger().snapTo(clara.getX() + 1, clara.getY(), clara.getZ());
        cast.mate().snapTo(clara.getX() + 1, clara.getY(), clara.getZ());

        ItemStack strangerHelmet = helmet.copy();
        click(cast.stranger(), clara, strangerHelmet, false);
        helper.assertTrue(strangerHelmet.getCount() == 1 && clara.getClothing().worn(EquipmentSlot.HEAD).isEmpty(), "A stranger dresses nobody");
        ItemStack strangerSlip = slipItem.copy();
        click(cast.stranger(), clara, strangerSlip, false);
        helper.assertTrue(strangerSlip.getCount() == 1 && post.orders().slip(0).isEmpty(), "A stranger hands over no slip");
        helper.assertTrue(refusals(cast.stranger()) == 2, "Two refusals: " + cast.stranger().overlays());

        ItemStack mateHelmet = helmet.copy();
        click(cast.mate(), clara, mateHelmet, false);
        helper.assertTrue(mateHelmet.isEmpty() && !clara.getClothing().worn(EquipmentSlot.HEAD).isEmpty(), "A member dresses it");
        ItemStack mateSlip = slipItem.copy();
        click(cast.mate(), clara, mateSlip, false);
        helper.assertTrue(mateSlip.isEmpty() && !post.orders().slip(0).isEmpty(), "A member hands the slip over");
        helper.assertTrue(cast.mate().overlays().isEmpty(), "A member is refused nothing");
        counter.end(helper);
    }

    // ---------------------------------------------------------------- the Scroll of Assignment

    /** The job picker and the scroll on a settler: a stranger assigns nothing; a member does. */
    private static void scrollAssignsNothing(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = helper.absolutePos(WorkersTabGameTests.CLERK);
        Settlement settlement = WorkersTabGameTests.clerkBlock(helper);
        Settler worker = WorkersTabGameTests.settler(helper, settlement, "Walter", new BlockPos(3, 1, 3));
        Cast cast = Cast.of(helper, settlement);
        ItemStack scroll = scrollBoundTo(clerk);
        cast.stranger().snapTo(worker.getX() + 1, worker.getY(), worker.getZ());
        cast.mate().snapTo(worker.getX() + 1, worker.getY(), worker.getZ());

        cast.stranger().setItemInHand(InteractionHand.MAIN_HAND, scroll.copy());
        JobPicker.choose(cast.stranger(), new JobPicker.Choose(clerk, worker.getId(), ModJobs.DELIVERYMAN.get()));
        helper.assertTrue(worker.jobAt(clerk).isEmpty(), "A stranger assigns nobody");
        click(cast.stranger(), worker, scroll.copy(), false);
        helper.assertTrue(refusals(cast.stranger()) == 2, "Both told: " + cast.stranger().overlays());

        cast.mate().setItemInHand(InteractionHand.MAIN_HAND, scroll.copy());
        JobPicker.choose(cast.mate(), new JobPicker.Choose(clerk, worker.getId(), ModJobs.DELIVERYMAN.get()));
        helper.assertTrue(worker.jobAt(clerk).isPresent(), "A member assigns");
        helper.assertTrue(cast.mate().overlays().stream().noneMatch(message -> message.getContents() instanceof TranslatableContents contents
                && contents.getKey().equals(REFUSED_KEY)), "A member is refused nothing: " + cast.mate().overlays());
        SettlementWorld.unassign(level, clerk, worker);
        worker.discard();
        helper.succeed();
    }

    /** The scroll on blocks: work points and beds change for a member and for nobody else. */
    private static void scrollChangesNoPoints(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TestSettlements.setBlock(helper, new BlockPos(1, 1, 1), ModBlocks.LUMBERJACK_BLOCK.get());
        BlockPos lumber = helper.absolutePos(new BlockPos(1, 1, 1));
        helper.setBlock(new BlockPos(3, 1, 3), Blocks.OAK_LOG);
        BlockPos log = helper.absolutePos(new BlockPos(3, 1, 3));
        BlockPos bed = VillagerConversionGameTests.bed(helper, NEAR_BED);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(lumber).orElseThrow();
        Settler settler = ClerkGameTests.settler(helper, new BlockPos(2, 1, 3), data, settlement);
        Cast cast = Cast.of(helper, settlement);
        ItemStack blockScroll = scrollBoundTo(lumber);
        ItemStack bedScroll = new ItemStack(ModItems.SCROLL_OF_ASSIGNMENT.get());
        bedScroll.set(ModDataComponents.SCROLL_BINDING.get(), ScrollBinding.settler(settler.getUUID(), "Sam"));

        use(level, cast.stranger(), blockScroll.copy(), log);
        helper.assertTrue(JobBlockSite.blockAt(level, lumber).orElseThrow().workPoints().isEmpty(), "A stranger adds no work point");
        use(level, cast.stranger(), bedScroll.copy(), bed);
        helper.assertTrue(settlement.bedOf(settler.getUUID()).isEmpty(), "A stranger gives no bed");
        helper.assertTrue(refusals(cast.stranger()) == 2, "Both told: " + cast.stranger().overlays());

        use(level, cast.mate(), blockScroll.copy(), log);
        helper.assertTrue(JobBlockSite.blockAt(level, lumber).orElseThrow().workPoints().size() == 1, "A member adds one");
        use(level, cast.mate(), bedScroll.copy(), bed);
        helper.assertTrue(settlement.bedOf(settler.getUUID()).isPresent(), "A member gives the bed");
        helper.assertTrue(cast.mate().overlays().stream().noneMatch(message -> message.getContents() instanceof TranslatableContents contents
                && contents.getKey().equals(REFUSED_KEY)), "A member is refused nothing");
        settler.discard();
        helper.succeed();
    }

    private static void use(ServerLevel level, OwnershipPlayer player, ItemStack scroll, BlockPos at) {
        player.setItemInHand(InteractionHand.MAIN_HAND, scroll);
        scroll.getItem().onItemUseFirst(scroll, new UseOnContext(level, player, InteractionHand.MAIN_HAND, scroll,
                new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false)));
    }

    // ---------------------------------------------------------------- visitors

    /** A stranger hires no visitor and asks none to stay; a member does both. */
    private static void visitorHireAndAsk(GameTestHelper helper) {
        InnRules.use(InnGameTests.rules(1.0, 0.0, 3));
        Inn inn = InnGameTests.inn(helper, 1, 1, true);
        VillagerConversionGameTests.bed(helper, NEAR_BED);
        InnGameTests.play(helper, inn, InnGameTests.today(helper), InnGameTests.NOON);
        List<Settler> visitors = InnGameTests.visitors(helper);
        helper.assertTrue(visitors.size() == 1, "One visitor came: " + visitors.size());
        Settler visitor = visitors.get(0);
        Cast cast = Cast.of(helper, inn.settlement());
        VisitorOffer offer = VisitorOffer.of(visitor);
        for (OwnershipPlayer player : List.of(cast.stranger(), cast.mate())) {
            player.snapTo(visitor.getX() + 1, visitor.getY(), visitor.getZ());
        }

        ItemStack strangerPrice = new ItemStack(offer.price().item(), offer.price().amount());
        click(cast.stranger(), visitor, strangerPrice, false);
        helper.assertTrue(visitor.isVisitor() && strangerPrice.getCount() == offer.price().amount(), "A stranger hires nobody, the price stays: " + strangerPrice);
        SettlerMenu strangerWindow = new SettlerMenu(1, cast.stranger().getInventory(), visitor, SettlerInfo.of(visitor));
        strangerWindow.clickMenuButton(cast.stranger(), SettlerMenu.BUTTON_ASK_STAY);
        helper.assertFalse(inn.settlement().inn().visits().get(visitor.getUUID()).asked(), "A stranger asks nobody to stay");
        helper.assertTrue(refusals(cast.stranger()) == 2, "Both told: " + cast.stranger().overlays());

        Inns.script(MasteryRolls.scripted(MasteryRolls.HIT));
        SettlerMenu mateWindow = new SettlerMenu(2, cast.mate().getInventory(), visitor, SettlerInfo.of(visitor));
        mateWindow.clickMenuButton(cast.mate(), SettlerMenu.BUTTON_ASK_STAY);
        helper.assertTrue(inn.settlement().inn().visits().get(visitor.getUUID()).asked(), "A member asks");
        ItemStack matePrice = new ItemStack(offer.price().item(), offer.price().amount());
        click(cast.mate(), visitor, matePrice, false);
        helper.assertTrue(!visitor.isVisitor() && matePrice.isEmpty(), "A member hires");
        helper.assertTrue(refusals(cast.mate()) == 0, "A member is refused nothing: " + cast.mate().overlays());

        Inns.script(null);
        SettlementData data = SettlementData.get(helper.getLevel());
        inn.settlement().bedOf(visitor.getUUID()).ifPresent(owned -> data.releaseBed(inn.settlement(), owned));
        data.removeMember(inn.settlement(), visitor.getUUID());
        visitor.discard();
        InnGameTests.end(helper, inn);
    }
}
