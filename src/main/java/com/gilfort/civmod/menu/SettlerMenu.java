package com.gilfort.civmod.menu;

import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.block.CraftingGrid;
import com.gilfort.civmod.inn.Visitors;
import com.gilfort.civmod.job.SettlerWork;
import com.gilfort.civmod.logistics.EnchantMark;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.luxury.LuxuryPossessions;
import com.gilfort.civmod.luxury.LuxuryRules;
import com.gilfort.civmod.mission.Missions;
import com.gilfort.civmod.npc.Participation;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;

import com.gilfort.civmod.npc.SettlerJobs;
import com.gilfort.civmod.ownership.SettlerAccess;
import com.gilfort.civmod.ownership.WindowAccess;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.MissionOffers;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TimeWindow;
import com.gilfort.civmod.registry.ModMenuTypes;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Menu of a settler: tabs Overview, Jobs (priority list), Inventory (tool belt, offhand, pockets, luxury), Needs and Mission
 * (the settler's one Mission Job).
 * <p>
 * Job edits and dismissal are menu button clicks; job edits are applied identically on client and server.
 * <p>
 * A stranger of the settler's settlement (spec #490, ticket #496) may look at every tab and nothing else: every change here asks
 * {@link #mayChange} first, which refuses it with an action bar message, and the settler's slots are locked ({@link CivMenu#isLocked}).
 */
public class SettlerMenu extends CivMenu {

    /** Storage tab (the Clerk's storage terminal; hidden for settlers without the Clerk job). */
    public static final int TAB_STORAGE = 0;
    /** Overview tab. */
    public static final int TAB_OVERVIEW = 1;
    /** Jobs tab. */
    public static final int TAB_JOBS = 2;
    /** Inventory tab. */
    public static final int TAB_INVENTORY = 3;
    /** Needs tab. */
    public static final int TAB_NEEDS = 4;
    /** Mission tab (hidden without a Mission Job). */
    public static final int TAB_MISSION = 5;
    /** Chronicle tab: the settler's diary (last of the top tabs, always shown). */
    public static final int TAB_CHRONICLE = 6;
    /** Recipe tab (the Clerk's {@link RecipeTerminal}; hidden without the Recipe Upgrade). */
    public static final int TAB_RECIPES = 7;
    /** First of the job tabs (one per job, shown below the panel). */
    public static final int FIRST_JOB_TAB = 8;
    /** Maximum number of job tabs. */
    public static final int MAX_JOB_TABS = 6;

    /** Button id: dismiss a homeless settler. */
    public static final int BUTTON_DISMISS = 900;
    /** Button id: ask a visitor of an inn to stay longer. */
    public static final int BUTTON_ASK_STAY = 901;
    /** Button id: open the Administrator window of a settler that holds that job. */
    public static final int BUTTON_ADMINISTRATOR = 902;

    /** Items accepted in the tool belt. */
    public static final TagKey<Item> SETTLER_TOOLS = TagKey.create(Registries.ITEM, CivMod.id("settler_tools"));

    /** Panel width, the same on every tab: a 9-column grid, the scrollbar next to it and the padding on both sides. */
    public static final int IMAGE_WIDTH = 186;
    /** Panel height, the same on every tab: the Storage tab's 6 grid rows above the player inventory (as high as a double chest). */
    public static final int IMAGE_HEIGHT = 222;
    /** Y of the tool belt row. */
    public static final int BELT_Y = 28;
    /** Y of the pocket row. */
    public static final int POCKETS_Y = 60;
    /** Y of the luxury row. */
    public static final int LUXURY_Y = 92;
    /** X of the offhand slot. */
    public static final int OFFHAND_X = 8 + 5 * 18;
    /** Number of settler slots in the menu (belt, offhand, pockets, then luxury). */
    private static final int SETTLER_SLOTS = Settler.ARMOR_START + Settler.LUXURY_SIZE;
    /** Menu index of the first luxury slot: they are the last settler slots. */
    private static final int FIRST_LUXURY_SLOT = SETTLER_SLOTS - Settler.LUXURY_SIZE;

    /** Menu index after the player inventory, which follows the settler slots. */
    private static final int INVENTORY_END = SETTLER_SLOTS + Inventory.INVENTORY_SIZE;
    /** Menu index of the first slot of the crafting grid (Storage tab, Crafting Upgrade). */
    public static final int CRAFT_GRID_START = INVENTORY_END;
    /** Menu index of the result slot of the crafting grid. */
    public static final int CRAFT_RESULT_SLOT = CRAFT_GRID_START + CraftingGrid.SIZE;

    /** Distance (squared) within which the window stays open: 8 blocks, like a container. */
    private static final double REACH_SQUARED = 64.0;

    /** {@link #refreshAt} while no refresh is due. */
    private static final long NO_REFRESH = -1L;
    /** Ticks after a "Try again" click until the settler has decided again: one decision interval and a tick. */
    private static final long REFRESH_DELAY_TICKS = SettlerWork.DECISION_INTERVAL + 1L;

    private final @Nullable Settler settler;
    /** The JobBlock the window was opened from (Workers tab), empty when opened at the settler. */
    private final Optional<BlockPos> anchor;
    private final Player player;
    private final StorageTerminal terminal;
    private final TerminalCrafting crafting;
    private final RecipeTerminal recipes = new RecipeTerminal();
    private SettlerInfo info;
    /** The game time the window gets the job state again after a "Try again" click, {@link #NO_REFRESH} if none is due. */
    private long refreshAt = NO_REFRESH;
    /** The possession points {@link #info} was read with: a change of the luxury slots shows on the Needs tab at once. */
    private int shownPossessions;

    /**
     * Client constructor.
     *
     * @param containerId the container id
     * @param inventory   the player inventory
     * @param buffer      extra data written by the server
     */
    public SettlerMenu(int containerId, Inventory inventory, RegistryFriendlyByteBuf buffer) {
        this(containerId, inventory, null, new SimpleContainer(Settler.INVENTORY_SIZE), SettlerInfo.STREAM_CODEC.decode(buffer), Optional.empty());
        setAccess(WindowAccess.STREAM_CODEC.decode(buffer));
    }

    /**
     * Server: writes the opening data of a settler window, which the client constructor reads: the info snapshot and what the viewer
     * may do.
     *
     * @param buffer the buffer
     * @param info   the info snapshot
     * @param access what the viewer may do
     */
    public static void writeOpeningData(RegistryFriendlyByteBuf buffer, SettlerInfo info, WindowAccess access) {
        SettlerInfo.STREAM_CODEC.encode(buffer, info);
        WindowAccess.STREAM_CODEC.encode(buffer, access);
    }

    /**
     * Server constructor.
     *
     * @param containerId the container id
     * @param inventory   the player inventory
     * @param settler     the settler
     * @param info        the info snapshot
     */
    public SettlerMenu(int containerId, Inventory inventory, Settler settler, SettlerInfo info) {
        this(containerId, inventory, settler, info, Optional.empty());
    }

    /**
     * Server constructor.
     *
     * @param containerId the container id
     * @param inventory   the player inventory
     * @param settler     the settler
     * @param info        the info snapshot
     * @param anchor      the JobBlock the window was opened from (Workers tab): it also stays open while the player
     *                    stays at that block
     */
    public SettlerMenu(int containerId, Inventory inventory, Settler settler, SettlerInfo info, Optional<BlockPos> anchor) {
        this(containerId, inventory, settler, settler.getInventory(), info, anchor);
    }

    private SettlerMenu(int containerId, Inventory inventory, @Nullable Settler settler, Container container, SettlerInfo info,
            Optional<BlockPos> anchor) {
        super(ModMenuTypes.SETTLER.get(), containerId, FIRST_JOB_TAB + MAX_JOB_TABS);
        this.settler = settler;
        this.info = info;
        this.anchor = anchor;
        this.player = inventory.player;
        this.terminal = new StorageTerminal(StorageTerminal.clerkOf(info.jobs()).isPresent());
        this.crafting = new TerminalCrafting(this, settler);
        if (settler != null && settler.level() instanceof ServerLevel level) {
            setAccess(SettlerAccess.of(level, settler, player));
            shownPossessions = settler.getWork().luxury().possessions();
        }
        // A Clerk's window opens on its storage.
        setActiveTab(terminal.available() ? TAB_STORAGE : TAB_OVERVIEW);
        for (int i = 0; i < Settler.BELT_SIZE; i++) {
            addSlot(new CivSlot(this, container, Settler.BELT_START + i, 8 + i * 18, BELT_Y, TAB_INVENTORY) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    return super.mayPlace(stack) && stack.is(SETTLER_TOOLS);
                }

                @Override
                public int getMaxStackSize() {
                    return 1;
                }
            });
        }
        addTabSlot(container, Settler.OFFHAND, OFFHAND_X, BELT_Y, TAB_INVENTORY);
        for (int i = 0; i < Settler.POCKETS_SIZE; i++) {
            addTabSlot(container, Settler.POCKETS_START + i, 8 + i * 18, POCKETS_Y, TAB_INVENTORY);
        }
        for (int i = 0; i < Settler.LUXURY_SIZE; i++) {
            addLuxurySlot(container, Settler.LUXURY_START + i, 8 + i * 18);
        }
        addPlayerInventory(inventory, 8, IMAGE_HEIGHT - 82, TAB_INVENTORY, TAB_STORAGE);
        crafting.addSlots(player, this::addSlot);
    }

    /** The player of this window. */
    Player player() {
        return player;
    }

    /** One luxury item per slot; a child and a visitor own none. */
    private void addLuxurySlot(Container container, int index, int x) {
        addSlot(new CivSlot(this, container, index, x, LUXURY_Y, TAB_INVENTORY) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return super.mayPlace(stack) && stack.is(LuxuryPossessions.GOODS) && info.visiting() == SettlerInfo.Visiting.NO
                        && info.person().growingUp().isEmpty();
            }

            @Override
            public int getMaxStackSize() {
                return 1;
            }
        });
    }

    /**
     * @return the current info (jobs are kept up to date with edits)
     */
    public SettlerInfo getInfo() {
        return info;
    }

    /**
     * @return the Storage tab's state
     */
    public StorageTerminal terminal() {
        return terminal;
    }

    /**
     * @return the recipe tab's state
     */
    public RecipeTerminal recipes() {
        return recipes;
    }

    /** Server: a block of the recipe tab was chosen; its Patterns window replaces this one, if the tab is open and usable. */
    void openPatterns(ServerPlayer player, BlockPos pos) {
        if (settler != null && getActiveTab() == TAB_RECIPES && stillValid(player)) {
            RemotePatterns.open(player, settler, pos);
        }
    }

    /**
     * @return whether the Storage tab shows the crafting grid: the Clerk JobBlock has the Crafting Upgrade
     */
    public boolean showsCraftingGrid() {
        return crafting.shown();
    }

    /**
     * Client: whether a recipe viewer's "+" may fill the grid now or after the shift: the Storage tab with the grid, in a window
     * the player may change.
     *
     * @return whether to offer the button
     */
    public boolean offersCraftingFill() {
        return getActiveTab() == TAB_STORAGE && crafting.shown() && !isReadOnly();
    }

    /**
     * Client: the order panel covers the crafting grid or leaves it.
     *
     * @param covered whether the panel is open
     */
    public void coverCraftingGrid(boolean covered) {
        crafting.cover(covered);
    }

    /**
     * Server: the "+" button of a recipe viewer ({@link CraftingFill}), refused where a click on the grid is refused.
     *
     * @param player  the player using the window
     * @param choices per grid slot the items it takes
     * @param amount  one item per slot, or the stacks filled as far as the items reach
     * @return whether the grid was filled
     */
    public boolean fillCraftingGrid(Player player, List<List<ItemStack>> choices, CraftingFill.Amount amount) {
        return mayChange(player) && crafting.fill(player, choices, amount);
    }

    @Override
    public void clicked(int slotIndex, int buttonNum, ContainerInput containerInput, Player player) {
        // Ctrl + Q on the result would craft and drop until the storage is empty: one craft only.
        boolean dropAll = containerInput == ContainerInput.THROW && slotIndex == CRAFT_RESULT_SLOT;
        super.clicked(slotIndex, dropAll ? 0 : buttonNum, containerInput, player);
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack carried, Slot target) {
        return target.index != CRAFT_RESULT_SLOT && super.canTakeItemForPickAll(carried, target);
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (settler != null && settler.level() instanceof ServerLevel level && player instanceof ServerPlayer serverPlayer) {
            RecipeTerminal.Tab tab = getActiveTab() == TAB_RECIPES && stillValid(player) ? RecipeTerminal.Tab.OPEN : RecipeTerminal.Tab.CLOSED;
            recipes.tick(serverPlayer, level, new RecipeTerminal.Window(StorageTerminal.clerkOf(settler.getJobs()), tab, containerId),
                    DayClock.dayTime(level));
        }
        if (settler != null && player instanceof ServerPlayer serverPlayer) {
            terminal.tick(serverPlayer, settler, getActiveTab() == TAB_STORAGE && stillValid(player), containerId,
                    DayClock.dayTime(serverPlayer.level()));
            dueRefresh(serverPlayer.level().getGameTime()).or(this::luxuryRefresh)
                    .ifPresent(refresh -> PacketDistributor.sendToPlayer(serverPlayer, refresh));
        }
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (settler != null && settler.level() instanceof ServerLevel level && player instanceof ServerPlayer serverPlayer) {
            terminal.stop(serverPlayer.getUUID());
        }
    }

    /**
     * Server: a click on the Storage tab ({@link StorageTerminal.Click}).
     *
     * @param player the player
     * @param icon   the clicked resource, empty for free space
     * @param action what the click does
     */
    void terminalClick(ServerPlayer player, ItemStack icon, StorageTerminal.Action action) {
        if (!mayChange(player)) {
            return;
        }
        storageLevel(player).ifPresent(level -> terminal.click(player, level, DayClock.dayTime(level), icon, action));
    }

    /** The settler's level while the player may use the Storage tab: the tab is selected and the window still valid. */
    private Optional<ServerLevel> storageLevel(Player player) {
        return settler != null && settler.level() instanceof ServerLevel level && getActiveTab() == TAB_STORAGE && stillValid(player)
                ? Optional.of(level) : Optional.empty();
    }

    /**
     * Server: a one-time order from the Storage tab's order panel ({@link StorageTerminal.Order}), refused where a click on
     * the grid is refused.
     *
     * @param player the player using the window
     * @param item   the item
     * @param amount the amount
     * @param mark   the mark for an enchanted piece
     * @return whether the order was posted
     */
    public boolean terminalOrder(Player player, ItemKey item, int amount, EnchantMark mark) {
        return mayChange(player) && storageLevel(player).filter(level -> terminal.order(level, DayClock.dayTime(level), item, amount, mark)).isPresent();
    }

    @Override
    public boolean clickMenuButton(Player player, int buttonId) {
        if (buttonId >= SettlerJobs.MOVE_UP && buttonId < SettlerJobs.END) {
            if (!mayChange(player)) {
                return false;
            }
            info = info.withJobs(SettlerJobs.apply(info.jobs(), buttonId));
            if (settler != null && settler.level() instanceof ServerLevel level) {
                // Frees the JobBlocks of removed jobs.
                SettlementWorld.setJobs(level, settler, info.jobs());
            }
            return true;
        }
        if (buttonId == BUTTON_DISMISS) {
            if (!mayChange(player)) {
                return false;
            }
            if (settler != null && Participation.canBeDismissed(settler) && player instanceof ServerPlayer serverPlayer) {
                settler.dismiss();
                serverPlayer.closeContainer();
            }
            return true;
        }
        if (buttonId == BUTTON_ASK_STAY) {
            if (!mayChange(player)) {
                return false;
            }
            askToStay(player);
            return true;
        }
        if (buttonId == BUTTON_ADMINISTRATOR) {
            if (settler != null && player instanceof ServerPlayer serverPlayer && stillValid(serverPlayer)) {
                AdministratorMenu.open(serverPlayer, settler, anchor);
            }
            return true;
        }
        return super.clickMenuButton(player, buttonId);
    }

    /** The client marks the ask as used; the server asks the visitor, tells the player the answer and takes a fresh snapshot. */
    private void askToStay(Player player) {
        if (settler == null) {
            info = info.withVisiting(SettlerInfo.Visiting.ASKED);
        } else if (settler.isVisitor() && player instanceof ServerPlayer serverPlayer && stillValid(serverPlayer)) {
            Visitors.askToStayAndTell(serverPlayer, settler);
            info = SettlerInfo.of(settler);
        }
    }

    /**
     * The job switcher (vault {@code Systems/Jobs.md}): switches the job at an index to another Job unlocked at its
     * JobBlock. The client applies it to its snapshot and sends {@link SwitchJob}; the server switches the settler
     * ({@link SettlementWorld#switchJob}) and takes a fresh snapshot.
     *
     * @param player the player using the window
     * @param index  the index of the job in the priority list
     * @param job    the Job to switch to, one the job's state offers ({@link SettlerInfo.JobState#switchTo()})
     * @return whether the job was switched
     */
    public boolean switchJob(Player player, int index, Job job) {
        if (!mayChange(player)) {
            return false;
        }
        if (index < 0 || index >= info.jobs().size() || index >= info.jobStates().size() || !info.jobStates().get(index).switchTo().contains(job)) {
            return false;
        }
        if (settler == null) {
            info = info.withSwitched(index, job);
            return true;
        }
        if (!(settler.level() instanceof ServerLevel level) || !stillValid(player)
                || !SettlementWorld.switchJob(level, info.jobs().get(index).jobBlock(), settler, job)) {
            return false;
        }
        info = SettlerInfo.of(settler);
        return true;
    }

    /**
     * Client → server: the job switcher's choice.
     *
     * @param containerId the settler window's container id
     * @param index       the index of the job in the priority list
     * @param job         the Job to switch to
     */
    public record SwitchJob(int containerId, int index, Job job) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<SwitchJob> TYPE = new Type<>(CivMod.id("settler_switch_job"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, SwitchJob> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, SwitchJob::containerId,
                ByteBufCodecs.VAR_INT, SwitchJob::index,
                Job.STREAM_CODEC, SwitchJob::job,
                SwitchJob::new);

        @Override
        public Type<SwitchJob> type() {
            return TYPE;
        }

        /**
         * Applies the choice to the player's open settler window.
         *
         * @param player the player
         */
        public void handle(ServerPlayer player) {
            if (player.containerMenu instanceof SettlerMenu menu && menu.containerId == containerId) {
                menu.switchJob(player, index, job);
            }
        }
    }

    /**
     * Sets the time window of the job at an index (vault {@code Systems/Jobs.md}). The client applies it to its snapshot
     * and sends {@link SetJobWindow}; the server sets it ({@link SettlementWorld#setJobWindow}) and sends the job state
     * back.
     *
     * @param player the player using the window
     * @param index  the index of the job in the priority list
     * @param window the hours, empty for none
     * @return whether it was set; false for a player who may not change the settler or is out of reach, for a Guard or
     *         Mission job and for hours out of range
     */
    public boolean setJobWindow(Player player, int index, Optional<TimeWindow> window) {
        if (!mayChange(player) || index < 0 || index >= info.jobs().size()) {
            return false;
        }
        SettlerJob job = info.jobs().get(index);
        if (settler == null) {
            info = info.withWindow(index, window);
            return true;
        }
        if (!(settler.level() instanceof ServerLevel level) || !stillValid(player)
                || !SettlementWorld.setJobWindow(level, settler, job.jobBlock(), window)) {
            return false;
        }
        info = SettlerInfo.of(settler);
        refreshAt = level.getGameTime();
        return true;
    }

    /**
     * The "Try again" button of a job tab (vault {@code Systems/GUI.md}): while the job waits on something, the settler
     * forgets what it waits on and checks again at its next decision. The window reads the job state again, and sends
     * it to the player once more after that decision ({@link #dueRefresh}). The client predicts nothing.
     *
     * @param player the player using the window
     * @param index  the index of the job in the priority list
     * @return whether the job waited and was cleared; false for a job that does not wait, and for a player out of reach
     */
    public boolean tryAgain(Player player, int index) {
        if (!mayChange(player)) {
            return false;
        }
        if (settler == null || index < 0 || index >= info.jobs().size() || !(settler.level() instanceof ServerLevel level) || !stillValid(player)
                || !settler.getWork().tryAgain(info.jobs().get(index).jobBlock())) {
            return false;
        }
        info = SettlerInfo.of(settler);
        refreshAt = level.getGameTime() + REFRESH_DELAY_TICKS;
        return true;
    }

    /**
     * Chooses what the settler researches for the job at an index (vault {@code Systems/Job Improvements.md}). The client
     * predicts nothing: the server sends the job state back.
     *
     * @param player the player using the window
     * @param index  the index of the job in the priority list
     * @param choice the improvement, empty to research nothing
     * @return whether the choice was taken; false for a player who may not change the settler or is out of reach
     */
    public boolean chooseResearch(Player player, int index, Optional<Identifier> choice) {
        if (!mayChange(player) || settler == null || index < 0 || index >= info.jobs().size()
                || !(settler.level() instanceof ServerLevel level) || !stillValid(player)) {
            return false;
        }
        Job job = info.jobs().get(index).jobType();
        if (!settler.holds(job) || !settler.getImprovements().choose(job, choice)) {
            return false;
        }
        info = SettlerInfo.of(settler);
        refreshAt = level.getGameTime();
        return true;
    }

    /**
     * Client → server: a click on an improvement in a job tab.
     *
     * @param containerId the settler window's container id
     * @param index       the index of the job in the priority list
     * @param choice      the improvement to research, empty to stop
     */
    public record ChooseResearch(int containerId, int index, Optional<Identifier> choice) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<ChooseResearch> TYPE = new Type<>(CivMod.id("settler_choose_research"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, ChooseResearch> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ChooseResearch::containerId,
                ByteBufCodecs.VAR_INT, ChooseResearch::index,
                ByteBufCodecs.optional(Identifier.STREAM_CODEC), ChooseResearch::choice,
                ChooseResearch::new);

        @Override
        public Type<ChooseResearch> type() {
            return TYPE;
        }

        /**
         * Applies the choice to the player's open settler window.
         *
         * @param player the player
         */
        public void handle(ServerPlayer player) {
            if (player.containerMenu instanceof SettlerMenu menu && menu.containerId == containerId) {
                menu.chooseResearch(player, index, choice);
            }
        }
    }

    /**
     * Server: the job state to send once the settler has decided again after a "Try again" click; due once per click.
     *
     * @param gameTime the game time now
     * @return the refresh, empty if none is due
     */
    public Optional<Refresh> dueRefresh(long gameTime) {
        if (settler == null || refreshAt == NO_REFRESH || gameTime < refreshAt) {
            return Optional.empty();
        }
        refreshAt = NO_REFRESH;
        info = SettlerInfo.of(settler);
        return Optional.of(new Refresh(containerId, info));
    }

    /** The settler's state to send after its possessions changed. */
    private Optional<Refresh> luxuryRefresh() {
        if (settler == null || settler.getWork().luxury().possessions() == shownPossessions) {
            return Optional.empty();
        }
        shownPossessions = settler.getWork().luxury().possessions();
        info = SettlerInfo.of(settler);
        return Optional.of(new Refresh(containerId, info));
    }

    /**
     * Client → server: a click on "Try again" of a job tab.
     *
     * @param containerId the settler window's container id
     * @param index       the index of the job in the priority list
     */
    public record TryAgain(int containerId, int index) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<TryAgain> TYPE = new Type<>(CivMod.id("settler_try_again"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, TryAgain> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, TryAgain::containerId,
                ByteBufCodecs.VAR_INT, TryAgain::index,
                TryAgain::new);

        @Override
        public Type<TryAgain> type() {
            return TYPE;
        }

        /**
         * Applies the click to the player's open settler window.
         *
         * @param player the player
         */
        public void handle(ServerPlayer player) {
            if (player.containerMenu instanceof SettlerMenu menu && menu.containerId == containerId) {
                menu.tryAgain(player, index);
            }
        }
    }

    /**
     * Server → client: the settler's state as the server reads it, after a "Try again" click or a change of its possessions.
     *
     * @param containerId the settler window's container id
     * @param info        the settler's info now
     */
    public record Refresh(int containerId, SettlerInfo info) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<Refresh> TYPE = new Type<>(CivMod.id("settler_refresh"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Refresh> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Refresh::containerId,
                SettlerInfo.STREAM_CODEC, Refresh::info,
                Refresh::new);

        @Override
        public Type<Refresh> type() {
            return TYPE;
        }

        /**
         * Client: replaces the snapshot of the open settler window.
         *
         * @param menu the open settler window
         * @return whether the payload was for that window
         */
        public boolean applyTo(SettlerMenu menu) {
            if (menu.containerId != containerId) {
                return false;
            }
            menu.info = info;
            return true;
        }
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slotIndex) {
        Slot slot = slots.get(slotIndex);
        if (!slot.hasItem() || refusesChange(player)) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getItem();
        ItemStack original = stack.copy();
        if (getActiveTab() == TAB_STORAGE) {
            return shiftClickOnStorage(player, slot, stack);
        }
        boolean moved = slotIndex < SETTLER_SLOTS
                ? moveItemStackTo(stack, SETTLER_SLOTS, INVENTORY_END, true)
                // A luxury item goes to a luxury slot first, not into the pockets.
                : moveToLuxury(stack) || moveItemStackTo(stack, 0, FIRST_LUXURY_SLOT, false);
        if (!moved) {
            return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        return original;
    }

    /**
     * Shift-click on the Storage tab: the result crafts a stack, a grid slot empties into the inventory, a player inventory stack
     * goes into the storage. Never loops: vanilla repeats a shift-click while the slot keeps the same item.
     */
    private ItemStack shiftClickOnStorage(Player player, Slot slot, ItemStack stack) {
        if (slot.index == CRAFT_RESULT_SLOT) {
            crafting.craftStack(player, result -> moveItemStackTo(result, SETTLER_SLOTS, INVENTORY_END, true));
            return ItemStack.EMPTY;
        }
        if (slot.index >= CRAFT_GRID_START) {
            if (slot.mayPickup(player) && moveItemStackTo(stack, SETTLER_SLOTS, INVENTORY_END, true)) {
                slot.setChanged();
            }
            return ItemStack.EMPTY;
        }
        return storeFromInventory(slot, stack);
    }

    /**
     * Shift-click puts a luxury item into a luxury slot only while no slot holds its group, which counts once; by hand the slots
     * take any.
     */
    private boolean moveToLuxury(ItemStack stack) {
        if (!stack.is(LuxuryPossessions.GOODS)) {
            return false;
        }
        LuxuryRules rules = LuxuryRules.get();
        Optional<String> group = rules.groupOf(stack);
        boolean held = group.isPresent() && slots.subList(FIRST_LUXURY_SLOT, SETTLER_SLOTS).stream()
                .anyMatch(slot -> rules.groupOf(slot.getItem()).equals(group));
        return !held && moveItemStackTo(stack, FIRST_LUXURY_SLOT, SETTLER_SLOTS, false);
    }

    /**
     * Shift-click on the Storage tab stores a player inventory stack in the Clerk's storage (delivery order); what does
     * not fit stays in the slot. The client leaves it to the server.
     */
    private ItemStack storeFromInventory(Slot slot, ItemStack stack) {
        if (settler == null || !(settler.level() instanceof ServerLevel level)) {
            return ItemStack.EMPTY;
        }
        terminal.usable(level, DayClock.dayTime(level)).ifPresent(stock -> {
            ItemStack rest = stock.insert(stack);
            if (rest.getCount() != stack.getCount()) {
                slot.setByPlayer(rest);
                terminal.syncSoon();
            }
        });
        // Never loops: vanilla repeats a shift-click while the slot keeps the same item.
        return ItemStack.EMPTY;
    }

    /**
     * Asks whether the player may change the settler through this window. On the server a stranger of the settler's settlement
     * gets the refusal message and no; on the client, and for a window that shows no settler of the world, the access the window
     * opened with decides.
     *
     * @param player the player who acts
     * @return whether the change may go on
     */
    private boolean mayChange(Player player) {
        if (settler != null && settler.level() instanceof ServerLevel level) {
            return SettlerAccess.mayChangeOrTell(level, settler, player);
        }
        return !isReadOnly();
    }

    @Override
    protected void refreshAccess(ServerPlayer player) {
        if (settler != null && settler.level() instanceof ServerLevel level) {
            setAccess(SettlerAccess.of(level, settler, player));
        }
    }

    @Override
    protected void tellRefused(ServerPlayer player) {
        if (settler != null && settler.level() instanceof ServerLevel level) {
            SettlerAccess.tellRefused(level, settler, player);
        }
    }

    /**
     * Open while the player is near the settler, or near the JobBlock the window was opened from as long as the settler
     * still works there (once unassigned that block stops counting, like any settler window out of reach).
     */
    @Override
    public boolean stillValid(Player player) {
        return settler == null || inReach(player, settler, anchor);
    }

    /** The reach of a window about a settler, shared with the {@link AdministratorMenu}. */
    static boolean inReach(Player player, Settler settler, Optional<BlockPos> anchor) {
        return settler.isAlive() && (player.distanceToSqr(settler) < REACH_SQUARED
                || anchor.filter(pos -> settler.jobAt(pos).isPresent() && player.distanceToSqr(Vec3.atCenterOf(pos)) < REACH_SQUARED).isPresent());
    }
}
