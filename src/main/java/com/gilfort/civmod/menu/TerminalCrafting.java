package com.gilfort.civmod.menu;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.block.ClerkUpgrade;
import com.gilfort.civmod.block.ClerkUpgrades;
import com.gilfort.civmod.block.CraftingGrid;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.DistinctShapelessRecipe;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.DayClock;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.StackedItemContents;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.neoforge.transfer.item.ItemResource;

/**
 * The crafting grid of the Storage tab (vault {@code Jobs/Clerk.md}, Crafting Upgrade): the nine slots show the grid of the
 * Clerk JobBlock, the tenth the result. After a craft each used slot is refilled from the Clerk's storage. Nothing runs per tick
 * of its own; the result is worked out again only when the grid or the Clerk's shift changed.
 * <p>
 * One instance per settler window on each side. The client's slots mirror what the server sends.
 */
final class TerminalCrafting {

    /** Item position of the top left grid slot: below the three list rows that stay with the upgrade. */
    private static final int GRID_X = 8 + 18;
    private static final int GRID_Y = 18 + 3 * 18;
    private static final int RESULT_X = 8 + 6 * 18;

    private final SettlerMenu menu;
    private final @Nullable Settler settler;
    private final GridView grid = new GridView();
    private final ResultView result = new ResultView();
    private Slot resultSlot;
    /** Server: the Clerk JobBlock found last, so that a slot read does not look it up again. */
    private Optional<JobBlockEntity> lastBlock = Optional.empty();
    /** Client: the order panel lies over the grid, which is hidden then. */
    private boolean covered;

    TerminalCrafting(SettlerMenu menu, @Nullable Settler settler) {
        this.menu = menu;
        this.settler = settler;
    }

    /**
     * Adds the nine grid slots and then the result slot.
     *
     * @param player the player of the window
     * @param add    the menu's way to add a slot
     */
    void addSlots(Player player, Consumer<Slot> add) {
        for (int i = 0; i < CraftingGrid.SIZE; i++) {
            add.accept(new GridSlot(i, GRID_X + i % CraftingGrid.SIDE * 18, GRID_Y + i / CraftingGrid.SIDE * 18));
        }
        resultSlot = new TerminalResultSlot(player, RESULT_X, GRID_Y + 18);
        add.accept(resultSlot);
    }

    /** Client: the order panel covers the grid or leaves it. */
    void cover(boolean isCovered) {
        covered = isCovered;
    }

    /** @return whether the Storage tab shows the grid: the Clerk JobBlock has the upgrade */
    boolean shown() {
        return menu.terminal().has(ClerkUpgrade.CRAFTING);
    }

    /** The settler's level on the server, empty on the client. */
    private Optional<ServerLevel> serverLevel() {
        return settler != null && settler.level() instanceof ServerLevel level ? Optional.of(level) : Optional.empty();
    }

    private Optional<BlockPos> clerk() {
        return settler == null ? Optional.empty() : StorageTerminal.clerkOf(settler.getJobs());
    }

    /** Server: the grid of the Clerk JobBlock while the block is loaded and has the upgrade. */
    private Optional<CraftingGrid> blockGrid() {
        return serverLevel().flatMap(level -> clerk().flatMap(pos -> {
            // A removed or unloaded block entity is marked as removed; the job or the settler's dimension may change.
            Optional<JobBlockEntity> known = lastBlock.filter(block -> !block.isRemoved() && block.getLevel() == level
                    && block.getBlockPos().equals(pos) && block.hasUpgrade(ClerkUpgrade.CRAFTING));
            lastBlock = known.isPresent() ? known : ClerkUpgrades.blockWith(level, pos, ClerkUpgrade.CRAFTING);
            return lastBlock.map(JobBlockEntity::craftingGrid);
        }));
    }

    /**
     * Whether the grid takes clicks: the upgrade and the Clerk on shift, and on the server the Storage tab open and the window
     * valid for the player.
     */
    private boolean usable(Player player) {
        Optional<ServerLevel> level = serverLevel();
        if (level.isEmpty()) {
            return shown() && menu.terminal().onShift();
        }
        return menu.getActiveTab() == SettlerMenu.TAB_STORAGE && menu.stillValid(player) && blockGrid().isPresent() && onShift(level.get());
    }

