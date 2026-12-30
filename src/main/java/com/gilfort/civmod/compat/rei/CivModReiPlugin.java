package com.gilfort.civmod.compat.rei;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import com.gilfort.civmod.block.CraftingGrid;
import com.gilfort.civmod.client.ClientInnateRecipes;
import com.gilfort.civmod.client.ClientJobDrops;
import com.gilfort.civmod.client.gui.GhostSlotScreen;
import com.gilfort.civmod.client.gui.JobBlockScreen;
import com.gilfort.civmod.client.gui.SettlerScreen;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Pattern;
import com.gilfort.civmod.menu.CraftingFill;
import com.gilfort.civmod.menu.JobBlockMenu;
import com.gilfort.civmod.menu.PatternsTab;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.settlement.Patterns;

import me.shedaniel.rei.api.client.gui.drag.DraggableStack;
import me.shedaniel.rei.api.client.gui.drag.DraggableStackVisitor;
import me.shedaniel.rei.api.client.gui.drag.DraggedAcceptorResult;
import me.shedaniel.rei.api.client.gui.drag.DraggingContext;
import me.shedaniel.rei.api.client.plugins.REIClientPlugin;
import me.shedaniel.rei.api.client.registry.category.CategoryRegistry;
import me.shedaniel.rei.api.client.registry.display.DisplayRegistry;
import me.shedaniel.rei.api.client.registry.screen.ScreenRegistry;
import me.shedaniel.rei.api.client.registry.transfer.TransferHandler;
import me.shedaniel.rei.api.client.registry.transfer.TransferHandlerRegistry;
import me.shedaniel.rei.api.common.category.CategoryIdentifier;
import me.shedaniel.rei.api.common.entry.EntryIngredient;
import me.shedaniel.rei.api.common.util.EntryStacks;
import me.shedaniel.math.Rectangle;
import me.shedaniel.rei.forge.REIPluginClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.phys.shapes.Shapes;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/**
 * REI soft compat: items dragged from REI onto the Clerk's rule slots become the rule's item, onto the Producing
 * JobBlocks' pattern slots a pattern's output or input, onto a Delivery Slip's filter slots a filter item, onto the
 * order slot of the storage terminal (Storage tab of a Clerk's settler window) the item to order. The transfer button
 * fills a pattern from a recipe of every recipe type a registered Producing Job follows
 * ({@link Patterns#allRecipeTypes()}). REI finds this class by its annotation; without REI it is never loaded.
 * <p>
 * REI displays name their category and recipe id, not the recipe type: a category counts as a recipe type's if its id
 * is the type's id, {@code <namespace>:plugins/<path>} (REI's vanilla convention) or one of REI's vanilla names that
 * differ ({@code plugins/stone_cutting}, {@code plugins/campfire}).
 * <p>
 * The innate recipes ({@code civmod:job_crafting}) get the display-only "Job Recipes" category
 * ({@link InnateRecipeCategory}) with the Jobs that know them as workstations; the NPC drop pool entries the
 * display-only "Settler Gathering" category ({@link GatheringCategory}) with their Jobs as workstations.
 */
@REIPluginClient
public final class CivModReiPlugin implements REIClientPlugin {

    /** REI's vanilla categories whose path differs from the recipe type's. */
    private static final Map<RecipeType<?>, String> VANILLA_PATHS = Map.of(
            RecipeType.STONECUTTING, "plugins/stone_cutting",
            RecipeType.CAMPFIRE_COOKING, "plugins/campfire");

    @Override
    public void registerCategories(CategoryRegistry registry) {
        registry.add(new InnateRecipeCategory());
        ClientInnateRecipes.allJobs().forEach(job -> registry.addWorkstations(InnateRecipeDisplay.CATEGORY, EntryStacks.of(job.icon())));
        registry.add(new GatheringCategory());
        ClientJobDrops.allJobs().forEach(job -> registry.addWorkstations(GatheringDisplay.CATEGORY, EntryStacks.of(job.icon())));
    }

    @Override
    public void registerDisplays(DisplayRegistry registry) {
        ClientInnateRecipes.recipes().forEach(holder -> registry.add(new InnateRecipeDisplay(holder)));
        ClientJobDrops.drops().forEach(drop -> registry.add(new GatheringDisplay(drop)));
    }

    @Override
    public void registerScreens(ScreenRegistry registry) {
        registry.registerDraggableStackVisitor(new GhostSlots());
        // Keeps REI's overlay off the strip with the Storage tab's sort and order buttons.
        registry.exclusionZones().register(SettlerScreen.class,
                screen -> screen.buttonStrip().map(area -> new Rectangle(area.getX(), area.getY(), area.getWidth(), area.getHeight())).stream().toList());
    }

    @Override
    public void registerTransferHandlers(TransferHandlerRegistry registry) {
        Map<CategoryIdentifier<?>, RecipeType<?>> categories = new HashMap<>();
        for (RecipeType<?> type : Patterns.allRecipeTypes()) {
            Identifier id = BuiltInRegistries.RECIPE_TYPE.getKey(type);
            if (id == null) {
                continue;
            }
            categories.putIfAbsent(CategoryIdentifier.of(id), type);
            categories.putIfAbsent(CategoryIdentifier.of(id.getNamespace(), "plugins/" + id.getPath()), type);
            Optional.ofNullable(VANILLA_PATHS.get(type)).ifPresent(path -> categories.putIfAbsent(CategoryIdentifier.of(id.getNamespace(), path), type));
        }
        registry.register(new PatternTransfer(Map.copyOf(categories)));
        registry.register(new CraftingGridTransfer());
    }

