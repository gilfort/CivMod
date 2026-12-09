package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.compat.modonomicon.HandbookStack;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.item.ScrollBinding;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.registry.ModItems;
import com.klikli_dev.modonomicon.registry.DataComponentRegistry;
import com.klikli_dev.modonomicon.registry.ItemRegistry;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the two ways to get the Settler's Handbook (vault {@code Systems/Handbook.md}): its recipe and the free
 * book for a player's first crafted JobBlock.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class HandbookItemGameTests {

    private HandbookItemGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "handbook_recipe", HandbookItemGameTests::recipe);
            register(helper, "handbook_first_job_block", HandbookItemGameTests::firstJobBlock);
            register(helper, "handbook_once_per_player", HandbookItemGameTests::oncePerPlayer);
            register(helper, "handbook_switched_off", HandbookItemGameTests::switchedOff);
            register(helper, "handbook_full_inventory", HandbookItemGameTests::fullInventory);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** A book and the Scroll of Assignment make the handbook; the scroll stays in the grid with its binding. */
    private static void recipe(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ItemStack scroll = new ItemStack(ModItems.SCROLL_OF_ASSIGNMENT.get());
        ScrollBinding binding = new ScrollBinding(Optional.of(BlockPos.ZERO), Optional.empty(), "Miner");
        scroll.set(ModDataComponents.SCROLL_BINDING.get(), binding);
        CraftingInput input = CraftingInput.of(2, 1, List.of(new ItemStack(Items.BOOK), scroll));

        var recipe = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, input, level);
        helper.assertTrue(recipe.isPresent(), "A recipe takes a book and the Scroll of Assignment");
        ItemStack result = recipe.orElseThrow().value().assemble(input);
        helper.assertTrue(isHandbook(result), "It makes the handbook: " + result);
        ItemStack left = recipe.orElseThrow().value().getRemainingItems(input).get(1);
        helper.assertTrue(left.is(ModItems.SCROLL_OF_ASSIGNMENT.get()) && left.getCount() == 1, "The scroll is returned: " + left);
        helper.assertValueEqual(left.get(ModDataComponents.SCROLL_BINDING.get()), binding, "the returned scroll's binding");
        helper.succeed();
    }

    /**
     * The first JobBlock a player crafts brings one handbook and no chat message; other crafting and later JobBlocks bring
     * none.
     */
    private static void firstJobBlock(GameTestHelper helper) {
        List<Component> chat = new ArrayList<>();
        ServerPlayer player = TestPlayers.add(helper, helper.absoluteVec(new Vec3(1, 2, 1)), chat::add);
        try {
            craft(helper, player, ContainerInput.PICKUP, new ItemStack(Items.OAK_LOG));
            helper.assertValueEqual(handbooks(player), 0, "handbooks after crafting planks");

            craftLumberjackBlock(helper, player, ContainerInput.PICKUP);
            helper.assertValueEqual(handbooks(player), 1, "handbooks after the first JobBlock");
            craftLumberjackBlock(helper, player, ContainerInput.QUICK_MOVE);
            helper.assertValueEqual(handbooks(player), 1, "handbooks after the second JobBlock");
            helper.assertTrue(chat.isEmpty(), "No chat message: " + chat);
        } finally {
            TestPlayers.remove(player);
        }
        helper.succeed();
    }

    /** "Once per player" is saved with the player: it holds after rejoining and after a death. */
    private static void oncePerPlayer(GameTestHelper helper) {
        ServerPlayer player = TestPlayers.add(helper, helper.absoluteVec(new Vec3(1, 2, 1)));
        ServerPlayer rejoined = TestPlayers.add(helper, helper.absoluteVec(new Vec3(1, 2, 1)));
        ServerPlayer respawned = TestPlayers.add(helper, helper.absoluteVec(new Vec3(1, 2, 1)));
        try {
            craftLumberjackBlock(helper, player, ContainerInput.PICKUP);

            rejoined.load(saved(helper, player));
            rejoined.getInventory().clearContent();
            craftLumberjackBlock(helper, rejoined, ContainerInput.PICKUP);
            helper.assertValueEqual(handbooks(rejoined), 0, "handbooks for a player who rejoined");

            respawned.restoreFrom(player, false);
            respawned.getInventory().clearContent();
            craftLumberjackBlock(helper, respawned, ContainerInput.PICKUP);
            helper.assertValueEqual(handbooks(respawned), 0, "handbooks for a player who died");
        } finally {
            TestPlayers.remove(player);
            TestPlayers.remove(rejoined);
            TestPlayers.remove(respawned);
        }
        helper.succeed();
    }

    /**
     * With {@code freeHandbook} off no book comes, and the player is not counted as served: switched back on, the next
     * JobBlock brings it.
     */
    private static void switchedOff(GameTestHelper helper) {
        ServerPlayer player = TestPlayers.add(helper, helper.absoluteVec(new Vec3(1, 2, 1)));
        boolean before = CivModConfig.FREE_HANDBOOK.get();
        try {
            CivModConfig.FREE_HANDBOOK.set(false);
            craftLumberjackBlock(helper, player, ContainerInput.PICKUP);
            helper.assertValueEqual(handbooks(player), 0, "handbooks with the free book off");

            CivModConfig.FREE_HANDBOOK.set(true);
            craftLumberjackBlock(helper, player, ContainerInput.PICKUP);
            helper.assertValueEqual(handbooks(player), 1, "handbooks with the free book on again");
        } finally {
            CivModConfig.FREE_HANDBOOK.set(before);
            TestPlayers.remove(player);
        }
        helper.succeed();
    }

    /**
     * With no free slot the book lies at the player's feet, without a chat message. A creative player has to find it there
     * too: the vanilla "add to inventory" would make it vanish.
     */
    private static void fullInventory(GameTestHelper helper) {
        List<Component> chat = new ArrayList<>();
        ServerPlayer survival = TestPlayers.add(helper, helper.absoluteVec(new Vec3(1, 2, 1)), chat::add);
        ServerPlayer creative = TestPlayers.add(helper, helper.absoluteVec(new Vec3(6, 2, 6)), chat::add);
        creative.setGameMode(GameType.CREATIVE);
        try {
            for (ServerPlayer player : List.of(survival, creative)) {
                Inventory inventory = player.getInventory();
                for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
                    inventory.setItem(slot, new ItemStack(Items.DIRT, 64));
                }
                craftLumberjackBlock(helper, player, ContainerInput.PICKUP);

                helper.assertValueEqual(handbooks(player), 0, "handbooks in the full inventory");
                List<ItemEntity> dropped = helper.getLevel().getEntitiesOfClass(ItemEntity.class,
                        player.getBoundingBox(), entity -> isHandbook(entity.getItem()));
                helper.assertValueEqual(dropped.size(), 1, "handbooks at the player's feet");
                dropped.forEach(ItemEntity::discard);
            }
            helper.assertTrue(chat.isEmpty(), "No chat message: " + chat);
        } finally {
            TestPlayers.remove(survival);
            TestPlayers.remove(creative);
        }
        helper.succeed();
    }

    /** The player's data as the server writes it to the player file. */
    private static ValueInput saved(GameTestHelper helper, ServerPlayer player) {
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, helper.getLevel().registryAccess());
        player.saveWithoutId(output);
        return TagValueInput.create(ProblemReporter.DISCARDING, helper.getLevel().registryAccess(), output.buildResult());
    }

    private static void craftLumberjackBlock(GameTestHelper helper, ServerPlayer player, ContainerInput click) {
        ItemStack planks = new ItemStack(Items.OAK_PLANKS);
        craft(helper, player, click, planks, new ItemStack(Items.STONE_AXE), planks,
                planks, new ItemStack(Items.BARREL), planks);
    }

    /**
     * Crafts at a crafting table as a player does: lays the grid, row by row from the top left, and takes the result with a
     * click or a shift click.
     */
    private static void craft(GameTestHelper helper, ServerPlayer player, ContainerInput click, ItemStack... grid) {
        CraftingMenu menu = new CraftingMenu(1, player.getInventory(),
                ContainerLevelAccess.create(helper.getLevel(), player.blockPosition()));
        player.containerMenu = menu;
        for (int slot = 0; slot < grid.length; slot++) {
            menu.getInputGridSlots().get(slot).set(grid[slot].copy());
        }
        helper.assertTrue(menu.getResultSlot().hasItem(), "The grid makes something: " + List.of(grid));
        menu.clicked(menu.getResultSlot().index, 0, click, player);
        menu.setCarried(ItemStack.EMPTY);
        player.containerMenu = player.inventoryMenu;
    }

    private static int handbooks(ServerPlayer player) {
        return player.getInventory().countItem(ItemRegistry.MODONOMICON.get());
    }

    /** Modonomicon's book item, set to the handbook. */
    private static boolean isHandbook(ItemStack stack) {
        return stack.is(ItemRegistry.MODONOMICON.get())
                && CivMod.id(HandbookStack.BOOK_ID).equals(stack.get(DataComponentRegistry.BOOK_ID.get()));
    }
}