    private boolean onShift(ServerLevel level) {
        return clerk().filter(pos -> ClerkStorage.working(level, pos, DayClock.dayTime(level))).isPresent();
    }

    private Optional<Stock> storage(ServerLevel level) {
        return menu.terminal().usable(level, DayClock.dayTime(level));
    }

    /**
     * Shift-click on the result: crafts until one stack of it is made, the storage or the inventory runs out.
     *
     * @param player          the player
     * @param moveToInventory moves a stack into the player inventory and leaves what did not fit in it; false if nothing moved
     */
    void craftStack(Player player, Predicate<ItemStack> moveToInventory) {
        if (serverLevel().isEmpty() || !resultSlot.mayPickup(player)) {
            return;
        }
        ItemStack first = resultSlot.getItem().copy();
        for (int made = 0; !first.isEmpty() && made + first.getCount() <= first.getMaxStackSize(); made += first.getCount()) {
            ItemStack next = resultSlot.getItem();
            if (!ItemStack.matches(next, first)) {
                return;
            }
            ItemStack crafted = next.copy();
            ItemStack rest = next.copy();
            if (!moveToInventory.test(rest)) {
                return;
            }
            resultSlot.remove(crafted.getCount());
            resultSlot.onTake(player, crafted);
            if (!rest.isEmpty()) {
                player.drop(rest, false, Prediction.SERVER_ONLY);
                return;
            }
        }
    }

    /**
     * The "+" button of a recipe viewer: what lies in the grid goes back to the storage (else the inventory), then each slot gets
     * one of its choices, from the storage first and then from the player inventory. For a recipe of different items
     * ({@link DistinctShapelessRecipe}) no two slots get the same item.
     *
     * @param player  the player
     * @param choices per grid slot the items it takes, empty for a free slot
     * @param amount  one item per slot, or the stacks filled as far as the items reach
     * @return whether the grid was filled; false where a click on the grid is refused, also before the storage is open
     */
    boolean fill(Player player, List<List<ItemStack>> choices, CraftingFill.Amount amount) {
        Optional<Stock> found = usable(player) && choices.size() <= CraftingGrid.SIZE ? serverLevel().flatMap(this::storage)
                : Optional.empty();
        if (found.isEmpty()) {
            return false;
        }
        Stock stock = found.get();
        Repeats repeats = serverLevel().filter(level -> DistinctShapelessRecipe.isShownBy(level.recipeAccess().getRecipes(), choices))
                .isPresent() ? Repeats.REFUSED : Repeats.ALLOWED;
        clear(player, stock);
        int rounds = amount == CraftingFill.Amount.AS_MANY_AS_POSSIBLE ? Integer.MAX_VALUE : 1;
        boolean another = true;
        for (int round = 0; another && round < rounds; round++) {
            another = addRound(player, stock, choices, repeats);
        }
        menu.terminal().syncSoon();
        return true;
    }

    /** One more item in every slot that takes one; false once a slot got none, or no slot takes anything. */
    private boolean addRound(Player player, Stock stock, List<List<ItemStack>> choices, Repeats repeats) {
        boolean added = false;
        boolean complete = true;
        for (int slot = 0; slot < choices.size(); slot++) {
            if (!choices.get(slot).isEmpty()) {
                boolean one = addOne(player, stock, slot, choices.get(slot), repeats);
                added |= one;
                complete &= one;
            }
        }
        return added && complete;
    }

    /** Returns the grid to the storage, then to the inventory; what fits in neither stays. */
    private void clear(Player player, Stock stock) {
        for (int slot = 0; slot < CraftingGrid.SIZE; slot++) {
            ItemStack item = grid.getItem(slot);
            if (!item.isEmpty()) {
                ItemStack rest = stock.insert(item.copy());
                player.getInventory().add(rest);
                grid.setItem(slot, rest);
            }
        }
    }