    /** The ghost slots of every {@link GhostSlotScreen} as drop targets. */
    private static final class GhostSlots implements DraggableStackVisitor<Screen> {

        @Override
        public <R extends Screen> boolean isHandingScreen(R screen) {
            return screen instanceof GhostSlotScreen;
        }

        @Override
        public DraggedAcceptorResult acceptDraggedStack(DraggingContext<Screen> context, DraggableStack stack) {
            if (!(context.getScreen() instanceof GhostSlotScreen screen) || !(stack.getStack().getValue() instanceof ItemStack item)) {
                return DraggedAcceptorResult.PASS;
            }
            Minecraft minecraft = Minecraft.getInstance();
            double x = minecraft.mouseHandler.getScaledXPos(minecraft.getWindow());
            double y = minecraft.mouseHandler.getScaledYPos(minecraft.getWindow());
            int target = screen.ghostTargetAt(x, y);
            return target >= 0 && screen.acceptGhost(target, item) ? DraggedAcceptorResult.CONSUMED : DraggedAcceptorResult.PASS;
        }

        @Override
        public Stream<BoundsProvider> getDraggableAcceptingBounds(DraggingContext<Screen> context, DraggableStack stack) {
            if (!(context.getScreen() instanceof GhostSlotScreen screen)) {
                return Stream.empty();
            }
            return screen.ghostTargets().values().stream().map(area -> BoundsProvider.ofShape(
                    Shapes.box(area.getX(), area.getY(), 0, area.getX() + area.getWidth(), area.getY() + area.getHeight(), 1)));
        }
    }

    /**
     * The transfer button of a crafting recipe fills the crafting grid of the Storage tab from the storage and the inventory;
     * failed outside the Clerk's shift.
     */
    private static final class CraftingGridTransfer implements TransferHandler {

        /** REI's category of crafting recipes. */
        private static final CategoryIdentifier<?> CRAFTING = CategoryIdentifier.of("minecraft", "plugins/crafting");

        @Override
        public Result handle(Context context) {
            if (!CRAFTING.equals(context.getDisplay().getCategoryIdentifier()) || !(context.getMenu() instanceof SettlerMenu menu)
                    || !menu.offersCraftingFill()) {
                return Result.createNotApplicable();
            }
            if (!menu.terminal().onShift()) {
                return Result.createFailed(Component.translatable("civmod.gui.storage.closed"));
            }
            if (context.isActuallyCrafting()) {
                List<List<ItemStack>> choices = context.getDisplay().getInputEntries().stream().limit(CraftingGrid.SIZE)
                        .map(input -> input.stream().map(entry -> entry.getValue()).filter(ItemStack.class::isInstance).map(ItemStack.class::cast)
                                .limit(CraftingFill.MAX_CHOICES).toList())
                        .toList();
                ClientPacketDistributor.sendToServer(new CraftingFill(menu.containerId, choices, context.isStackedCrafting(),
                        context.getDisplay().getDisplayLocation().map(id -> ResourceKey.create(Registries.RECIPE, id))));
            }
            return Result.createSuccessful();
        }
    }

    /**
     * The transfer button of a recipe of a Producing recipe type fills a pattern of the open Producing JobBlock menu;
     * failed with "Not a recipe this Job follows" when its working Job does not follow the type.
     */
    private static final class PatternTransfer implements TransferHandler {

        /** The REI categories of the Producing recipe types. */
        private final Map<CategoryIdentifier<?>, RecipeType<?>> categories;

        PatternTransfer(Map<CategoryIdentifier<?>, RecipeType<?>> categories) {
            this.categories = categories;
        }

        @Override
        public Result handle(Context context) {
            RecipeType<?> type = categories.get(context.getDisplay().getCategoryIdentifier());
            if (type == null || !(context.getMenu() instanceof JobBlockMenu menu) || menu.tab(PatternsTab.class).isEmpty()
                    || !(context.getContainerScreen() instanceof JobBlockScreen screen)) {
                return Result.createNotApplicable();
            }
            List<ItemKey> grid = new ArrayList<>();
            for (EntryIngredient input : context.getDisplay().getInputEntries()) {
                grid.add(input.stream().map(entry -> entry.getValue()).filter(ItemStack.class::isInstance).map(ItemStack.class::cast)
                        .findFirst().map(ItemKey::of).orElse(ItemKey.EMPTY));
            }
            Optional<Component> error = screen.transferPattern(type, context.getDisplay().getDisplayLocation()
                    .map(id -> ResourceKey.create(Registries.RECIPE, id)), grid.subList(0, Math.min(Pattern.GRID, grid.size())),
                    context.isActuallyCrafting());
            return error.map(Result::createFailed).orElseGet(Result::createSuccessful);
        }
    }
}
