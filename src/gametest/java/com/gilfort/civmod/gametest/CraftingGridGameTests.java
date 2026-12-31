package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.ClerkUpgrade;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.menu.CraftingFill;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestAssignments;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.util.ProblemReporter;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the crafting grid of the Clerk's storage terminal (#551): crafting, refilling from the storage, the grid kept
 * by the block, refusals and the recipe viewers' "+" button.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class CraftingGridGameTests {

    private static final BlockPos CLERK = new BlockPos(1, 1, 1);
    private static final BlockPos CHEST = new BlockPos(4, 1, 1);
    private static final int GRID = SettlerMenu.CRAFT_GRID_START;
    private static final int RESULT = SettlerMenu.CRAFT_RESULT_SLOT;
    /** Day time after the Clerk's shift. */
    private static final long EVENING = 13000L;

    private CraftingGridGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "crafting_grid_craft_refills", CraftingGridGameTests::craftRefills);
            register(helper, "crafting_grid_shift_click", CraftingGridGameTests::shiftClick);
            register(helper, "crafting_grid_drop_key", CraftingGridGameTests::dropKey);
            register(helper, "crafting_grid_containers", CraftingGridGameTests::containers);
            register(helper, "crafting_grid_shared", CraftingGridGameTests::shared);
            register(helper, "crafting_grid_saved", CraftingGridGameTests::saved);
            register(helper, "crafting_grid_drops", CraftingGridGameTests::drops);
            register(helper, "crafting_grid_refused", CraftingGridGameTests::refused);
            register(helper, "crafting_grid_no_upgrade", CraftingGridGameTests::noUpgrade);
            register(helper, "crafting_grid_fill", CraftingGridGameTests::fill);
            register(helper, "crafting_grid_fill_max", CraftingGridGameTests::fillMax);
            register(helper, "crafting_grid_fill_shaped", CraftingGridGameTests::fillShaped);
            register(helper, "crafting_grid_fill_distinct", CraftingGridGameTests::fillDistinct);
            register(helper, "crafting_grid_fill_nothing", CraftingGridGameTests::fillNothing);
            register(helper, "crafting_grid_fill_early", CraftingGridGameTests::fillEarly);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** Settler Clara as the working Clerk with the upgrade, and her window on the Storage tab. */
    private record Counter(BlockPos clerk, Settlement settlement, Settler clara, SettlerMenu menu) {
    }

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
        CraftingUpgradeGameTests.click(helper, player, CLERK, new ItemStack(ModItems.CRAFTING_UPGRADE.get()));
        helper.assertTrue(helper.getBlockEntity(CLERK, JobBlockEntity.class).hasUpgrade(ClerkUpgrade.CRAFTING), "Upgraded");
        return new Counter(clerk, settlement, clara, open(helper, player, clara, clerk));
    }

    private static SettlerMenu open(GameTestHelper helper, Player player, Settler clara, BlockPos clerk) {
        ServerLevel level = helper.getLevel();
        SettlerMenu menu = new SettlerMenu(1, player.getInventory(), clara, SettlerInfo.of(clara));
        menu.terminal().update(level, player.getUUID(), Optional.of(clerk), true, menu.containerId, DayClock.dayTime(level));
        return menu;
    }

    private static void close(GameTestHelper helper, Counter counter, Player player) {
        counter.menu().removed(player);
        TestAssignments.unassign(SettlementData.get(helper.getLevel()), counter.clerk());
        counter.clara().discard();
    }

    private static Container chest(GameTestHelper helper) {
        return (Container) helper.getLevel().getBlockEntity(helper.absolutePos(CHEST));
    }

    private static long stored(GameTestHelper helper, Item item) {
        return ClerkStorage.stock(helper.getLevel(), helper.absolutePos(CLERK), true).count(ItemKey.of(item));
    }

    /** Puts the stack on the cursor and left clicks the grid slot (0..8). */
    private static void place(Counter counter, Player player, int slot, ItemStack stack) {
        counter.menu().setCarried(stack);
        click(counter, player, GRID + slot, ContainerInput.PICKUP, 0);
    }

    private static void click(Counter counter, Player player, int index, ContainerInput input, int button) {
        counter.menu().clicked(index, button, input, player);
    }

    private static ItemStack at(Counter counter, int index) {
        return counter.menu().getSlot(index).getItem();
    }

    /** Sticks: a plank above a plank (grid slots 0 and 3). */
    private static void placeSticks(Counter counter, Player player, int planksPerSlot) {
        place(counter, player, 0, new ItemStack(Items.OAK_PLANKS, planksPerSlot));
        place(counter, player, 3, new ItemStack(Items.OAK_PLANKS, planksPerSlot));
    }

    /** A craft takes one of each ingredient and the storage fills the slots up again, as long as it has the item. */
    private static void craftRefills(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Counter counter = counter(helper, player);
        chest(helper).setItem(0, new ItemStack(Items.OAK_PLANKS, 3));
        placeSticks(counter, player, 1);
        helper.assertTrue(at(counter, RESULT).is(Items.STICK) && at(counter, RESULT).getCount() == 4, "The result: " + at(counter, RESULT));

        click(counter, player, RESULT, ContainerInput.PICKUP, 0);
        helper.assertTrue(counter.menu().getCarried().is(Items.STICK) && counter.menu().getCarried().getCount() == 4, "Four sticks on the cursor");
        helper.assertTrue(at(counter, GRID).getCount() == 1 && at(counter, GRID + 3).getCount() == 1, "Both slots refilled");
        helper.assertTrue(stored(helper, Items.OAK_PLANKS) == 1, "Two planks left the storage: " + stored(helper, Items.OAK_PLANKS));

        click(counter, player, RESULT, ContainerInput.PICKUP, 0);
        helper.assertTrue(counter.menu().getCarried().getCount() == 8, "Eight sticks");
        helper.assertTrue(at(counter, GRID).getCount() == 1 && at(counter, GRID + 3).isEmpty(), "The storage had one plank only");
        helper.assertTrue(stored(helper, Items.OAK_PLANKS) == 0 && at(counter, RESULT).is(Items.OAK_BUTTON), "The one plank left crafts a button");
        close(helper, counter, player);
        helper.succeed();
    }

    /** Shift-click crafts one stack of the result into the inventory and stops. */
    private static void shiftClick(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Counter counter = counter(helper, player);
        chest(helper).setItem(0, new ItemStack(Items.OAK_PLANKS, 64));
        placeSticks(counter, player, 1);

        click(counter, player, RESULT, ContainerInput.QUICK_MOVE, 0);
        int sticks = player.getInventory().countItem(Items.STICK);
        helper.assertTrue(sticks == 64, "One stack of sticks: " + sticks);
        helper.assertTrue(stored(helper, Items.OAK_PLANKS) == 32, "16 crafts refilled 32 planks: " + stored(helper, Items.OAK_PLANKS));
        helper.assertTrue(at(counter, GRID).getCount() == 1 && at(counter, GRID + 3).getCount() == 1, "The grid is still set");

        click(counter, player, GRID, ContainerInput.QUICK_MOVE, 0);
        helper.assertTrue(at(counter, GRID).isEmpty() && player.getInventory().countItem(Items.OAK_PLANKS) == 1, "A grid slot goes to the inventory");
        helper.assertTrue(stored(helper, Items.OAK_PLANKS) == 32, "not into the storage");
        close(helper, counter, player);
        helper.succeed();
    }

    /** Ctrl + Q on the result drops one craft, not the whole storage. */
    private static void dropKey(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Counter counter = counter(helper, player);
        chest(helper).setItem(0, new ItemStack(Items.OAK_PLANKS, 64));
        placeSticks(counter, player, 1);

        click(counter, player, RESULT, ContainerInput.THROW, 1);
        helper.assertTrue(stored(helper, Items.OAK_PLANKS) == 62, "One craft: " + stored(helper, Items.OAK_PLANKS));
        close(helper, counter, player);
        helper.succeed();
    }

    /** Cake: the milk buckets are refilled and the empty buckets go to the storage; without more milk the bucket stays. */
    private static void containers(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Counter counter = counter(helper, player);
        chest(helper).setItem(0, new ItemStack(Items.MILK_BUCKET));
        chest(helper).setItem(1, new ItemStack(Items.MILK_BUCKET));
        chest(helper).setItem(2, new ItemStack(Items.MILK_BUCKET));
        for (int slot = 0; slot < 3; slot++) {
            place(counter, player, slot, new ItemStack(Items.MILK_BUCKET));
            place(counter, player, 6 + slot, new ItemStack(Items.WHEAT, 2));
        }
        place(counter, player, 3, new ItemStack(Items.SUGAR, 2));
        place(counter, player, 4, new ItemStack(Items.EGG, 2));
        place(counter, player, 5, new ItemStack(Items.SUGAR, 2));

        click(counter, player, RESULT, ContainerInput.PICKUP, 0);
        helper.assertTrue(counter.menu().getCarried().is(Items.CAKE), "A cake: " + counter.menu().getCarried());
        helper.assertTrue(at(counter, GRID).is(Items.MILK_BUCKET) && at(counter, GRID + 2).is(Items.MILK_BUCKET), "Milk again");
        helper.assertTrue(stored(helper, Items.BUCKET) == 3 && stored(helper, Items.MILK_BUCKET) == 0, "Empty buckets stored: " + stored(helper, Items.BUCKET));

        counter.menu().setCarried(ItemStack.EMPTY);
        click(counter, player, RESULT, ContainerInput.PICKUP, 0);
        helper.assertTrue(at(counter, GRID).is(Items.BUCKET), "No milk left: the empty bucket stays: " + at(counter, GRID));
        close(helper, counter, player);
        helper.succeed();
    }

    /** A second player with access sees and uses the same grid. */
    private static void shared(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Counter counter = counter(helper, player);
        placeSticks(counter, player, 1);
        Player second = helper.makeMockPlayer(GameType.SURVIVAL);
        second.snapTo(player.getX(), player.getY(), player.getZ());
        Counter other = new Counter(counter.clerk(), counter.settlement(), counter.clara(), open(helper, second, counter.clara(), counter.clerk()));

        helper.assertTrue(at(other, RESULT).is(Items.STICK), "The second window shows the result");
        click(other, second, RESULT, ContainerInput.PICKUP, 0);
        helper.assertTrue(at(counter, GRID).isEmpty() && at(counter, RESULT).isEmpty(), "Used up for the first one too");
        other.menu().removed(second);
        close(helper, counter, player);
        helper.succeed();
    }

    /** What lies in the grid is saved with the block, stays after the window closes and is no stock. */
    private static void saved(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Counter counter = counter(helper, player);
        place(counter, player, 4, new ItemStack(Items.OAK_PLANKS, 5));
        counter.menu().removed(player);

        JobBlockEntity block = helper.getBlockEntity(CLERK, JobBlockEntity.class);
        helper.assertTrue(stored(helper, Items.OAK_PLANKS) == 0, "The grid is no stock");
        helper.assertTrue(player.getInventory().countItem(Items.OAK_PLANKS) == 0, "Closing gives nothing back");
        var tag = block.saveWithoutMetadata(level.registryAccess());
        block.craftingGrid().setItem(4, ItemStack.EMPTY);
        block.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));

        ItemStack loaded = block.craftingGrid().getItem(4);
        helper.assertTrue(loaded.is(Items.OAK_PLANKS) && loaded.getCount() == 5, "Loaded: " + loaded);
        close(helper, counter, player);
        helper.succeed();
    }

    /** Breaking the Clerk JobBlock drops the grid. */
    private static void drops(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Counter counter = counter(helper, player);
        place(counter, player, 0, new ItemStack(Items.EMERALD, 7));
        close(helper, counter, player);

        level.destroyBlock(counter.clerk(), false);
        List<ItemEntity> dropped = level.getEntitiesOfClass(ItemEntity.class, new AABB(counter.clerk()).inflate(3.0),
                entity -> entity.getItem().is(Items.EMERALD));
        helper.assertTrue(dropped.stream().mapToInt(entity -> entity.getItem().getCount()).sum() == 7, "Seven emeralds: " + dropped);
        dropped.forEach(ItemEntity::discard);
        helper.succeed();
    }

    /** After the shift the grid takes no click; what lies in it stays. */
    private static void refused(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Counter counter = counter(helper, player);
        placeSticks(counter, player, 1);
        long morning = level.getDefaultClockTime();

        ServiceGameTests.setDayTime(level, EVENING);
        helper.assertTrue(at(counter, RESULT).isEmpty(), "No result off shift");
        counter.menu().setCarried(ItemStack.EMPTY);
        click(counter, player, GRID, ContainerInput.PICKUP, 0);
        click(counter, player, GRID, ContainerInput.QUICK_MOVE, 0);
        click(counter, player, RESULT, ContainerInput.PICKUP, 0);
        click(counter, player, RESULT, ContainerInput.QUICK_MOVE, 0);
        helper.assertTrue(counter.menu().getCarried().isEmpty() && at(counter, GRID).getCount() == 1, "Nothing taken off shift");
        place(counter, player, 1, new ItemStack(Items.STICK));
        helper.assertTrue(at(counter, GRID + 1).isEmpty(), "Nothing put in off shift");
        helper.assertFalse(counter.menu().fillCraftingGrid(player, List.of(List.of(new ItemStack(Items.STICK))), CraftingFill.Amount.ONE_EACH), "No filling off shift");
        ServiceGameTests.setDayTime(level, morning);

        close(helper, counter, player);
        helper.succeed();
    }

    /** Without the upgrade the window has no grid: nothing is put in or filled. */
    private static void noUpgrade(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ClerkGameTests.clerkWithStorage(helper);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        Settler clara = ClerkGameTests.settler(helper, new BlockPos(2, 1, 4), data, settlement);
        helper.assertTrue(TestAssignments.assign(data, clerk, clara.getUUID(), "Clara", settlement.id(), List.of(), ModJobs.CLERK.get())
                == JobAssignments.AssignResult.OK, "Clerk assigned");
        clara.addJob(new SettlerJob(ModJobs.CLERK.get(), clerk));
        player.snapTo(clara.getX(), clara.getY(), clara.getZ());
        Counter counter = new Counter(clerk, settlement, clara, open(helper, player, clara, clerk));

        helper.assertFalse(counter.menu().getSlot(GRID).isActive() || counter.menu().getSlot(RESULT).isActive(), "No grid");
        place(counter, player, 0, new ItemStack(Items.STICK));
        helper.assertTrue(at(counter, GRID).isEmpty() && counter.menu().getCarried().getCount() == 1, "Nothing put in");
        helper.assertFalse(counter.menu().fillCraftingGrid(player, sticks(), CraftingFill.Amount.ONE_EACH), "Nothing filled");
        close(helper, counter, player);
        helper.succeed();
    }

    /** The "+" button: the old grid goes back to the storage, then each slot is served from the storage before the inventory. */
    private static void fill(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Counter counter = counter(helper, player);
        chest(helper).setItem(0, new ItemStack(Items.OAK_PLANKS));
        player.getInventory().add(new ItemStack(Items.OAK_PLANKS, 5));
        place(counter, player, 8, new ItemStack(Items.EMERALD, 2));

        helper.assertTrue(counter.menu().fillCraftingGrid(player, sticks(), CraftingFill.Amount.ONE_EACH), "Filled");
        helper.assertTrue(stored(helper, Items.EMERALD) == 2 && at(counter, GRID + 8).isEmpty(), "The old content went to the storage");
        helper.assertTrue(at(counter, GRID).getCount() == 1 && at(counter, GRID + 3).getCount() == 1, "One plank each");
        helper.assertTrue(stored(helper, Items.OAK_PLANKS) == 0, "The storage gave its plank first");
        helper.assertTrue(player.getInventory().countItem(Items.OAK_PLANKS) == 4, "and the inventory the other one");
        helper.assertTrue(at(counter, RESULT).is(Items.STICK), "Sticks can be taken");
        close(helper, counter, player);
        helper.succeed();
    }

    /** A recipe of different items (Animal Feed) gets one each, although one of them is stocked far more. */
    private static void fillDistinct(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Counter counter = counter(helper, player);
        chest(helper).setItem(0, new ItemStack(Items.WHEAT, 5));
        chest(helper).setItem(1, new ItemStack(Items.CARROT, 2));
        player.getInventory().add(new ItemStack(Items.POTATO, 3));

        helper.assertTrue(counter.menu().fillCraftingGrid(player, feed(), CraftingFill.Amount.ONE_EACH), "Filled");
        helper.assertTrue(at(counter, GRID).is(Items.WHEAT) && at(counter, GRID + 1).is(Items.CARROT) && at(counter, GRID + 2).is(Items.POTATO),
                "Three different: " + at(counter, GRID) + " " + at(counter, GRID + 1) + " " + at(counter, GRID + 2));
        helper.assertTrue(at(counter, RESULT).is(ModItems.ANIMAL_FEED.get()), "Animal Feed can be taken");

        helper.assertTrue(counter.menu().fillCraftingGrid(player, feed(), CraftingFill.Amount.AS_MANY_AS_POSSIBLE), "Filled");
        // Two carrots: the last round stops there, and no slot takes another item twice.
        helper.assertTrue(at(counter, GRID).is(Items.WHEAT) && at(counter, GRID + 1).is(Items.CARROT) && at(counter, GRID + 2).is(Items.POTATO)
                && at(counter, GRID + 1).getCount() == 2, "Still three different: " + at(counter, GRID) + " " + at(counter, GRID + 1) + " "
                + at(counter, GRID + 2));
        close(helper, counter, player);
        helper.succeed();
    }

    /** The choices a recipe viewer sends for Animal Feed: the whole ingredient tag in three slots. */
    private static List<List<ItemStack>> feed() {
        List<ItemStack> tag = new ArrayList<>();
        BuiltInRegistries.ITEM.getTagOrEmpty(TagKey.create(Registries.ITEM, CivMod.id("animal_feed_ingredients")))
                .forEach(item -> tag.add(new ItemStack(item)));
        return List.of(tag, tag, tag);
    }

    /** Shift on "+": the stacks are filled evenly as far as storage and inventory reach. */
    private static void fillMax(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Counter counter = counter(helper, player);
        chest(helper).setItem(0, new ItemStack(Items.OAK_PLANKS, 6));
        player.getInventory().add(new ItemStack(Items.OAK_PLANKS, 4));

        helper.assertTrue(counter.menu().fillCraftingGrid(player, sticks(), CraftingFill.Amount.AS_MANY_AS_POSSIBLE), "Filled");
        helper.assertTrue(at(counter, GRID).getCount() == 5 && at(counter, GRID + 3).getCount() == 5,
                "Ten planks, five each: " + at(counter, GRID) + " " + at(counter, GRID + 3));
        helper.assertTrue(stored(helper, Items.OAK_PLANKS) == 0 && player.getInventory().countItem(Items.OAK_PLANKS) == 0, "All used");
        close(helper, counter, player);
        helper.succeed();
    }

    /** A "+" that asks for nothing, as far as it reaches, ends: the server thread must not spin. */
    private static void fillNothing(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Counter counter = counter(helper, player);

        counter.menu().fillCraftingGrid(player, List.of(), CraftingFill.Amount.AS_MANY_AS_POSSIBLE);
        counter.menu().fillCraftingGrid(player, Collections.nCopies(9, List.of()), CraftingFill.Amount.AS_MANY_AS_POSSIBLE);

        helper.assertTrue(at(counter, GRID).isEmpty(), "Nothing filled");
        close(helper, counter, player);
        helper.succeed();
    }

    /** A "+" that arrives before the window's first tick is refused: the storage is not open yet. */
    private static void fillEarly(GameTestHelper helper) {
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        Counter counter = counter(helper, player);
        SettlerMenu early = new SettlerMenu(2, player.getInventory(), counter.clara(), SettlerInfo.of(counter.clara()));

        helper.assertFalse(early.fillCraftingGrid(player, sticks(), CraftingFill.Amount.ONE_EACH), "Refused before the storage is open");

        early.removed(player);
        close(helper, counter, player);
        helper.succeed();
    }

    /** REI sends a shaped recipe in its own width: the server puts the rows back into the 3 x 3 grid. */
    private static void fillShaped(GameTestHelper helper) {
        List<ItemStack> planks = List.of(new ItemStack(Items.OAK_PLANKS));
        CraftingFill sent = new CraftingFill(1, List.of(planks, planks), false,
                Optional.of(ResourceKey.create(Registries.RECIPE, Identifier.withDefaultNamespace("stick"))));

        List<List<ItemStack>> grid = sent.gridSlots(helper.getLevel());

        helper.assertTrue(grid.size() == 9 && !grid.get(0).isEmpty() && !grid.get(3).isEmpty() && grid.get(1).isEmpty(), "Slots 0 and 3: " + grid);
        helper.succeed();
    }

    /** The choices a recipe viewer sends for sticks: any plank in grid slots 0 and 3. */
    private static List<List<ItemStack>> sticks() {
        List<ItemStack> planks = List.of(new ItemStack(Items.BIRCH_PLANKS), new ItemStack(Items.OAK_PLANKS));
        List<List<ItemStack>> slots = new ArrayList<>();
        for (int slot = 0; slot < 9; slot++) {
            slots.add(slot == 0 || slot == 3 ? planks : List.of());
        }
        return slots;
    }
}