    /** One more item of a slot's choices; false if the slot is full or none can be had. */
    private boolean addOne(Player player, Stock stock, int slot, List<ItemStack> choices, Repeats repeats) {
        ItemStack held = grid.getItem(slot);
        Optional<ItemResource> resource = held.isEmpty() ? pick(player.getInventory(), stock, offered(choices, repeats))
                : Optional.of(ItemResource.of(held)).filter(kept -> choices.stream().anyMatch(choice -> ItemResource.of(choice).equals(kept)));
        if (resource.isEmpty() || !held.isEmpty() && held.getCount() >= held.getMaxStackSize()) {
            return false;
        }
        ItemStack taken = stock.take(resource.get(), 1);
        if (taken.isEmpty()) {
            taken = takeFromInventory(player.getInventory(), resource.get());
        }
        if (taken.isEmpty()) {
            return false;
        }
        grid.setItem(slot, taken.copyWithCount(held.getCount() + taken.getCount()));
        return true;
    }

    /** The choices an empty slot may still take. */
    private List<ItemStack> offered(List<ItemStack> choices, Repeats repeats) {
        return repeats == Repeats.ALLOWED ? choices
                : choices.stream().filter(choice -> grid.getItems().stream().noneMatch(used -> used.is(choice.getItem()))).toList();
    }

    /** The choice the storage has most of, else the first one in the player inventory. */
    private static Optional<ItemResource> pick(Inventory inventory, Stock stock, List<ItemStack> choices) {
        List<ItemResource> resources = choices.stream().map(ItemResource::of).toList();
        Optional<ItemResource> stored = resources.stream()
                .filter(resource -> stock.entries().getOrDefault(resource, 0L) > 0)
                .max((one, other) -> Long.compare(stock.entries().getOrDefault(one, 0L), stock.entries().getOrDefault(other, 0L)));
        return stored.or(() -> resources.stream().filter(resource -> inventory.getNonEquipmentItems().stream().anyMatch(resource::matches)).findFirst());
    }

    private static ItemStack takeFromInventory(Inventory inventory, ItemResource resource) {
        for (ItemStack stack : inventory.getNonEquipmentItems()) {
            if (resource.matches(stack)) {
                inventory.setChanged();
                return stack.split(1);
            }
        }
        return ItemStack.EMPTY;
    }

    /**
     * Puts one more of the item a craft used into its slot. A slot the craft left a container in (an empty bucket) gets the item
     * again and sends the container to the storage; without the item in the storage the container stays.
     */
    private void refill(Player player, Stock stock, int slot, ItemStack used) {
        if (used.isEmpty()) {
            return;
        }
        ItemStack left = grid.getItem(slot);
        if (ItemStack.isSameItemSameComponents(left, used)) {
            if (left.getCount() < used.getCount()) {
                ItemStack taken = stock.take(ItemResource.of(used), 1);
                grid.setItem(slot, left.copyWithCount(left.getCount() + taken.getCount()));
            }
            return;
        }
        // The same item with other components is what the recipe made of it, such as a worn tool: it stays.
        if (ItemStack.isSameItem(left, used)) {
            return;
        }
        ItemStack taken = stock.take(ItemResource.of(used), 1);
        if (taken.isEmpty()) {
            return;
        }
        if (!left.isEmpty()) {
            ItemStack rest = stock.insert(left.copy());
            if (!rest.isEmpty() && !player.getInventory().add(rest)) {
                player.drop(rest, false, Prediction.SERVER_ONLY);
            }
        }
        grid.setItem(slot, taken);
    }

    private final class GridSlot extends CivSlot {

        GridSlot(int index, int x, int y) {
            super(menu, grid, index, x, y, SettlerMenu.TAB_STORAGE);
        }

        @Override
        public boolean isActive() {
            return super.isActive() && shown() && !covered;
        }

        // Vanilla asks mayPlace and isHighlightable without a player: the one of the window.
        @Override
        public boolean mayPlace(ItemStack stack) {
            return super.mayPlace(stack) && usable(menu.player());
        }

        @Override
        public boolean mayPickup(Player player) {
            return super.mayPickup(player) && usable(player);
        }

        @Override
        public boolean isHighlightable() {
            return super.isHighlightable() && usable(menu.player());
        }
    }

    private final class TerminalResultSlot extends ResultSlot {

        TerminalResultSlot(Player player, int x, int y) {
            super(player, grid, result, 0, x, y);
        }

        @Override
        public boolean isActive() {
            return menu.getActiveTab() == SettlerMenu.TAB_STORAGE && shown() && !covered;
        }

