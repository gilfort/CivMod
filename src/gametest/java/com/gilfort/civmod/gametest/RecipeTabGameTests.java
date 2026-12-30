package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.ClerkUpgrade;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.menu.JobBlockMenu;
import com.gilfort.civmod.menu.JobBlockPayloads;
import com.gilfort.civmod.menu.PatternsTab;
import com.gilfort.civmod.menu.PatternsTabData;
import com.gilfort.civmod.menu.RecipeTerminal;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.menu.StationTypesTab;
import com.gilfort.civmod.menu.StorageTab;
import com.gilfort.civmod.menu.WorkersTab;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the recipe tab of the Clerk's terminal (#552): the Recipe Upgrade, the list of producing JobBlocks, editing the
 * patterns of a far block and everything that refuses it.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class RecipeTabGameTests {

    private static final BlockPos CLERK = new BlockPos(1, 1, 1);
    /** A producing JobBlock well out of the reach of a player at the Clerk. */
    private static final BlockPos FAR = new BlockPos(1, 1, 24);
    private static final BlockPos MINER = new BlockPos(6, 1, 1);
    /** Beyond every chunk a test loads. */
    private static final BlockPos UNLOADED = new BlockPos(5000, 1, 5000);
    private static final int CONTAINER = 1;

    private RecipeTabGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "recipe_tab_upgrade", RecipeTabGameTests::upgrade);
            register(helper, "recipe_tab_list", RecipeTabGameTests::list);
            register(helper, "recipe_tab_remote_edit", RecipeTabGameTests::remoteEdit);
            register(helper, "recipe_tab_refused", RecipeTabGameTests::refused);
            register(helper, "recipe_tab_stranger", RecipeTabGameTests::stranger);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** Settler Clara as the working Clerk, and a Craftsperson block far from her. */
    private record Office(BlockPos clerk, BlockPos far, Settlement settlement, Settler clara) {

        static Office of(GameTestHelper helper) {
            ServerLevel level = helper.getLevel();
            BlockPos clerk = ClerkGameTests.clerkWithStorage(helper);
            TestSettlements.setBlock(helper, FAR, ModBlocks.CRAFTSPERSON_BLOCK.get());
            SettlementData data = SettlementData.get(level);
            Settlement settlement = data.settlementAt(clerk).orElseThrow();
            helper.assertTrue(data.settlementAt(helper.absolutePos(FAR)).orElseThrow() == settlement, "One settlement");
            Settler clara = ClerkGameTests.settler(helper, new BlockPos(2, 1, 4), data, settlement);
            helper.assertTrue(TestAssignments.assign(data, clerk, clara.getUUID(), "Clara", settlement.id(), List.of(), ModJobs.CLERK.get())
                    == JobAssignments.AssignResult.OK, "Clerk assigned");
            clara.addJob(new SettlerJob(ModJobs.CLERK.get(), clerk));
            return new Office(clerk, helper.absolutePos(FAR), settlement, clara);
        }

        void upgrade(GameTestHelper helper) {
            CraftingUpgradeGameTests.click(helper, player(helper), CLERK, new ItemStack(ModItems.RECIPE_UPGRADE.get()));
        }

        OwnershipPlayer player(GameTestHelper helper) {
            OwnershipPlayer player = OwnershipPlayer.of(helper, "player");
            player.snapTo(clara.getX(), clara.getY(), clara.getZ());
            return player;
        }

        /** Clara's window on the recipe tab, as the player at her side has it. */
        SettlerMenu open(OwnershipPlayer player) {
            player.snapTo(clara.getX(), clara.getY(), clara.getZ());
            SettlerMenu menu = new SettlerMenu(CONTAINER, player.getInventory(), clara, SettlerInfo.of(clara));
            player.containerMenu = menu;
            menu.setActiveTab(SettlerMenu.TAB_RECIPES);
            return menu;
        }

        void end(GameTestHelper helper) {
            TestAssignments.unassign(SettlementData.get(helper.getLevel()), clerk);
            clara.discard();
            helper.succeed();
        }
    }

    /** The click on a row of the list; returns the window the player then has. */
    private static Optional<JobBlockMenu> choose(OwnershipPlayer player, BlockPos pos) {
        new RecipeTerminal.Open(CONTAINER, pos).handle(player);
        return player.containerMenu instanceof JobBlockMenu menu ? Optional.of(menu) : Optional.empty();
    }

    /** Book and Quill, Crafting Table, 2 Gold Ingots and a Diamond; used up once on the Clerk block, kept by the block item. */
    private static void upgrade(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = Office.of(helper);
        CraftingInput input = CraftingInput.of(3, 2, List.of(new ItemStack(Items.WRITABLE_BOOK), new ItemStack(Items.CRAFTING_TABLE),
                new ItemStack(Items.GOLD_INGOT), new ItemStack(Items.GOLD_INGOT), new ItemStack(Items.DIAMOND), ItemStack.EMPTY));
        var recipe = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, input, level);
        helper.assertTrue(recipe.isPresent() && recipe.get().value().assemble(input).is(ModItems.RECIPE_UPGRADE.get()), "Crafts the upgrade");

        OwnershipPlayer player = office.player(helper);
        ItemStack upgrade = new ItemStack(ModItems.RECIPE_UPGRADE.get());
        CraftingUpgradeGameTests.click(helper, player, CLERK, upgrade);
        JobBlockEntity clerk = helper.getBlockEntity(CLERK, JobBlockEntity.class);
        helper.assertTrue(upgrade.isEmpty() && clerk.hasUpgrade(ClerkUpgrade.RECIPE), "Used up on the Clerk JobBlock");
        helper.assertTrue(!clerk.hasUpgrade(ClerkUpgrade.CRAFTING), "It is its own upgrade");
        ItemStack second = new ItemStack(ModItems.RECIPE_UPGRADE.get());
        CraftingUpgradeGameTests.click(helper, player, CLERK, second);
        helper.assertTrue(second.getCount() == 1, "A second one is refused and kept");

        ItemStack drop = Block.getDrops(level.getBlockState(office.clerk()), level, office.clerk(), clerk).getFirst();
        helper.assertTrue(drop.get(ModDataComponents.CLERK_UPGRADES.get()).contains(ClerkUpgrade.RECIPE), "The block item keeps it");
        office.end(helper);
    }

    /** Every producing JobBlock of the settlement at any distance, an unloaded one marked; no other Job, no other settlement. */
    private static void list(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = Office.of(helper);
        SettlementData data = SettlementData.get(level);
        BlockPos unloaded = helper.absolutePos(UNLOADED);
        TestSettlements.record(data, office.settlement(), unloaded, ModJobs.SMITH.get());
        TestSettlements.setBlock(helper, MINER, ModBlocks.MINER_BLOCK.get());
        Settlement other = TestSettlements.another(data);
        BlockPos foreign = unloaded.above(5);
        TestSettlements.record(data, other, foreign, ModJobs.SMITH.get());
        OwnershipPlayer player = office.player(helper);
        SettlerMenu menu = office.open(player);
        long day = DayClock.dayTime(level);

        helper.assertTrue(menu.recipes().update(level, new RecipeTerminal.Window(Optional.of(office.clerk()), RecipeTerminal.Tab.OPEN, CONTAINER), day).isEmpty()
                && !menu.recipes().available(), "No tab without the upgrade");
        office.upgrade(helper);
        SettlerMenu upgraded = office.open(player);
        RecipeTerminal.Sync sync = upgraded.recipes().update(level, new RecipeTerminal.Window(Optional.of(office.clerk()), RecipeTerminal.Tab.OPEN, CONTAINER), day).orElseThrow();
        helper.assertTrue(sync.state().available() && sync.state().onShift(), "Shown and usable: " + sync.state());
        List<RecipeTerminal.Row> rows = sync.state().rows();
        helper.assertTrue(rows.size() == 2, "The two producing blocks: " + rows);
        helper.assertTrue(rows.contains(new RecipeTerminal.Row(office.far(), ModJobs.CRAFTSPERSON.get(), 1, true)), "The far one: " + rows);
        helper.assertTrue(rows.contains(new RecipeTerminal.Row(unloaded, ModJobs.SMITH.get(), 1, false)), "Unloaded is marked: " + rows);
        helper.assertTrue(upgraded.recipes().update(level, new RecipeTerminal.Window(Optional.of(office.clerk()), RecipeTerminal.Tab.OPEN, CONTAINER), day).isEmpty(), "Nothing changed");

        SettlementManager.remove(data, unloaded, 0L, SettlementManager.Listener.NONE);
        SettlementManager.remove(data, foreign, 0L, SettlementManager.Listener.NONE);
        office.end(helper);
    }

    /** A row opens the block's Patterns tabs only, and a pattern edit there changes that block's library. */
    private static void remoteEdit(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = Office.of(helper);
        office.upgrade(helper);
        OwnershipPlayer player = office.player(helper);
        office.open(player);

        JobBlockMenu window = choose(player, office.far()).orElseThrow();
        helper.assertTrue(window.stillValid(player), "Valid at the Clerk, far from the block");
        helper.assertTrue(window.activeTab() instanceof PatternsTab, "Opens on the Base Job's Patterns");
        helper.assertTrue(window.tabs().stream().allMatch(tab -> tab instanceof PatternsTab || tab instanceof StationTypesTab && !tab.shown()),
                "Nothing but Patterns");
        helper.assertTrue(window.tab(StorageTab.class).isEmpty() && window.tab(WorkersTab.class).isEmpty(), "No storage, no workers");
        helper.assertTrue(window.slots.stream().allMatch(slot -> slot.container == player.getInventory()), "No slot reaches the block");
        StationTypesTab feed = window.tab(StationTypesTab.class).orElseThrow();
        window.clickMenuButton(player, com.gilfort.civmod.menu.CivMenu.tabButtonId(feed.index()));
        window.setCarried(new ItemStack(Items.ANVIL));
        window.slots.getFirst().set(new ItemStack(Items.ANVIL));
        window.quickMoveStack(player, 0);
        helper.assertTrue(window.slots.getFirst().getItem().getCount() == 1, "The hidden data tab takes no item");

        JobBlockPayloads.editPattern(PatternsTabData.Edit.setOutput(window.containerId, ModJobs.CRAFTSPERSON.get(), 3, ItemKey.of(Items.TORCH)),
                player);
        helper.assertTrue(PatternsTabData.of(level, office.far(), ModJobs.CRAFTSPERSON.get()).pattern(3).isPresent(), "The far library changed");
        office.end(helper);
    }

    /**
     * No upgrade, another tab, a player away, off shift, a block that produces nothing and another settlement's block open
     * nothing; an open window closes once the shift ends or the player leaves the Clerk.
     */
    private static void refused(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = Office.of(helper);
        SettlementData data = SettlementData.get(level);
        TestSettlements.setBlock(helper, MINER, ModBlocks.MINER_BLOCK.get());
        OwnershipPlayer player = office.player(helper);
        SettlerMenu menu = office.open(player);
        helper.assertTrue(choose(player, office.far()).isEmpty(), "No upgrade");
        office.upgrade(helper);

        menu.setActiveTab(SettlerMenu.TAB_OVERVIEW);
        helper.assertTrue(choose(player, office.far()).isEmpty(), "Another tab");
        menu.setActiveTab(SettlerMenu.TAB_RECIPES);
        helper.assertTrue(choose(player, helper.absolutePos(MINER)).isEmpty(), "Produces nothing");
        Settlement other = TestSettlements.another(data);
        BlockPos foreign = helper.absolutePos(new BlockPos(3, 1, 24));
        helper.setBlock(new BlockPos(3, 1, 24), ModBlocks.CRAFTSPERSON_BLOCK.get());
        // Placing it registered it with the Clerk's settlement: move it over.
        SettlementManager.remove(data, foreign, 0L, SettlementManager.Listener.NONE);
        TestSettlements.record(data, other, foreign, ModJobs.CRAFTSPERSON.get());
        helper.assertTrue(choose(player, foreign).isEmpty(), "Another settlement");
        BlockPos unloaded = helper.absolutePos(UNLOADED);
        TestSettlements.record(data, office.settlement(), unloaded, ModJobs.SMITH.get());
        helper.assertTrue(choose(player, unloaded).isEmpty(), "Unloaded");
        SettlementManager.remove(data, unloaded, 0L, SettlementManager.Listener.NONE);
        SettlementManager.remove(data, foreign, 0L, SettlementManager.Listener.NONE);

        player.snapTo(office.far().getX(), office.far().getY(), office.far().getZ() + 20);
        helper.assertTrue(choose(player, office.far()).isEmpty(), "Away from the Clerk");

        office.open(player);
        JobBlockMenu window = choose(player, office.far()).orElseThrow();
        player.snapTo(office.far().getX(), office.far().getY(), office.far().getZ() + 20);
        helper.assertTrue(!window.stillValid(player), "Closes away from the Clerk");

        office.open(player);
        JobBlockMenu again = choose(player, office.far()).orElseThrow();
        TestAssignments.unassign(data, office.clerk());
        helper.assertTrue(!again.stillValid(player), "Closes once the Clerk is off");
        office.open(player);
        helper.assertTrue(choose(player, office.far()).isEmpty(), "Off shift");
        office.end(helper);
    }

    /** A stranger may look at the patterns, as at the block, and change nothing. */
    private static void stranger(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Office office = Office.of(helper);
        office.upgrade(helper);
        OwnershipPlayer founder = office.player(helper);
        com.gilfort.civmod.ownership.Ownership.appoint(level, office.settlement(), founder.getUUID(), founder.getName().getString());
        OwnershipPlayer stranger = office.player(helper);
        office.open(stranger);

        JobBlockMenu window = choose(stranger, office.far()).orElseThrow();
        helper.assertTrue(window.isReadOnly(), "Read only");
        JobBlockPayloads.editPattern(PatternsTabData.Edit.setOutput(window.containerId, ModJobs.CRAFTSPERSON.get(), 3, ItemKey.of(Items.TORCH)),
                stranger);
        helper.assertTrue(PatternsTabData.of(level, office.far(), ModJobs.CRAFTSPERSON.get()).pattern(3).isEmpty(), "Nothing changed");
        office.end(helper);
    }
}
