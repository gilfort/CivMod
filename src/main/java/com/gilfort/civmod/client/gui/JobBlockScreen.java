package com.gilfort.civmod.client.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.menu.BooksTab;
import com.gilfort.civmod.menu.BooksTabData;
import com.gilfort.civmod.menu.StudyMaterialsTab;
import com.gilfort.civmod.menu.StudyMaterialsTabData;
import com.gilfort.civmod.menu.ClerkTabData;
import com.gilfort.civmod.menu.DeadTab;
import com.gilfort.civmod.menu.DeadTabData;
import com.gilfort.civmod.menu.FoundTab;
import com.gilfort.civmod.menu.FoundTabData;
import com.gilfort.civmod.menu.FuelTab;
import com.gilfort.civmod.menu.FuelTabData;
import com.gilfort.civmod.menu.JobBlockInfo;
import com.gilfort.civmod.menu.JobBlockMenu;
import com.gilfort.civmod.menu.JobBlockTab;
import com.gilfort.civmod.menu.MissionsTab;
import com.gilfort.civmod.menu.MissionsTabData;
import com.gilfort.civmod.menu.PatternsTabData;
import com.gilfort.civmod.menu.PatternsTab;
import com.gilfort.civmod.mission.BoardUpgrades;
import com.gilfort.civmod.menu.StationTypesTabData;
import com.gilfort.civmod.menu.StationTypesTab;
import com.gilfort.civmod.menu.StockTab;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.menu.StorageTab;
import com.gilfort.civmod.menu.DeliveryOrdersTab;
import com.gilfort.civmod.menu.TasksTab;
import com.gilfort.civmod.menu.TabData;
import com.gilfort.civmod.menu.WorkersTab;
import com.gilfort.civmod.menu.WorkersTabData;
import com.gilfort.civmod.ownership.Ownership;

import com.gilfort.civmod.settlement.SettlementRules;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Screen of a JobBlock: the tab bar of the menu's tabs ({@link JobBlockMenu#tabs()}), each drawn by its view
 * ({@link JobBlockTabView}). The screen only iterates over the tabs: draw and input go to the view of the selected tab.
 */
public class JobBlockScreen extends CivContainerScreen<JobBlockMenu> implements GhostSlotScreen {

    /** Height of a list row (missions, requests, settlers). */
    static final int ROW_HEIGHT = 23;
    /** Width of the scroll arrow column of a list. */
    static final int SCROLL_COLUMN = 8;

    /** The view of each tab, by tab index (the Patterns tabs share one). */
    private final List<JobBlockTabView> views;
    /** Every view once, in tab order. */
    private final List<JobBlockTabView> distinct;