        @Override
        public boolean mayPickup(Player player) {
            return !menu.isLocked(this) && usable(player);
        }

        @Override
        public boolean isHighlightable() {
            return !menu.isLocked(this) && usable(menu.player());
        }

        @Override
        public void onTake(Player player, ItemStack carried) {
            List<ItemStack> before = grid.getItems().stream().map(ItemStack::copy).toList();
            super.onTake(player, carried);
            serverLevel().flatMap(TerminalCrafting.this::storage).ifPresent(stock -> {
                for (int slot = 0; slot < before.size(); slot++) {
                    refill(player, stock, slot, before.get(slot));
                }
                menu.terminal().syncSoon();
            });
        }
    }

    /** Whether two slots of a fill may get the same item. */
    private enum Repeats {
        ALLOWED,
        REFUSED
    }

    /** What the result was last worked out from. */
    private record Input(Optional<CraftingGrid> grid, int revision, boolean onShift) {
    }

    /** The result of the grid, worked out on the server when it is read and the grid or the shift changed. */
    private final class ResultView extends ResultContainer {

        private @Nullable Input computedFor;

        @Override
        public ItemStack getItem(int slot) {
            serverLevel().ifPresent(this::refresh);
            return super.getItem(slot);
        }

        private void refresh(ServerLevel level) {
            Optional<CraftingGrid> found = blockGrid();
            Input input = new Input(found, found.map(CraftingGrid::revision).orElse(0), onShift(level));
            if (!input.equals(computedFor)) {
                computedFor = input;
                setItem(0, input.grid().filter(grid -> input.onShift()).map(grid -> craft(level, grid.asCraftInput())).orElse(ItemStack.EMPTY));
            }
        }

        private ItemStack craft(ServerLevel level, CraftingInput input) {
            Optional<RecipeHolder<CraftingRecipe>> recipe = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, input, level);
            if (recipe.isEmpty()) {
                return ItemStack.EMPTY;
            }
            // The player's recipe book rules (the limited crafting game rule) hold here as at a crafting table.
            if (menu.player() instanceof ServerPlayer serverPlayer) {
                if (!setRecipeUsed(serverPlayer, recipe.get())) {
                    return ItemStack.EMPTY;
                }
            } else {
                setRecipeUsed(recipe.get());
            }
            ItemStack made = recipe.get().value().assemble(input);
            return made.isItemEnabled(level.enabledFeatures()) ? made : ItemStack.EMPTY;
        }
    }

    /** The grid of the Clerk JobBlock, looked up on every access: the Clerk job or the block may change while the window is open. */
    private final class GridView implements CraftingContainer {

        /** The client's mirror of the grid; on the server it stands in while there is none, and no slot takes anything then. */
        private final SimpleContainer mirror = new SimpleContainer(CraftingGrid.SIZE);

        private SimpleContainer current() {
            return blockGrid().<SimpleContainer>map(found -> found).orElse(mirror);
        }

        @Override
        public int getWidth() {
            return CraftingGrid.SIDE;
        }

        @Override
        public int getHeight() {
            return CraftingGrid.SIDE;
        }

        @Override
        public List<ItemStack> getItems() {
            return current().getItems();
        }

        @Override
        public int getContainerSize() {
            return CraftingGrid.SIZE;
        }

        @Override
        public boolean isEmpty() {
            return current().isEmpty();
        }

        @Override
        public ItemStack getItem(int slot) {
            return current().getItem(slot);
        }

        @Override
        public ItemStack removeItem(int slot, int count) {
            return current().removeItem(slot, count);
        }

        @Override
        public ItemStack removeItemNoUpdate(int slot) {
            return current().removeItemNoUpdate(slot);
        }

        @Override
        public void setItem(int slot, ItemStack stack) {
            current().setItem(slot, stack);
        }

        @Override
        public void setChanged() {
            current().setChanged();
        }

        @Override
        public boolean stillValid(Player player) {
            return true;
        }

        @Override
        public void clearContent() {
            // The grid belongs to the Clerk JobBlock, a closing menu never empties it.
        }

        @Override
        public void fillStackedContents(StackedItemContents contents) {
            current().fillStackedContents(contents);
        }
    }
}
