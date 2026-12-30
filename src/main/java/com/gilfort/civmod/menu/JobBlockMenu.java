package com.gilfort.civmod.menu;

import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.ownership.JobBlockAccess;
import com.gilfort.civmod.registry.ModMenuTypes;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementRules;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * Menu of a JobBlock: a window of tabs ({@link JobBlockTab}, chosen by {@link JobBlockTabs}). Every window has the
 * Workers tab and, except for a Clerk (no slots of its own), the Storage tab (27 slots + player inventory); the other tabs depend on the Job Category. The menu gives
 * every tab its index and its range of menu button ids, shows the player inventory on the tabs that pick items from
 * it, sends the tabs' synced data ({@link TabData}) and otherwise only iterates over its tabs. A stranger of the settlement gets a
 * read-only window ({@link #isReadOnly}): it may look at every tab, and the window refuses every change it sends (payloads through
 * {@link #open}, tab buttons, slot clicks and shift-clicks).
 */
public class JobBlockMenu extends CivMenu {

    /**
     * Panel height of the tall window (a grid of 45 / 54 slots, the Clerk's three-row stock rule editor, a Pantry's up
     * to seven storage rows and the player inventory).
     */
    public static final int CLERK_HEIGHT = 262;
    /** Where the till of a Pantry is in the window: below the seven rows of the biggest storage, at the right. */
    public static final int TILL_X = 152;
    public static final int TILL_Y = 149;
    /** Ticks between two polls of the synced data the window shows. */
    private static final int TAB_SYNC_INTERVAL = 20;
    /** {@link #tabSyncIn} of a new window and after {@link #syncSoon}: the next broadcast reads every tab. */
    private static final int READ_ALL = -1;

    /**
     * The server side of an open JobBlock window.
     *
     * @param level    the level
     * @param pos      the JobBlock position
     * @param jobBlock the JobBlock
     */
    record Site(ServerLevel level, BlockPos pos, JobBlockEntity jobBlock) {
    }

    private final Container container;
    /** The storage slots of the window: 27, a Pantry's grow with its level. */
    private final int storageSlots;
    private final Player player;
    private final List<JobBlockTab> tabs;
    /** The tabs' synced data, each once, in tab order. */
    private final List<TabData<?>> synced;
    private final JobBlockInfo info;
    /** Whether the window stays open for its player: the distance to the JobBlock, or the Clerk's rule ({@link RemotePatterns}). */
    private final Predicate<Player> reach;
    /** Ticks until the next poll, or {@link #READ_ALL}. */
    private int tabSyncIn = READ_ALL;

    /**
     * Client constructor.
     *
     * @param containerId the container id
     * @param inventory   the player inventory
     * @param buffer      extra data written by the server
     */
    public JobBlockMenu(int containerId, Inventory inventory, RegistryFriendlyByteBuf buffer) {
        this(containerId, inventory, JobBlockInfo.STREAM_CODEC.decode(buffer));
    }

    private JobBlockMenu(int containerId, Inventory inventory, JobBlockInfo info) {
        this(containerId, inventory, new SimpleContainer(SettlementRules.containerSlots(info.jobType(), info.level())), info);
    }

    /**
     * Server constructor.
     *
     * @param containerId the container id
     * @param inventory   the player inventory
     * @param container   the JobBlock storage
     * @param info        the info snapshot
     */
    public JobBlockMenu(int containerId, Inventory inventory, Container container, JobBlockInfo info) {
        this(containerId, inventory, container, info, container::stillValid);
    }

    /**
     * Server and client: a window that stays open while {@code reach} holds for the player.
     *
     * @param containerId the container id
     * @param inventory   the player inventory
     * @param container   the JobBlock storage
     * @param info        the info snapshot
     * @param reach       whether the player may still have the window open
     */
    JobBlockMenu(int containerId, Inventory inventory, Container container, JobBlockInfo info, Predicate<Player> reach) {
        this(containerId, inventory, container, info, reach,
                info.patternsOnly() ? JobBlockTabs.patternsOnly(info.jobType()) : JobBlockTabs.of(info.jobType()));
    }

    private JobBlockMenu(int containerId, Inventory inventory, Container container, JobBlockInfo info, Predicate<Player> reach,
            List<JobBlockTab> tabs) {
        super(ModMenuTypes.JOB_BLOCK.get(), containerId, tabs.size());
        // A window without a Storage tab has no storage slots; the player inventory starts at slot 0 then.
        this.storageSlots = tabs.stream().anyMatch(StorageTab.class::isInstance) ? SettlementRules.storageSlots(info.jobType(), info.level()) : 0;
        this.reach = reach;
        checkContainerSize(container, storageSlots);
        this.container = container;
        this.player = inventory.player;
        this.info = info;
        setAccess(info.access());
        this.tabs = List.copyOf(tabs);
        this.synced = this.tabs.stream().flatMap(tab -> tab.synced().stream()).distinct().toList();
        int button = 0;
        for (int i = 0; i < this.tabs.size(); i++) {
            JobBlockTab tab = this.tabs.get(i);
            tab.attach(this, i, button);
            button += tab.buttons();
        }
        if (button > tabButtonId(0)) {
            throw new IllegalStateException("The tab buttons of a JobBlock window overlap its tab selection buttons: " + button);
        }
        // A Clerk JobBlock has no slots and no Storage tab.
        tab(StorageTab.class).ifPresent(storage -> {
            for (int slot = 0; slot < storageSlots; slot++) {
                addTabSlot(container, slot, 8 + slot % 9 * 18, 18 + slot / 9 * 18, storage.index());
            }
        });
        int[] inventoryTabs = this.tabs.stream().filter(JobBlockTab::showsInventory).mapToInt(JobBlockTab::index).toArray();
        addPlayerInventory(inventory, 8, isTall() ? CLERK_HEIGHT - 82 : 84, inventoryTabs);
        // The Clerk's Delivery Orders: slots for filled Delivery Slips, kept in the settlement data on the server. They
        // follow the player inventory, so the storage and inventory slots keep their indices.
        tab(DeliveryOrdersTab.class).ifPresent(orders -> {
            addDataSlots(orders.data());
            Container slips = site().<Container>map(found -> new OrdersContainer(found.level(), found.pos())).orElseGet(DeliveryOrdersTab::clientContainer);
            orders.createSlots(slips).forEach(this::addSlot);
            refreshOrders();
        });
        // Behind all other slots, so the storage and inventory slots keep their indices.
        tab(StorageTab.class).filter(StorageTab::hasTill).ifPresent(storage -> {
            int till = container instanceof JobBlockEntity jobBlock ? jobBlock.tillSlot().orElseThrow() : storageSlots;
            addSlot(new TillSlot(this, container, till, TILL_X, TILL_Y, storage.index()));
        });
    }

    /**
     * @return the tabs of the window, in tab order (the tabs below the panel last)
     */
    public List<JobBlockTab> tabs() {
        return tabs;
    }

    /**
     * @param type a tab class
     * @param <T>  the tab type
     * @return the first tab of that class, if the window has one
     */
    public <T extends JobBlockTab> Optional<T> tab(Class<T> type) {
        return tabs.stream().filter(type::isInstance).map(type::cast).findFirst();
    }

    /**
     * @return the selected tab
     */
    public JobBlockTab activeTab() {
        return tabs.get(getActiveTab());
    }

    /**
     * @return the Producing Jobs with a Patterns tab, in tab order (the Base Job first; empty without Patterns tabs)
     */
    public List<Job> patternJobs() {
        return tabs.stream().filter(PatternsTab.class::isInstance).map(tab -> ((PatternsTab) tab).job()).toList();
    }

    /**
     * @return whether the menu has a tall panel (one of its tabs needs it)
     */
    public boolean isTall() {
        return tabs.stream().anyMatch(JobBlockTab::tall);
    }

    /**
     * @return the info snapshot: the header and what never changes while the window is open
     */
    public JobBlockInfo getInfo() {
        return info;
    }

    /**
     * @return the Workers data as last synced (the block's settlement state, for the header too)
     */
    public WorkersTabData workers() {
        return tab(WorkersTab.class).map(workers -> workers.data().get()).orElse(WorkersTabData.EMPTY);
    }

    /**
     * @return the JobBlock this window shows on the server, empty on the client
     */
    Optional<Site> site() {
        if (container instanceof JobBlockEntity jobBlock && jobBlock.getLevel() instanceof ServerLevel level) {
            return Optional.of(new Site(level, jobBlock.getBlockPos(), jobBlock));
        }
        return Optional.empty();
    }

    /**
     * @return the player who opened the window
     */
    Player player() {
        return player;
    }

    /**
     * @return the JobBlock this window shows on the server while the window is still valid for its player, empty on the
     *         client and once the player is away
     */
    Optional<Site> validSite() {
        return site().filter(found -> stillValid(player));
    }

    /**
     * Server: applies an edit to this block's settlement data, then sends the tabs at once. Does nothing on the client
     * or once the player is away.
     *
     * @param edit the change, given the settlement data and the block's position
     */
    void editSettlement(BiConsumer<SettlementData, BlockPos> edit) {
        validSite().ifPresent(site -> {
            edit.accept(SettlementData.get(site.level()), site.pos());
            resend();
        });
    }

    /**
     * Server: a tab changed the JobBlock; reads the synced data of every tab now, hidden ones too, and sends what
     * changed to this window's player. The windows of other players at the block pick the change up with their next
     * poll of what they show.
     */
    public void resend() {
        sync(synced);
    }

    /** Server: like {@link #resend}, but with the next broadcast. */
    void syncSoon() {
        tabSyncIn = READ_ALL;
    }

    /** Server: reads only what the window shows with the selected tab ({@link JobBlockTab#isPolled}). */
    private void poll() {
        JobBlockTab active = activeTab();
        sync(tabs.stream().filter(tab -> tab.isPolled(active)).flatMap(tab -> tab.synced().stream()).distinct().toList());
    }

    private void sync(List<TabData<?>> read) {
        site().ifPresent(site -> read.forEach(data -> data.sync(this, site.level(), site.pos())));
        tabSyncIn = TAB_SYNC_INTERVAL;
    }

    /** Server: shows the slot count and the "Auto" switch of the Clerk in the Delivery Orders tab. */
    private void refreshOrders() {
        site().flatMap(found -> JobBlockSite.at(found.level(), found.pos())).ifPresent(found ->
                tab(DeliveryOrdersTab.class).ifPresent(orders -> orders.refresh(found.block())));
    }

    @Override
    public void broadcastChanges() {
        refreshOrders();
        super.broadcastChanges();
        if (synced.isEmpty() || !(player instanceof ServerPlayer) || site().isEmpty()) {
            return;
        }
        if (tabSyncIn == READ_ALL) {
            resend();
        } else if (--tabSyncIn <= 0) {
            poll();
        }
    }

    /**
     * The window a payload may change: the JobBlock window the player has open under that id, while it is still valid for the
     * player and the player may change the block. A stranger gets an action bar message and nothing else, so a handler that
     * starts here cannot change anything for a stranger, whatever the client sends. A payload that only looks (and changes
     * nothing) asks {@link #look} instead.
     *
     * @param player      the player who sent the payload
     * @param containerId the container id the payload named
     * @return the window, empty when there is none or the player is a stranger
     */
    public static Optional<JobBlockMenu> open(Player player, int containerId) {
        return look(player, containerId).filter(menu -> menu.mayChange(player));
    }

    /**
     * Like {@link #open}, for a payload that changes nothing in the JobBlock (opening a settler's window): a stranger may send
     * it too.
     *
     * @param player      the player who sent the payload
     * @param containerId the container id the payload named
     * @return the window, empty when there is none
     */
    public static Optional<JobBlockMenu> look(Player player, int containerId) {
        return player.containerMenu instanceof JobBlockMenu menu && menu.containerId == containerId && menu.stillValid(player)
                ? Optional.of(menu) : Optional.empty();
    }

    /**
     * Server: asks whether the player may change this block now and tells a stranger no. A window on the client, or one that
     * shows no JobBlock of the world, has no owner to ask and lets everything through.
     *
     * @param player the player who acts
     * @return whether the player may change what the window shows
     */
    boolean mayChange(Player player) {
        return site().map(found -> JobBlockAccess.mayChangeOrTell(found.level(), found.pos(), player)).orElse(true);
    }

    @Override
    protected void refreshAccess(ServerPlayer player) {
        site().ifPresent(found -> setAccess(JobBlockAccess.of(found.level(), found.pos(), player)));
    }

    @Override
    protected void tellRefused(ServerPlayer player) {
        site().ifPresent(found -> JobBlockAccess.tellRefused(found.level(), found.pos(), player));
    }

    @Override
    public boolean clickMenuButton(Player player, int buttonId) {
        for (JobBlockTab tab : tabs) {
            if (tab.ownsButton(buttonId)) {
                // Selecting a tab (below) stays free: a stranger may look at every tab. The tab's own buttons change the block.
                // A Patterns-only window has none of the block's settings (the Base Job tab's delivery toggle belongs to Workers).
                return !info.patternsOnly() && mayChange(player) && tab.clickButton(player, buttonId - tab.buttonId(0));
            }
        }
        if (buttonId >= tabButtonId(0) && buttonId < tabButtonId(getTabCount())) {
            // A new tab: its synced data (a Patterns tab's library) is sent at once. A pending READ_ALL stays.
            tabSyncIn = Math.min(tabSyncIn, 0);
        }
        return super.clickMenuButton(player, buttonId);
    }

    /**
     * Shift + left click: on the Storage tab it moves between the player inventory and the JobBlock storage; on any other
     * tab the active tab decides what it does with an inventory item ({@link JobBlockTab#quickMove}, e.g. Station Types
     * puts an unlock item into a free slot, the Clerk's Delivery Orders put a filled slip into the first free slip slot).
     * On a slot of the open tab (a slip slot) the item moves into the player inventory. Only the active tab sees the
     * click, so a click never reaches the slot of a tab that is not open.
     */
    @Override
    public ItemStack quickMoveStack(Player player, int slotIndex) {
        Slot slot = slots.get(slotIndex);
        if (!slot.hasItem() || refusesChange(player)) {
            return ItemStack.EMPTY;
        }
        if (!(activeTab() instanceof StorageTab)) {
            if (slot.container instanceof Inventory) {
                activeTab().quickMove(slot.getItem());
                slot.setChanged();
            } else if (slot.isActive()) {
                moveToInventory(slot);
            }
            return ItemStack.EMPTY;
        }
        if (slot instanceof TillSlot) {
            moveToInventory(slot);
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getItem();
        ItemStack original = stack.copy();
        boolean moved = slotIndex < storageSlots
                ? moveItemStackTo(stack, storageSlots, slots.size(), true)
                : moveItemStackTo(stack, 0, storageSlots, false);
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

    /** Moves the item of an own slot of the open tab into the player inventory; it stays in its slot if nothing fits. */
    private void moveToInventory(Slot slot) {
        ItemStack stack = slot.getItem();
        if (moveItemStackTo(stack, storageSlots, storageSlots + Inventory.INVENTORY_SIZE, true)) {
            if (stack.isEmpty()) {
                slot.setByPlayer(ItemStack.EMPTY);
            } else {
                slot.setChanged();
            }
        }
    }

    @Override
    public boolean stillValid(Player player) {
        return reach.test(player);
    }
}
