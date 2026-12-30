package com.gilfort.civmod.client.gui;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.job.JobBuffer;
import com.gilfort.civmod.job.ToolTexts;
import com.gilfort.civmod.menu.AdministratorMenu;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.menu.StorageTerminal;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.SettlerJobs;
import com.gilfort.civmod.settlement.TimeWindow;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Screen of a settler: Overview (name, status, settlement, dismiss when homeless), Jobs (priority list; "⇄" opens the
 * job switcher listing the other Jobs unlocked at that job's JobBlock), Inventory (tool belt, offhand, pockets, luxury), Needs
 * (per need tier, the tier the settler works in highlighted; scrolls when the list is longer than the window), Mission
 * (the one Mission Job, chosen from those the Mission Board offers; only for settlers with a Mission Job), Chronicle (the
 * settler's diary, {@link ChronicleTabView}), Recipes (a Clerk's list of producing JobBlocks, {@link RecipeTabView}) and one tab per job below the panel (status and buffer).
 */
public class SettlerScreen extends CivContainerScreen<SettlerMenu> implements GhostSlotScreen {

    private static final int ROW_HEIGHT = 22;
    /** Extra height of a Jobs tab row that shows the tool line. */
    private static final int TOOL_LINE = 10;
    private static final int BUFFER_Y = 78;
    private static final int LIMITED_COLOR = 0xFFD07000;
    private static final int EXP_BAR_Y = 56;
    private static final int EXP_BAR_WIDTH = 90;
    private static final Identifier EXP_BACKGROUND = Identifier.withDefaultNamespace("hud/experience_bar_background");
    private static final Identifier EXP_PROGRESS = Identifier.withDefaultNamespace("hud/experience_bar_progress");
    private static final int BUFFER_COLUMNS = 9;
    private static final int SMALL_BUTTON = 16;
    /** Distance of the top of the bottom button from the bottom edge of the window. */
    private static final int BOTTOM_BUTTON_OFFSET = 28;
    private static final int BOTTOM_BUTTON_HEIGHT = 20;
    private static final int FOOD_Y = 72;
    /** Gap between the label of a row (food, health) and its bar, in pixels. */
    private static final int LABEL_BAR_GAP = 4;
    /** Y of the health row: under the food row and its appetite line. */
    private static final int HEALTH_Y = 96;
    /** Distance of the severe injury line from the health row: under the bar. */
    private static final int SEVERE_LINE_OFFSET = 12;
    /** Y of the first family row (partner, or when a child grows up): under the severe injury line. */
    private static final int FAMILY_Y = 122;
    /** Distance between the family rows; the education level follows them. */
    private static final int FAMILY_LINE_HEIGHT = 12;
    /** Y of the first button of a job tab's research list. */
    private static final int RESEARCH_TOP = 34;
    /** Y of the job switcher's first Job button. */
    private static final int SWITCH_TOP = 34;
    private static final int SWITCH_ICON = 16;
    /** Y of the top of the "Try again" button on a job tab: in the row of the job name, right-aligned. */
    private static final int TRY_AGAIN_Y = 19;
    private static final int TRY_AGAIN_HEIGHT = 14;
    /** Space on both sides of the label of the "Try again" button. */
    private static final int TRY_AGAIN_MARGIN = 12;

    /** The job whose switcher the Jobs tab shows, -1 for the priority list. */
    private int switching = -1;
    /** The hours of a job, in place of the job list while open. */
    private final JobHoursView hours;
    /** The job whose tab shows the research list in place of the buffer, -1 for none. */
    private int researching = -1;
    private final StorageTabView storage;
    private final ChronicleTabView chronicle;
    private final NeedsTabView needs;
    private final RecipeTabView recipes;
    /** The "Manage settlement" button of the Overview tab, null without one: it only opens a window, so a stranger may press it. */
    @Nullable
    private Button administratorButton;
    /** The buttons that open and close a list: they only change what the window shows. */
    private final Set<AbstractWidget> viewButtons = new HashSet<>();

    /**
     * @param menu      the menu
     * @param inventory the player inventory
     * @param title     the title
     */
    public SettlerScreen(SettlerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, SettlerMenu.IMAGE_WIDTH, SettlerMenu.IMAGE_HEIGHT, List.of(
                new TabBar.Tab(Component.translatable("civmod.gui.settler.tab.storage"), new ItemStack(Items.BARREL)),
                new TabBar.Tab(Component.translatable("civmod.gui.settler.tab.overview"), new ItemStack(Items.PLAYER_HEAD)),
                new TabBar.Tab(Component.translatable("civmod.gui.settler.tab.jobs"), new ItemStack(Items.IRON_PICKAXE)),
                new TabBar.Tab(Component.translatable("civmod.gui.settler.tab.inventory"), new ItemStack(Items.CHEST)),
                new TabBar.Tab(Component.translatable("civmod.gui.settler.tab.needs"), new ItemStack(Items.BREAD)),
                new TabBar.Tab(Component.translatable("civmod.gui.settler.tab.mission"), new ItemStack(Items.MAP)),
                new TabBar.Tab(Component.translatable("civmod.gui.settler.tab.chronicle"), new ItemStack(Items.WRITABLE_BOOK)),
                new TabBar.Tab(Component.translatable("civmod.gui.settler.tab.recipes"), new ItemStack(Items.CRAFTING_TABLE))));
        this.storage = new StorageTabView(this, menu);
        this.hours = new JobHoursView(this, menu);
        this.chronicle = new ChronicleTabView(this, menu);
        this.needs = new NeedsTabView(this, menu);
        this.recipes = new RecipeTabView(this, menu);
    }

    /**
     * Client handler of {@link StorageTerminal.Sync}: updates the open settler window's Storage tab.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handleTerminal(StorageTerminal.Sync payload, IPayloadContext context) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || !(minecraft.player.containerMenu instanceof SettlerMenu open)) {
            return;
        }
        boolean shownChanged = payload.applyTo(open);
        if (minecraft.gui.screen() instanceof SettlerScreen screen && screen.menu == open) {
            screen.storage.dataChanged();
            if (shownChanged) {
                // The settler lost or got the Clerk job: the Storage tab goes or comes.
                screen.rebuildWidgets();
            }
        }
    }

    /** Client handler of {@link StorageTerminal.Ordered}: the order panel of the open settler window confirms it. */
    public static void handleOrdered(StorageTerminal.Ordered payload, IPayloadContext context) {
        if (Minecraft.getInstance().gui.screen() instanceof SettlerScreen screen && screen.menu.containerId == payload.containerId()) {
            screen.storage.ordered(payload);
        }
    }

    /** The full-width button at the bottom of the Overview tab (dismiss a settler, ask a visitor to stay longer, open the Administrator window). */
    private Button bottomButton(String labelKey, Button.OnPress onPress) {
        return bottomButton(Component.translatable(labelKey), onPress);
    }

    private Button bottomButton(Component label, Button.OnPress onPress) {
        return Button.builder(label, onPress)
                .bounds(leftPos + CivGui.PADDING, topPos + imageHeight - BOTTOM_BUTTON_OFFSET, imageWidth - 2 * CivGui.PADDING, BOTTOM_BUTTON_HEIGHT).build();
    }

    @Override
    protected void initContent() {
        storage.init(imageWidth);
        chronicle.init(imageWidth, imageHeight);
        needs.init(imageWidth, imageHeight);
        SettlerInfo info = menu.getInfo();
        administratorButton = null;
        viewButtons.clear();
        initOverviewButtons(info);
        List<SettlerJob> jobs = info.jobs();
        initTryAgain(info);
        initResearch(info);
        int right = leftPos + imageWidth - CivGui.PADDING;
        if (switching >= 0 && switching < jobs.size()) {
            initSwitcher(info, switching);
            return;
        }
        switching = -1;
        if (hours.shown()) {
            hours.init(leftPos, topPos, imageWidth);
            return;
        }
        hours.close();
        for (int i = 0; i < jobs.size(); i++) {
            initJobRow(info, i, right);
        }
    }

    private void initOverviewButtons(SettlerInfo info) {
        if (info.dismissable()) {
            addTabWidget(SettlerMenu.TAB_OVERVIEW, bottomButton("civmod.gui.settler.dismiss", button -> confirmDismiss()));
        }
        if (info.visiting() == SettlerInfo.Visiting.CAN_ASK) {
            addTabWidget(SettlerMenu.TAB_OVERVIEW, bottomButton("civmod.gui.settler.ask_stay", button -> clickButton(SettlerMenu.BUTTON_ASK_STAY)));
        }
        // A homeless settler and a visitor, who have the buttons above, hold no job.
        if (AdministratorMenu.holdsJob(info.jobs())) {
            // Only the server opens the window, so the click is not applied here.
            administratorButton = addTabWidget(SettlerMenu.TAB_OVERVIEW, bottomButton("civmod.gui.settler.administrator",
                    button -> minecraft.gameMode.handleInventoryButtonClick(menu.containerId, SettlerMenu.BUTTON_ADMINISTRATOR)));
        }
    }

    /** The buttons of one row of the Jobs tab, from the right edge of the panel. */
    private void initJobRow(SettlerInfo info, int index, int right) {
        List<SettlerJob> jobs = info.jobs();
        int y = topPos + 22 + rowOffset(info, index);
        if (state(info, index).filter(state -> !state.switchTo().isEmpty()).isPresent()) {
            Button change = addTabWidget(SettlerMenu.TAB_JOBS, Button.builder(Component.literal("⇄"), b -> {
                switching = index;
                rebuildWidgets();
            }).bounds(right - rowButtons(info, index) * (SMALL_BUTTON + 2) + 2, y, SMALL_BUTTON, SMALL_BUTTON).build());
            change.setTooltip(Tooltip.create(Component.translatable("civmod.gui.settler.job.switch")));
        }
        if (TimeWindow.allowedFor(jobs.get(index).jobType())) {
            hoursButton(jobs.get(index), index, right - 4 * SMALL_BUTTON - 6, y);
        }
        Button up = jobButton("▲", "civmod.gui.settler.job.up", SettlerJobs.MOVE_UP + index, right - 3 * SMALL_BUTTON - 4, y);
        up.active = index > 0;
        Button down = jobButton("▼", "civmod.gui.settler.job.down", SettlerJobs.MOVE_DOWN + index, right - 2 * SMALL_BUTTON - 2, y);
        down.active = index < jobs.size() - 1;
        jobButton("✕", "civmod.gui.settler.job.remove", SettlerJobs.REMOVE + index, right - SMALL_BUTTON, y);
    }

    /** The number of buttons of a Jobs tab row: up, down, remove, and the hours and the switcher where the job has them. */
    private static int rowButtons(SettlerInfo info, int index) {
        int buttons = 3;
        if (TimeWindow.allowedFor(info.jobs().get(index).jobType())) {
            buttons++;
        }
        if (state(info, index).filter(state -> !state.switchTo().isEmpty()).isPresent()) {
            buttons++;
        }
        return buttons;
    }

    private void hoursButton(SettlerJob job, int index, int x, int y) {
        Button button = addTabWidget(SettlerMenu.TAB_JOBS, Button.builder(Component.literal("⌚"), pressed -> hours.open(index))
                .bounds(x, y, SMALL_BUTTON, SMALL_BUTTON).build());
        Component name = Component.translatable("civmod.gui.settler.job.hours");
        button.setTooltip(Tooltip.create(job.window().<Component>map(window -> CommonComponents.optionNameValue(name, window.text()))
                .orElse(name)));
    }

    /** Adds a widget to the Jobs tab (for {@link JobHoursView}). */
    <T extends AbstractWidget> T addJobsWidget(T widget) {
        return addTabWidget(SettlerMenu.TAB_JOBS, widget);
    }

    void rebuild() {
        rebuildWidgets();
    }

    Player player() {
        return minecraft.player;
    }

    Font font() {
        return font;
    }

    /** The "Try again" button on the tab of every job that waits on something. */
    private void initTryAgain(SettlerInfo info) {
        Component label = Component.translatable("civmod.gui.settler.try_again");
        int width = minecraft.font.width(label) + TRY_AGAIN_MARGIN;
        for (int i = 0; i < Math.min(info.jobs().size(), SettlerMenu.MAX_JOB_TABS); i++) {
            int index = i;
            if (i != researching && waiting(info, i)) {
                addTabWidget(SettlerMenu.FIRST_JOB_TAB + i, Button.builder(label, b -> tryAgain(index))
                        .bounds(leftPos + imageWidth - CivGui.PADDING - width, topPos + TRY_AGAIN_Y, width, TRY_AGAIN_HEIGHT).build());
            }
        }
    }

    /**
     * The research of every job tab with improvements: a button at the bottom opens the list in place of the buffer, so it
     * fits however long the buffer of the job is.
     */
    private void initResearch(SettlerInfo info) {
        if (researching >= info.jobs().size()) {
            researching = -1;
        }
        for (int i = 0; i < Math.min(info.jobs().size(), SettlerMenu.MAX_JOB_TABS); i++) {
            Optional<SettlerInfo.JobState> state = state(info, i).filter(found -> !found.research().isEmpty());
            if (state.isEmpty()) {
                continue;
            }
            int index = i;
            int tab = SettlerMenu.FIRST_JOB_TAB + i;
            if (researching != i) {
                viewButtons.add(addTabWidget(tab, bottomButton(ResearchRows.openLabel(state.get()), button -> showResearch(index))));
                continue;
            }
            for (Button button : ResearchRows.buttons(menu.containerId, i, state.get(), leftPos + CivGui.PADDING,
                    topPos + RESEARCH_TOP, imageWidth - 2 * CivGui.PADDING)) {
                addTabWidget(tab, button);
            }
            viewButtons.add(addTabWidget(tab, bottomButton(CommonComponents.GUI_BACK, button -> showResearch(-1))));
        }
    }

    private void showResearch(int index) {
        researching = index;
        rebuildWidgets();
    }

    /** The click only goes to the server; the window shows the job state again when the server sends it. */
    private void tryAgain(int index) {
        ClientPacketDistributor.sendToServer(new SettlerMenu.TryAgain(menu.containerId, index));
    }

    /**
     * Client handler of {@link SettlerMenu.Refresh}: the open settler window shows the job state the server read.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handleRefresh(SettlerMenu.Refresh payload, IPayloadContext context) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null && minecraft.player.containerMenu instanceof SettlerMenu open && payload.applyTo(open)
                && minecraft.gui.screen() instanceof SettlerScreen screen && screen.menu == open) {
            screen.rebuildWidgets();
        }
    }

    /** The height of a Jobs tab row: a Job with tool progression has one more line. */
    private static int rowHeight(SettlerInfo info, int index) {
        return ROW_HEIGHT + (toolBand(info, index) > 0 ? TOOL_LINE : 0);
    }

    /** The distance of a Jobs tab row from the first one. */
    private static int rowOffset(SettlerInfo info, int index) {
        int offset = 0;
        for (int i = 0; i < index; i++) {
            offset += rowHeight(info, i);
        }
        return offset;
    }

    private static int toolBand(SettlerInfo info, int index) {
        return index < info.jobStates().size() ? info.jobStates().get(index).toolBand() : 0;
    }

    /** The job switcher in the Jobs tab: one button per Job unlocked at the job's JobBlock, and Cancel. */
    private void initSwitcher(SettlerInfo info, int index) {
        List<Job> options = state(info, index).map(SettlerInfo.JobState::switchTo).orElse(List.of());
        int x = leftPos + CivGui.PADDING + SWITCH_ICON + 4;
        int width = imageWidth - 2 * CivGui.PADDING - SWITCH_ICON - 4;
        for (int i = 0; i < options.size(); i++) {
            Job job = options.get(i);
            addTabWidget(SettlerMenu.TAB_JOBS, Button.builder(job.displayName(), b -> switchTo(index, job))
                    .bounds(x, topPos + SWITCH_TOP + i * ROW_HEIGHT, width, 20).build());
        }
        addTabWidget(SettlerMenu.TAB_JOBS, Button.builder(CommonComponents.GUI_CANCEL, b -> {
            switching = -1;
            rebuildWidgets();
        }).bounds(x, topPos + SWITCH_TOP + options.size() * ROW_HEIGHT, width, 20).build());
    }

    private void switchTo(int index, Job job) {
        if (menu.switchJob(minecraft.player, index, job)) {
            ClientPacketDistributor.sendToServer(new SettlerMenu.SwitchJob(menu.containerId, index, job));
        }
        switching = -1;
        rebuildWidgets();
    }

    private Button jobButton(String label, String tooltip, int buttonId, int x, int y) {
        Button button = addTabWidget(SettlerMenu.TAB_JOBS, Button.builder(Component.literal(label), b -> clickButton(buttonId))
                .bounds(x, y, SMALL_BUTTON, SMALL_BUTTON).build());
        button.setTooltip(Tooltip.create(Component.translatable(tooltip)));
        return button;
    }

    private void clickButton(int buttonId) {
        menu.clickMenuButton(minecraft.player, buttonId);
        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
        rebuildWidgets();
    }

    private void confirmDismiss() {
        minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, SettlerMenu.BUTTON_DISMISS);
            } else {
                minecraft.gui.setScreen(this);
            }
        }, Component.translatable("civmod.gui.settler.dismiss.title", menu.getInfo().person().name()),
                Component.translatable("civmod.gui.settler.dismiss.message")));
    }

    @Override
    protected void extractTabLabels(GuiGraphicsExtractor graphics, int tab, int mouseX, int mouseY) {
        SettlerInfo info = menu.getInfo();
        switch (tab) {
            case SettlerMenu.TAB_STORAGE -> storage.extractLabels(graphics, mouseX, mouseY);
            case SettlerMenu.TAB_OVERVIEW -> {
                graphics.text(font, Component.translatable("civmod.gui.settler.name", info.person().name()), CivGui.PADDING, 22, CivGui.LABEL_COLOR, false);
                graphics.text(font, CivGui.fit(font, Component.translatable("civmod.gui.settler.status", info.status()), imageWidth - 2 * CivGui.PADDING),
                        CivGui.PADDING, 34, CivGui.LABEL_COLOR, false);
                Component settlement = info.homeless() ? Component.translatable("civmod.gui.settler.no_settlement") : info.settlementName();
                graphics.text(font, Component.translatable("civmod.gui.settler.settlement", settlement), CivGui.PADDING, 46, CivGui.LABEL_COLOR, false);
                if (!info.homeless()) {
                    graphics.text(font, Component.translatable("civmod.gui.settler.bed", info.bed()), CivGui.PADDING, 58, CivGui.LABEL_COLOR, false);
                }
                graphics.text(font, Component.translatable("civmod.gui.settler.food"), CivGui.PADDING, FOOD_Y, CivGui.LABEL_COLOR, false);
                graphics.text(font, Component.translatable(SettlerFood.appetiteKey(info.food().appetite())), CivGui.PADDING, FOOD_Y + 12,
                        CivGui.HINT_COLOR, false);
                Component xp = Component.translatable("civmod.gui.settler.xp", info.xp());
                int xpX = imageWidth - CivGui.PADDING - font.width(xp);
                graphics.text(font, xp, xpX, FOOD_Y, CivGui.NEED_MET_COLOR, false);
                if (mouseX >= leftPos + xpX && mouseX < leftPos + xpX + font.width(xp) && mouseY >= topPos + FOOD_Y && mouseY < topPos + FOOD_Y + font.lineHeight) {
                    graphics.setTooltipForNextFrame(font, Component.translatable("civmod.gui.settler.xp.tooltip"), mouseX, mouseY);
                }
                extractHealthLabels(graphics, info.health(), mouseX, mouseY);
                extractFamilyLabels(graphics, info.person(), mouseX, mouseY);
            }
            case SettlerMenu.TAB_JOBS -> {
                if (switching >= 0 && switching < info.jobs().size()) {
                    graphics.text(font, CivGui.fit(font, Component.translatable("civmod.gui.settler.switch.title",
                            info.jobs().get(switching).jobType().displayName()), imageWidth - 2 * CivGui.PADDING), CivGui.PADDING, 22,
                            CivGui.LABEL_COLOR, false);
                    List<Job> options = state(info, switching).map(SettlerInfo.JobState::switchTo).orElse(List.of());
                    for (int i = 0; i < options.size(); i++) {
                        graphics.item(options.get(i).icon(), CivGui.PADDING, SWITCH_TOP + i * ROW_HEIGHT + 2);
                    }
                    return;
                }
                if (hours.shown()) {
                    hours.extractLabels(graphics, imageWidth);
                    return;
                }
                int y = 24;
                for (int i = 0; i < info.jobs().size(); i++) {
                    SettlerJob job = info.jobs().get(i);
                    int rowY = y - 2;
                    graphics.text(font, job.jobType().displayName(), CivGui.PADDING, rowY, CivGui.LABEL_COLOR, false);
                    int levelX = CivGui.PADDING + font.width(job.jobType().displayName()) + 4;
                    int buttons = rowButtons(info, i) * (SMALL_BUTTON + 2);
                    state(info, i).ifPresent(state -> {
                        graphics.text(font, Component.translatable("civmod.gui.settler.level_short", state.skill().level()), levelX, rowY,
                                state.skill().limited() ? LIMITED_COLOR : CivGui.HINT_COLOR, false);
                        graphics.text(font, CivGui.fit(font, state.text(), imageWidth - 2 * CivGui.PADDING - buttons), CivGui.PADDING,
                                rowY + 10, CivGui.HINT_COLOR, false);
                        if (state.toolBand() > 0) {
                            int width = imageWidth - 2 * CivGui.PADDING;
                            graphics.text(font, CivGui.fit(font, ToolTexts.line(state.toolBand()), width), CivGui.PADDING, rowY + 20,
                                    CivGui.HINT_COLOR, false);
                            if (mouseX >= leftPos + CivGui.PADDING && mouseX < leftPos + CivGui.PADDING + width && mouseY >= topPos + rowY + 20
                                    && mouseY < topPos + rowY + 20 + font.lineHeight) {
                                CivGui.tooltip(graphics, font, ToolTexts.lineTooltip(), mouseX, mouseY);
                            }
                        }
                    });
                    y += rowHeight(info, i);
                }
                graphics.text(font, CivGui.fit(font, info.jobsFooter(), imageWidth - 2 * CivGui.PADDING), CivGui.PADDING, y, CivGui.HINT_COLOR,
                        false);
            }
            case SettlerMenu.TAB_INVENTORY -> {
                graphics.text(font, Component.translatable("civmod.gui.settler.tools"), CivGui.PADDING, SettlerMenu.BELT_Y - 10, CivGui.LABEL_COLOR, false);
                graphics.text(font, Component.translatable("civmod.gui.settler.offhand"), SettlerMenu.OFFHAND_X, SettlerMenu.BELT_Y - 10,
                        CivGui.LABEL_COLOR, false);
                graphics.text(font, Component.translatable("civmod.gui.settler.pockets"), CivGui.PADDING, SettlerMenu.POCKETS_Y - 10,
                        CivGui.LABEL_COLOR, false);
                graphics.text(font, Component.translatable("civmod.gui.settler.luxury"), CivGui.PADDING, SettlerMenu.LUXURY_Y - 10,
                        CivGui.LABEL_COLOR, false);
            }
            case SettlerMenu.TAB_NEEDS -> needs.extractLabels(graphics, font, leftPos, topPos, mouseX, mouseY);
            case SettlerMenu.TAB_MISSION -> extractMissionTab(graphics, info);
            case SettlerMenu.TAB_CHRONICLE -> chronicle.extractLabels(graphics);
            case SettlerMenu.TAB_RECIPES -> recipes.extractLabels(graphics, mouseX, mouseY);
            default -> extractJobTab(graphics, info, tab - SettlerMenu.FIRST_JOB_TAB, mouseX, mouseY);
        }
    }

    private void extractMissionTab(GuiGraphicsExtractor graphics, SettlerInfo info) {
        java.util.Optional<SettlerJob> missionJob = info.missionJob();
        if (missionJob.isEmpty()) {
            // The tab is hidden without a Mission Job.
            return;
        }
        graphics.text(font, Component.translatable("civmod.gui.settler.mission.job", missionJob.get().jobType().displayName()), CivGui.PADDING, 22,
                CivGui.LABEL_COLOR, false);
        graphics.text(font, Component.translatable("civmod.gui.settler.mission.board", missionJob.get().jobBlock().toShortString()), CivGui.PADDING,
                34, CivGui.LABEL_COLOR, false);
        Component mission = info.mission().getString().isEmpty() ? Component.translatable("civmod.gui.settler.mission.no_mission") : info.mission();
        graphics.text(font, CivGui.fit(font, mission, imageWidth - 2 * CivGui.PADDING), CivGui.PADDING, 46, CivGui.HINT_COLOR, false);
    }

    private static java.util.Optional<SettlerInfo.JobState> state(SettlerInfo info, int index) {
        return index >= 0 && index < info.jobStates().size() ? java.util.Optional.of(info.jobStates().get(index)) : java.util.Optional.empty();
    }

    /** Whether the job at the index waits on something, so the tab offers "Try again". */
    private static boolean waiting(SettlerInfo info, int index) {
        return state(info, index).filter(state -> state.status().isWaiting()).isPresent();
    }

    private boolean onStorageTab() {
        return menu.getActiveTab() == SettlerMenu.TAB_STORAGE;
    }

    /** On a tab change the Needs list and the diary go back to the top, and the order panel closes. */
    @Override
    protected void onTabChanged(int tab) {
        needs.reset();
        chronicle.reset();
        recipes.reset();
        storage.closeOrders();
    }

    @Override
    public Map<Integer, Rect2i> ghostTargets() {
        return onStorageTab() ? storage.ghostTargets() : Map.of();
    }

    @Override
    public boolean acceptGhost(int target, ItemStack stack) {
        return onStorageTab() && storage.acceptGhost(target, stack);
    }

    /**
     * @return the strip with the sort and the order button outside the panel's left edge (absolute), empty while another
     *         tab is shown; the recipe viewers keep their overlays off it
     */
    public Optional<Rect2i> buttonStrip() {
        return onStorageTab() ? Optional.of(storage.strip()) : Optional.empty();
    }

    @Override
    protected void extractBehindPanel(GuiGraphicsExtractor graphics, int tab) {
        if (onStorageTab()) {
            storage.extractStrip(graphics);
        }
    }

    /** The strip is part of the window: a click on it never counts as a click outside, which would drop the cursor item. */
    @Override
    protected boolean hasClickedOutside(double mouseX, double mouseY, int left, int top) {
        return !(onStorageTab() && storage.overStrip(mouseX, mouseY)) && super.hasClickedOutside(mouseX, mouseY, left, top);
    }

    /** The Storage tab's search field takes the whole top row, so the settler's name stays on the other tabs. */
    @Override
    protected void extractTitle(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (!onStorageTab()) {
            super.extractTitle(graphics, mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return onStorageTab() && storage.mouseClicked(event)
                || chronicle.mouseClicked(event)
                || needs.mouseClicked(event)
                || recipes.mouseClicked(event)
                || super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        return onStorageTab() && storage.mouseScrolled(scrollY)
                || chronicle.mouseScrolled(scrollY)
                || needs.mouseScrolled(scrollY)
                || recipes.mouseScrolled(scrollY)
                || super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return onStorageTab() && storage.mouseDragged(event)
                || chronicle.mouseDragged(event)
                || needs.mouseDragged(event)
                || recipes.mouseDragged(event)
                || super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        return storage.mouseReleased() || chronicle.mouseReleased() || needs.mouseReleased() || recipes.mouseReleased()
                || super.mouseReleased(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        return onStorageTab() && storage.keyPressed(event) || super.keyPressed(event);
    }

    /**
     * A stranger still searches and sorts the Storage tab and opens the research list (all only change what the window shows)
     * and opens the Administrator window, which is read-only for him as well.
     */
    @Override
    protected boolean greyedWhenReadOnly(AbstractWidget widget) {
        return widget != administratorButton && !viewButtons.contains(widget) && !storage.onlyLooks(widget);
    }

    /** The Storage tab's grid takes clicks that take and store items, so a stranger's window greys it out. */
    @Override
    protected List<Rect2i> readOnlyAreas() {
        return onStorageTab() ? List.of(storage.grid()) : List.of();
    }

    @Override
    protected List<Component> helpLines(int tab) {
        if (tab == SettlerMenu.TAB_OVERVIEW && menu.getInfo().visiting() != SettlerInfo.Visiting.NO) {
            return List.of(Component.translatable("civmod.gui.settler.help.chronicle"), Component.translatable("civmod.gui.settler.help.visitor_hire"));
        }
        if (tab == SettlerMenu.TAB_STORAGE) {
            return storage.helpLines();
        }
        if (tab >= SettlerMenu.FIRST_JOB_TAB) {
            Component cap = Component.translatable("civmod.gui.settler.help.cap");
            List<Component> lines = new ArrayList<>(List.of(cap));
            if (waiting(menu.getInfo(), tab - SettlerMenu.FIRST_JOB_TAB)) {
                lines.add(Component.translatable("civmod.gui.settler.help.try_again"));
            }
            if (state(menu.getInfo(), tab - SettlerMenu.FIRST_JOB_TAB).filter(state -> !state.research().isEmpty()).isPresent()) {
                lines.add(Component.translatable("civmod.gui.settler.help.research"));
            }
            return lines;
        }
        if (tab == SettlerMenu.TAB_INVENTORY) {
            return List.of(Component.translatable("civmod.gui.settler.help.luxury"));
        }
        if (tab == SettlerMenu.TAB_JOBS) {
            return List.of(Component.translatable("civmod.gui.settler.help.switch"), Component.translatable("civmod.gui.settler.help.hours"));
        }
        if (tab == SettlerMenu.TAB_NEEDS) {
            return List.of(Component.translatable("civmod.gui.settler.help.needs"), Component.translatable("civmod.gui.settler.help.clothing"));
        }
        if (tab == SettlerMenu.TAB_RECIPES) {
            return List.of(Component.translatable("civmod.gui.recipes.help.open"));
        }
        if (tab == SettlerMenu.TAB_CHRONICLE) {
            return List.of(Component.translatable("civmod.gui.settler.help.chronicle"));
        }
        return List.of();
    }

    /** The Storage tab only for Clerks, the Recipes tab only with the Recipe Upgrade, the Mission tab only for settlers with a Mission Job (linked to a Mission Board). */
    @Override
    protected boolean isTabShown(int tab) {
        if (tab == SettlerMenu.TAB_STORAGE) {
            return menu.terminal().available();
        }
        if (tab == SettlerMenu.TAB_RECIPES) {
            return menu.recipes().available();
        }
        return tab != SettlerMenu.TAB_MISSION || menu.getInfo().missionJob().isPresent();
    }

    @Override
    protected List<TabBar.Tab> bottomTabs() {
        return menu.getInfo().jobs().stream().limit(SettlerMenu.MAX_JOB_TABS)
                .map(job -> new TabBar.Tab(job.jobType().displayName(), job.jobType().icon())).toList();
    }

    /**
     * The rows under the health bar: partner or the days until a child grows up, a child's parents, then the education level
     * with the natural disposition as its mouse-over.
     */
    private void extractFamilyLabels(GuiGraphicsExtractor graphics, SettlerInfo.Person person, int mouseX, int mouseY) {
        List<Component> lines = new ArrayList<>();
        // A child has no partner: both lines use the same place.
        person.growingUp()
                .or(() -> person.partner().<Component>map(partner -> Component.translatable("civmod.gui.settler.partner", partner)))
                .ifPresent(lines::add);
        lines.addAll(person.parentLines());
        person.educationLine().ifPresent(lines::add);
        int width = imageWidth - 2 * CivGui.PADDING;
        for (int i = 0; i < lines.size(); i++) {
            graphics.text(font, CivGui.fit(font, lines.get(i), width), CivGui.PADDING, FAMILY_Y + i * FAMILY_LINE_HEIGHT,
                    CivGui.LABEL_COLOR, false);
        }
        int educationY = topPos + FAMILY_Y + (lines.size() - 1) * FAMILY_LINE_HEIGHT;
        int left = leftPos + CivGui.PADDING;
        boolean overEducation = person.educationLine().map(line -> mouseX >= left && mouseX < left + Math.min(width, font.width(line))
                && mouseY >= educationY && mouseY < educationY + font.lineHeight).orElse(false);
        if (overEducation) {
            person.dispositionTooltip().ifPresent(tooltip -> graphics.setTooltipForNextFrame(font, tooltip, mouseX, mouseY));
        }
    }

    /** The label of the health row; its bar and a tooltip with the exact numbers follow it. */
    private void extractHealthLabels(GuiGraphicsExtractor graphics, SettlerInfo.HealthInfo health, int mouseX, int mouseY) {
        graphics.text(font, Component.translatable("civmod.gui.settler.health"), CivGui.PADDING, HEALTH_Y, CivGui.LABEL_COLOR, false);
        int barX = leftPos + healthBarX();
        boolean overBar = mouseX >= barX && mouseX < barX + CivGui.healthBarWidth(health.maxHealth())
                && mouseY >= topPos + HEALTH_Y - 1 && mouseY < topPos + HEALTH_Y + font.lineHeight;
        if (overBar) {
            graphics.setTooltipForNextFrame(font, Component.translatable("civmod.gui.settler.health.tooltip",
                    shown(health.health()), shown(health.maxHealth())), mouseX, mouseY);
        }
        if (health.severe()) {
            graphics.text(font, CivGui.fit(font, Component.translatable("civmod.gui.settler.health.severe"), imageWidth - 2 * CivGui.PADDING),
                    CivGui.PADDING, HEALTH_Y + SEVERE_LINE_OFFSET, CivGui.ERROR_COLOR, false);
        }
    }

    /** A health value for the tooltip: no decimals for a whole number, one for a half. */
    private static String shown(float value) {
        return value == Math.floor(value) ? Integer.toString((int) value) : String.format(java.util.Locale.ROOT, "%.1f", value);
    }

    /** The left edge of the health bar relative to the window: after the label of the row. */
    private int healthBarX() {
        return CivGui.PADDING + font.width(Component.translatable("civmod.gui.settler.health")) + LABEL_BAR_GAP;
    }

    @Override
    protected void extractTabBackground(GuiGraphicsExtractor graphics, int tab, int mouseX, int mouseY) {
        if (tab == SettlerMenu.TAB_STORAGE) {
            storage.extractBackground(graphics);
        }
        if (tab == SettlerMenu.TAB_OVERVIEW) {
            int x = leftPos + CivGui.PADDING + font.width(Component.translatable("civmod.gui.settler.food")) + LABEL_BAR_GAP;
            CivGui.foodBar(graphics, x, topPos + FOOD_Y - 1, menu.getInfo().food().level(), menu.getInfo().food().saturation());
            CivGui.healthBar(graphics, leftPos + healthBarX(), topPos + HEALTH_Y - 1, menu.getInfo().health().health(),
                    menu.getInfo().health().maxHealth());
        }
        if (tab == SettlerMenu.TAB_NEEDS) {
            needs.extractBackground(graphics, leftPos, topPos);
        }
        if (tab >= SettlerMenu.FIRST_JOB_TAB && tab - SettlerMenu.FIRST_JOB_TAB != researching) {
            state(menu.getInfo(), tab - SettlerMenu.FIRST_JOB_TAB).ifPresent(state -> {
                SettlerInfo.SkillInfo skill = state.skill();
                if (!skill.atCap()) {
                    int x = leftPos + CivGui.PADDING;
                    int y = topPos + EXP_BAR_Y;
                    graphics.blitSprite(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, EXP_BACKGROUND, x, y, EXP_BAR_WIDTH, 5);
                    int filled = Math.round(EXP_BAR_WIDTH * Math.min(1.0F, skill.exp() / (float) Math.max(1, skill.needed())));
                    if (filled > 0) {
                        graphics.enableScissor(x, y, x + filled, y + 5);
                        graphics.blitSprite(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, EXP_PROGRESS, x, y, EXP_BAR_WIDTH, 5);
                        graphics.disableScissor();
                    }
                }
            });
            int slots = state(menu.getInfo(), tab - SettlerMenu.FIRST_JOB_TAB).map(state -> state.carry() > 0 ? state.carry() : 18).orElse(18);
            for (int i = 0; i < slots; i++) {
                CivGui.slot(graphics, leftPos + CivGui.PADDING + (i % BUFFER_COLUMNS) * 18, topPos + BUFFER_Y + (i / BUFFER_COLUMNS) * 18);
            }
        }
    }

    private void extractJobTab(GuiGraphicsExtractor graphics, SettlerInfo info, int index, int mouseX, int mouseY) {
        if (index < 0 || index >= info.jobs().size()) {
            return;
        }
        SettlerJob job = info.jobs().get(index);
        if (index == researching) {
            graphics.text(font, Component.translatable("civmod.gui.settler.research.title", job.jobType().displayName()),
                    CivGui.PADDING, 22, CivGui.LABEL_COLOR, false);
            return;
        }
        graphics.text(font, job.jobType().displayName(), CivGui.PADDING, 22, CivGui.LABEL_COLOR, false);
        state(info, index).ifPresent(state -> {
            graphics.text(font, CivGui.fit(font, Component.translatable("civmod.gui.settler.status", state.text()),
                    imageWidth - 2 * CivGui.PADDING), CivGui.PADDING, 34, CivGui.LABEL_COLOR, false);
            SettlerInfo.SkillInfo skill = state.skill();
            if (skill.limited()) {
                graphics.text(font, CivGui.fit(font, Component.translatable(skill.limitedByNeeds() ? "civmod.gui.settler.limited_needs" : "civmod.gui.settler.limited", skill.level(), skill.effective()),
                        imageWidth - 2 * CivGui.PADDING), CivGui.PADDING, 45, LIMITED_COLOR, false);
            } else if (skill.atCap()) {
                graphics.text(font, Component.translatable("civmod.gui.settler.level", skill.level()), CivGui.PADDING, 45, CivGui.LABEL_COLOR, false);
                graphics.text(font, CivGui.fit(font, Component.translatable("civmod.gui.settler.max_level"), imageWidth - 2 * CivGui.PADDING),
                        CivGui.PADDING, EXP_BAR_Y - 1, LIMITED_COLOR, false);
            } else {
                graphics.text(font, Component.translatable("civmod.gui.settler.level", skill.level()), CivGui.PADDING, 45, CivGui.LABEL_COLOR, false);
            }
            if (!skill.atCap()) {
                graphics.text(font, Component.translatable("civmod.gui.settler.exp", skill.exp(), skill.needed()), CivGui.PADDING + EXP_BAR_WIDTH + 4,
                        EXP_BAR_Y - 1, CivGui.HINT_COLOR, false);
            }
            // A Deliveryman's carry inventory counts stacks, like a player's.
            Component load = state.carry() > 0 ? Component.translatable("civmod.gui.settler.carrying", state.preview().size(), state.carry())
                    : Component.translatable("civmod.gui.settler.buffer", state.buffered(), JobBuffer.CAPACITY);
            graphics.text(font, load, CivGui.PADDING, BUFFER_Y - 10, CivGui.LABEL_COLOR, false);
            for (int i = 0; i < state.preview().size(); i++) {
                ItemStack stack = state.preview().get(i);
                int x = CivGui.PADDING + (i % BUFFER_COLUMNS) * 18;
                int y = BUFFER_Y + (i / BUFFER_COLUMNS) * 18;
                graphics.item(stack, x, y);
                graphics.itemDecorations(font, stack, x, y);
                if (mouseX >= leftPos + x && mouseX < leftPos + x + 16 && mouseY >= topPos + y && mouseY < topPos + y + 16) {
                    graphics.setTooltipForNextFrame(font, stack, mouseX, mouseY);
                }
            }
        });
    }
}