    /**
     * @param menu      the menu
     * @param inventory the player inventory
     * @param title     the title
     */
    public JobBlockScreen(JobBlockMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 176, menu.isTall() ? JobBlockMenu.CLERK_HEIGHT : 166, barTabs(menu, false));
        this.views = views(menu.tabs());
        this.distinct = views.stream().distinct().toList();
    }

    private static List<TabBar.Tab> barTabs(JobBlockMenu menu, boolean below) {
        return menu.tabs().stream().filter(tab -> tab.below() == below).map(tab -> new TabBar.Tab(tab.label(), tab.icon())).toList();
    }

    /** One view per tab; the Patterns tabs share one (they share the synced library and the open editor). */
    private List<JobBlockTabView> views(List<JobBlockTab> tabs) {
        List<JobBlockTabView> result = new ArrayList<>();
        @Nullable PatternsTabView patterns = null;
        for (JobBlockTab tab : tabs) {
            if (tab instanceof PatternsTab && patterns == null) {
                patterns = new PatternsTabView(this);
            }
            PatternsTabView library = patterns;
            result.add(switch (tab) {
                case StorageTab storage -> storage.hasTill() ? new TillLabelView(Minecraft.getInstance().font) : JobBlockTabView.NONE;
                case WorkersTab workers -> new WorkersTabView(this, workers);
                case FoundTab found -> new FoundTabView(this, found);
                case DeadTab dead -> new DeadTabView(this, dead);
                case MissionsTab missions -> new MissionsTabView(this, missions);
                case StockTab stock -> new StockTabView(this, stock);
                case TasksTab tasks -> new TasksTabView(this, tasks);
                case DeliveryOrdersTab orders -> new DeliveryOrdersTabView(this, orders);
                case StationTypesTab stations -> new StationTypesTabView(this, stations);
                case FuelTab fuel -> new FuelTabView(this, fuel);
                case BooksTab books -> new BooksTabView(this, books);
                case StudyMaterialsTab materials -> new StudyMaterialsTabView(this, materials);
                case PatternsTab _ -> library;
            });
        }
        return List.copyOf(result);
    }

    /** The tabs below the panel (a Producing JobBlock's Patterns tabs). */
    @Override
    protected List<TabBar.Tab> bottomTabs() {
        return barTabs(menu, true);
    }

    @Override
    protected boolean isTabShown(int tab) {
        return menu.tabs().get(tab).shown();
    }

    @Override
    protected void initContent() {
        distinct.forEach(JobBlockTabView::init);
    }

    @Override
    protected void extractTabBackground(GuiGraphicsExtractor graphics, int tab, int mouseX, int mouseY) {
        views.get(tab).extractBackground(graphics, menu.tabs().get(tab));
        extractFittingItems(graphics, menu.tabs().get(tab));
    }

    /** While Shift is held, lights up the inventory slots whose item the tab takes (only a tab where not every item fits). */
    private void extractFittingItems(GuiGraphicsExtractor graphics, JobBlockTab tab) {
        Optional<Predicate<ItemStack>> accepts = tab.accepts();
        if (accepts.isEmpty() || !minecraft.hasShiftDown() || menu.isReadOnly()) {
            return;
        }
        for (Slot slot : menu.slots) {
            if (slot.isActive() && slot.container instanceof Inventory && slot.hasItem() && accepts.get().test(slot.getItem())) {
                CivGui.slotFits(graphics, leftPos + slot.x, topPos + slot.y);
            }
        }
    }

    @Override
    protected void onTabChanged(int tab) {
        distinct.forEach(JobBlockTabView::onTabChanged);
    }

    @Override
    protected void extractTabLabels(GuiGraphicsExtractor graphics, int tab, int mouseX, int mouseY) {
        views.get(tab).extractLabels(graphics, menu.tabs().get(tab), mouseX, mouseY);
    }

    @Override
    protected List<Component> helpLines(int tab) {
        return views.get(tab).helpLines(menu.tabs().get(tab));
    }

    /**
     * The header line of every tab in place of the title: "Miner Block · Lv 2"; on hover the settlement (or why the
     * block is not connected), "Level 2 / 5" and "Skill cap 40" (vault {@code Systems/GUI.md}, header line).
     */
    @Override
    protected void extractTitle(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        JobBlockInfo info = menu.getInfo();
        Component header = CivGui.fit(font, Component.translatable("civmod.gui.job_block.header", title, info.level()),
                imageWidth - titleLabelX - CivGui.HELP_ROOM);
        graphics.text(font, header, titleLabelX, titleLabelY, CivGui.LABEL_COLOR, false);
        int x = leftPos + titleLabelX;
        int y = topPos + titleLabelY;
        if (mouseX >= x && mouseX < x + font.width(header) && mouseY >= y && mouseY < y + font.lineHeight) {
            graphics.setComponentTooltipForNextFrame(font, headerLines(info, menu.workers(), boardUpgradeLines()), mouseX, mouseY);
        }
    }

    /** One header tooltip line per upgrade installed on a Mission Board, none for other JobBlocks. */
    private List<Component> boardUpgradeLines() {
        return menu.tab(MissionsTab.class).map(tab -> tab.data().get().upgrades()).orElse(List.of()).stream()
                .flatMap(id -> BoardUpgrades.item(minecraft.level.registryAccess(), id).stream())
                .<Component>map(item -> Component.translatable("civmod.tooltip.board_upgrade.installed", item.getHoverName())).toList();
    }

    /** The tooltip lines of the header. */
    private static List<Component> headerLines(JobBlockInfo info, WorkersTabData workers, List<Component> upgrades) {
        List<Component> levels = List.of(Component.translatable("civmod.tooltip.job_level", info.level(), SettlementRules.MAX_LEVEL),
                Component.translatable("civmod.gui.job_block.skill_cap", SettlementRules.skillCap(info.level())));
        if (info.patternsOnly()) {
            // Opened from a Clerk's recipe tab: the window knows no workers, so it says nothing about the settlement.
            return levels;
        }
        Component settlement;
        if (!workers.inSettlement()) {
            settlement = Component.translatable("civmod.gui.job_block.not_registered").withStyle(ChatFormatting.RED);
        } else if (!workers.connected()) {
            settlement = (workers.nothingToReach() ? Component.translatable("civmod.gui.job_block.no_center")
                    : Component.translatable("civmod.gui.job_block.unconnected", workers.required(), workers.distance())).withStyle(ChatFormatting.RED);
        } else {
            settlement = workers.settlementName();
        }
        List<Component> lines = new ArrayList<>(List.of(settlement));
        lines.addAll(levels);
        lines.addAll(upgrades);
        if (workers.storageUnlinked()) {
            lines.add(Component.translatable("civmod.gui.job_block.link_storage").withStyle(ChatFormatting.RED));
        }
        return lines;
    }

    // ---------------------------------------------------------------- input

    private JobBlockTabView activeView() {
        return views.get(menu.getActiveTab());
    }

    /**
     * In a read-only window (a stranger's) a click reaches the view only as far as it changes nothing but what the window shows
     * ({@link JobBlockTabView#mouseClickedReadOnly}: the scrollbar, a settler row that opens its window). The rest goes to the
     * base class (tab bar, and widgets, which are inactive).
     */
    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (menu.isReadOnly()) {
            return activeView().mouseClickedReadOnly(event) || super.mouseClicked(event, doubleClick);
        }
        return quickMoveInput(event) || activeView().mouseClicked(event) || super.mouseClicked(event, doubleClick);
    }

    /**
     * Shift + click on an item in the player inventory (left, or right on a tab with ghost slots) goes to the open tab
     * ({@link JobBlockTabView#quickMove}).
     *
     * @return whether the click was taken (a tab with ghost slots takes it even with every ghost slot set)
     */
    private boolean quickMoveInput(MouseButtonEvent event) {
        Slot slot = getHoveredSlot();
        boolean left = event.button() == InputConstants.MOUSE_BUTTON_LEFT;
        boolean right = event.button() == InputConstants.MOUSE_BUTTON_RIGHT;
        if (!(left || right) || !event.hasShiftDown() || slot == null || !(slot.container instanceof Inventory) || !slot.hasItem()) {
            return false;
        }
        if (right && activeView().ghostTargets().isEmpty()) {
            return false;
        }
        return activeView().quickMove(slot.getItem());
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        return activeView().mouseScrolled(mouseX, mouseY, scrollY) || super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return activeView().mouseDragged(event) || super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        boolean taken = false;
        for (JobBlockTabView view : distinct) {
            taken |= view.mouseReleased();
        }
        return taken || super.mouseReleased(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        return !menu.isReadOnly() && activeView().keyPressed(event) || super.keyPressed(event);
    }

    /** The ghost slots of the tab (stock rules, patterns, fuel, Station Types) are drawn by the view, so the screen names them. */
    @Override
    protected List<Rect2i> readOnlyAreas() {
        return List.copyOf(activeView().ghostTargets().values());
    }

    // ---------------------------------------------------------------- shared with the tab views

    /**
     * @return every view of the window once, in tab order
     */
    List<JobBlockTabView> views() {
        return distinct;
    }

    /**
     * @return the panel width
     */
    int panelWidth() {
        return imageWidth;
    }

    /**
     * @return the panel height
     */
    int panelHeight() {
        return imageHeight;
    }

    /**
     * Adds a widget shown only on one tab.
     *
     * @param tab    the tab index
     * @param widget the widget
     * @param <W>    the widget type
     * @return the widget
     */
    <W extends AbstractWidget> W addWidget(int tab, W widget) {
        return addTabWidget(tab, widget);
    }

    /**
     * @param tab the tab to select on client and server
     */
    void select(int tab) {
        selectTab(tab);
    }

    /**
     * Presses a menu button on client and server.
     *
     * @param button the button id
     */
    void clickMenuButton(int button) {
        menu.clickMenuButton(minecraft.player, button);
        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, button);
    }

    // ---------------------------------------------------------------- sync

    /**
     * Puts data the server sent into the open menu's tab and tells the views of the tabs showing it.
     *
     * @param containerId the container id of the payload
     * @param data        the tab data of the open menu, if it has the tab
     * @param value       the data
     * @param <T>         the data type
     */
    private static <T> void receive(int containerId, Function<JobBlockMenu, Optional<TabData<T>>> data, T value) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || !(minecraft.player.containerMenu instanceof JobBlockMenu open) || open.containerId != containerId) {
            return;
        }
        data.apply(open).ifPresent(found -> {
            found.set(value);
            if (minecraft.gui.screen() instanceof JobBlockScreen screen) {
                open.tabs().stream().filter(tab -> tab.synced().filter(found::equals).isPresent()).map(tab -> screen.views.get(tab.index()))
                        .distinct().forEach(JobBlockTabView::dataChanged);
            }
        });
    }

    /**
     * Client handler of {@link ClerkTabData.Sync}: updates the open Clerk menu.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handleClerkTab(ClerkTabData.Sync payload, IPayloadContext context) {
        receive(payload.containerId(), open -> open.tab(StockTab.class).map(StockTab::data), payload.tab());
    }

    /**
     * Client handler of {@link FoundTabData.Sync}: updates the open Resource Collection JobBlock menu.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handleFoundTab(FoundTabData.Sync payload, IPayloadContext context) {
        receive(payload.containerId(), open -> open.tab(FoundTab.class).map(FoundTab::data), payload.tab());
    }

    /**
     * Client handler of {@link DeadTabData.Sync}: updates the open Mortuary menu.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handleDeadTab(DeadTabData.Sync payload, IPayloadContext context) {
        receive(payload.containerId(), open -> open.tab(DeadTab.class).map(DeadTab::data), payload.tab());
    }

    /**
     * Client handler of {@link PatternsTabData.Sync}: updates the open Producing JobBlock menu.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handlePatternTab(PatternsTabData.Sync payload, IPayloadContext context) {
        receive(payload.containerId(), open -> open.tab(PatternsTab.class).map(PatternsTab::data), payload.tab());
    }

    /**
     * Client handler of {@link StationTypesTabData.Sync}: updates the open JobBlock menu and which Patterns tabs it shows.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handleStationTypeTab(StationTypesTabData.Sync payload, IPayloadContext context) {
        // Only the first sync carries the needs of the Jobs; a later one keeps what the client has.
        StationTypesTabData[] merged = {payload.tab()};
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null && minecraft.player.containerMenu instanceof JobBlockMenu open) {
            open.tab(StationTypesTab.class).ifPresent(tab -> merged[0] = payload.tab().keepingNeedsOf(tab.data().get()));
        }
        receive(payload.containerId(), open -> open.tab(StationTypesTab.class).map(StationTypesTab::data), merged[0]);
    }

    /**
     * Client handler of {@link FuelTabData.Sync}: updates the fuel list of the open JobBlock menu.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handleFuelTab(FuelTabData.Sync payload, IPayloadContext context) {
        receive(payload.containerId(), open -> open.tab(FuelTab.class).map(FuelTab::data), payload.tab());
    }

    /**
     * Client handler of {@link BooksTabData.Sync}: updates the Books tab of the open JobBlock menu.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handleBooksTab(BooksTabData.Sync payload, IPayloadContext context) {
        receive(payload.containerId(), open -> open.tab(BooksTab.class).map(BooksTab::data), payload.tab());
    }

    /**
     * Client handler of {@link StudyMaterialsTabData.Sync}: updates the Materials tab of the open JobBlock menu.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handleStudyMaterialsTab(StudyMaterialsTabData.Sync payload, IPayloadContext context) {
        receive(payload.containerId(), open -> open.tab(StudyMaterialsTab.class).map(StudyMaterialsTab::data), payload.tab());
    }

    /**
     * Client handler of {@link WorkersTabData.Sync}: updates the Workers data of the open JobBlock menu.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handleWorkersTab(WorkersTabData.Sync payload, IPayloadContext context) {
        receive(payload.containerId(), open -> open.tab(WorkersTab.class).map(WorkersTab::data), payload.tab());
    }

    /**
     * Client handler of {@link MissionsTabData.Sync}: updates the missions of the open Mission Board menu.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handleMissionsTab(MissionsTabData.Sync payload, IPayloadContext context) {
        receive(payload.containerId(), open -> open.tab(MissionsTab.class).map(MissionsTab::data), payload.tab());
    }

    // ---------------------------------------------------------------- recipe viewers

    /**
     * The screen areas of the selected tab that take a dragged item (for JEI / REI ghost drag): the Clerk's active stock
     * slots on the Stock tab, or the pattern slots on a Patterns tab.
     *
     * @return target id → absolute area
     */
    @Override
    public Map<Integer, Rect2i> ghostTargets() {
        return menu.isReadOnly() ? Map.of() : activeView().ghostTargets();
    }

    @Override
    public int ghostTargetAt(double x, double y) {
        return menu.isReadOnly() ? -1 : activeView().ghostTargetAt(x, y);
    }

    @Override
    public boolean acceptGhost(int target, ItemStack stack) {
        return !menu.isReadOnly() && activeView().acceptGhost(target, stack);
    }

    /**
     * Fills a pattern from a recipe viewer's transfer button: the open pattern, else the first empty library slot. Only
     * recipes of a type the working Job follows can be transferred ("Not a recipe this Job follows").
     *
     * @param type       the recipe type of the recipe the viewer shows
     * @param recipe     the recipe the viewer shows
     * @param grid       the items it shows, row by row
     * @param doTransfer whether to transfer (false: only check)
     * @return the reason it cannot, empty if it can
     */
    public Optional<Component> transferPattern(RecipeType<?> type, Optional<ResourceKey<Recipe<?>>> recipe, List<ItemKey> grid, boolean doTransfer) {
        if (menu.isReadOnly()) {
            return Optional.of(Component.translatable(Ownership.REFUSED_KEY, menu.access().managedBy().orElse("?")));
        }
        for (JobBlockTabView view : distinct) {
            Optional<Optional<Component>> result = view.transfer(type, recipe, grid, doTransfer);
            if (result.isPresent()) {
                return result.get();
            }
        }
        return Optional.of(Component.translatable("civmod.gui.patterns.not_here"));
    }
}
