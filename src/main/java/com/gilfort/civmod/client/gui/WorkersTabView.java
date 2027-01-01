package com.gilfort.civmod.client.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.client.SettlerLook;
import com.gilfort.civmod.job.FishermanProfile;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.LumberjackProfile;
import com.gilfort.civmod.menu.WorkersTabData;
import com.gilfort.civmod.menu.JobBlockMenu;
import com.gilfort.civmod.menu.JobBlockTab;
import com.gilfort.civmod.menu.WorkersTab;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.GuardMode;
import com.gilfort.civmod.settlement.JobPlaces;
import com.gilfort.civmod.settlement.ToolPreference;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/**
 * The "Workers" tab of the {@link JobBlockScreen} (vault {@code Systems/GUI.md}, "Info becomes Workers"); the client
 * side of {@link WorkersTab}: per offered Job a line "Deliveryman 2/4" (the first one with today's biome, its effects on
 * hover) and its automatic assignment button on the right (coloured on, grey off); below it one row per settler with
 * head, name, "Lv 23" and ✕. A click on head or name opens the settler window; a settler on a mission is greyed with
 * "Away". The list scrolls (mouse wheel, scrollbar; {@link ListScroller}). Below it other tabs' views add their lines and
 * the toggle row ({@link JobBlockTabView#workersLines}, {@link JobBlockTabView#workersToggle}). Clicks on a settler row
 * name the settler ({@link WorkersTab.Worker}), not its place in the list.
 */
final class WorkersTabView implements JobBlockTabView {

    /** Top of the list (below the header line). */
    private static final int TOP = 18;
    private static final int ROW_HEIGHT = 18;
    private static final int LINE_HEIGHT = 11;
    /** Size of the automatic assignment icon and the ✕ button. */
    private static final int ICON = 16;
    /** Size of a settler's head. */
    private static final int HEAD = 12;
    /** Indent of the settler rows below their Job line. */
    private static final int INDENT = 4;
    private static final int BOTTOM_MARGIN = 6;
    /** Height of the toggle row (button and gap above it). */
    private static final int TOGGLE_HEIGHT = 24;
    private static final int BUTTON_HEIGHT = 20;
    /** Gap between the list and its scrollbar. */
    private static final int SCROLLBAR_GAP = 4;
    /** Colour of a greyed head (settler away or not loaded). */
    private static final int GREY_HEAD = 0xFF808080;
    /** The automatic assignment icon. */
    private static final ItemStack AUTO_ICON = new ItemStack(Items.REDSTONE);

    private final JobBlockScreen screen;
    private final JobBlockMenu menu;
    private final WorkersTab tab;
    private final ListScroller scroller;

    /**
     * A row of the list.
     *
     * @param line   the index of its Job line ({@link WorkersTabData#places()}), -1 for a worker without one
     * @param worker the index of its worker ({@link WorkersTabData#workers()}), -1 for the Job line itself
     */
    private record Row(int line, int worker) {
    }

    /**
     * @param screen the screen showing the tab
     * @param tab    the tab
     */
    WorkersTabView(JobBlockScreen screen, WorkersTab tab) {
        this.screen = screen;
        this.menu = screen.getMenu();
        this.tab = tab;
        this.scroller = new ListScroller(screen);
    }

    /** The server sent new Workers data: the ✕ buttons and toggles follow it. */
    @Override
    public void dataChanged() {
        screen.rebuild();
    }

    /** The overworld clock the server's absolute times (blessing end, return time) count in. */
    private static long clockNow() {
        return Minecraft.getInstance().level.getOverworldClockTime();
    }

    // ---------------------------------------------------------------- layout

    /** Whether the Lumberjack's leaf toggle is shown. */
    private boolean leavesToggle() {
        WorkersTabData info = menu.workers();
        return menu.getInfo().jobType().profile(LumberjackProfile.class).isPresent() && info.inSettlement();
    }

    /** Whether the Fisherman's treasure toggle is shown. */
    private boolean treasureToggle() {
        WorkersTabData info = menu.workers();
        return menu.getInfo().jobType().profile(FishermanProfile.class).isPresent() && info.inSettlement();
    }

    /** Whether the Clerk's "Auto supply" toggle is shown. */
    private boolean supplyToggle() {
        return menu.getInfo().jobType() == ModJobs.CLERK.get() && menu.workers().inSettlement();
    }

    /** Whether the Guard Post's mode button is shown. */
    private boolean guardModeToggle() {
        return menu.getInfo().jobType().category() == JobCategory.GUARD && menu.workers().inSettlement();
    }

    /** The toggle buttons of the bottom row: the leaf toggle, the treasure toggle, then the other views' toggles. */
    private List<WorkersToggle> toggles() {
        List<WorkersToggle> toggles = new ArrayList<>();
        if (leavesToggle()) {
            toggles.add(new WorkersToggle(Component.translatable(menu.workers().collectLeaves() ? "civmod.gui.job_block.leaves.on"
                    : "civmod.gui.job_block.leaves.off"), tab.leavesButtonId(!menu.workers().collectLeaves())));
        }
        if (treasureToggle()) {
            toggles.add(new WorkersToggle(Component.translatable(menu.workers().treasure() ? "civmod.gui.job_block.treasure.on"
                    : "civmod.gui.job_block.treasure.off"), tab.treasureButtonId(!menu.workers().treasure())));
        }
        if (supplyToggle()) {
            toggles.add(new WorkersToggle(Component.translatable(menu.workers().autoSupply() ? "civmod.gui.job_block.supply.on"
                    : "civmod.gui.job_block.supply.off"), tab.supplyButtonId(!menu.workers().autoSupply())));
            ToolPreference tool = menu.workers().toolPreference();
            toggles.add(new WorkersToggle(tool.buttonLabel(), tab.toolButtonId(tool.other()), menu.workers().autoSupply()));
        }
        if (guardModeToggle()) {
            GuardMode mode = menu.workers().guardMode();
            // One button that goes through the modes: a click asks for the next one.
            toggles.add(new WorkersToggle(mode.buttonLabel(), tab.guardModeButtonId(mode.next())));
        }
        screen.views().forEach(view -> view.workersToggle().ifPresent(toggles::add));
        return toggles;
    }

    /** The lines other views draw below the list. */
    private List<WorkersLine> footer() {
        List<WorkersLine> lines = new ArrayList<>();
        screen.views().forEach(view -> lines.addAll(view.workersLines()));
        long left = menu.workers().blessingLeft(clockNow());
        if (left > 0) {
            // In-game minutes: 1000 ticks are an hour.
            long minutes = Math.max(1L, left * 60L / 1000L);
            // Two lines, so the time left is not cut off by CivGui.fit.
            lines.add(new WorkersLine(Component.translatable("civmod.gui.job_block.blessing"), List.of()));
            lines.add(new WorkersLine(Component.translatable("civmod.gui.job_block.blessing_left", minutes / 60L, String.format("%02d", minutes % 60L)), List.of()));
        }
        return lines;
    }

    /** The rows: every Job line, then its workers; workers whose Job has no line last. */
    private static List<Row> rows(WorkersTabData info) {
        List<Row> rows = new ArrayList<>();
        List<WorkersTabData.Worker> workers = info.workers();
        boolean[] listed = new boolean[workers.size()];
        for (int line = 0; line < info.places().size(); line++) {
            rows.add(new Row(line, -1));
            for (int worker = 0; worker < workers.size(); worker++) {
                if (workers.get(worker).assignee().job() == info.places().get(line).job()) {
                    rows.add(new Row(line, worker));
                    listed[worker] = true;
                }
            }
        }
        for (int worker = 0; worker < workers.size(); worker++) {
            if (!listed[worker]) {
                rows.add(new Row(-1, worker));
            }
        }
        return rows;
    }

    /** Top of the footer lines (panel coordinates): above the toggle rows. */
    private int footerY() {
        return screen.panelHeight() - BOTTOM_MARGIN - toggles().size() * TOGGLE_HEIGHT - footer().size() * LINE_HEIGHT;
    }

    /** How many rows fit between the header and the lines and buttons below the list. */
    private int visible() {
        return Math.max(1, (footerY() - TOP) / ROW_HEIGHT);
    }

    private int maxOffset(List<Row> rows) {
        return Math.max(0, rows.size() - visible());
    }

    /** Right edge of the rows' content (panel coordinates): left of the scrollbar while the list scrolls. */
    private int right(List<Row> rows) {
        int right = screen.panelWidth() - CivGui.PADDING;
        return maxOffset(rows) > 0 ? right - CivGui.SCROLLBAR_WIDTH - SCROLLBAR_GAP : right;
    }

    /** Left edge of the scrollbar (panel coordinates). */
    private int scrollbarX() {
        return screen.panelWidth() - CivGui.PADDING - CivGui.SCROLLBAR_WIDTH;
    }

    /** Top of the row shown at position {@code shown} (panel coordinates). */
    private static int rowY(int shown) {
        return TOP + shown * ROW_HEIGHT;
    }

    // ---------------------------------------------------------------- widgets

    /** The ✕ buttons of the shown settler rows and the toggle row. */
    @Override
    public void init() {
        WorkersTabData info = menu.workers();
        List<Row> rows = rows(info);
        int first = scroller.offset(maxOffset(rows));
        int end = Math.min(rows.size(), first + visible());
        int x = screen.left() + right(rows) - ICON;
        for (int i = first; i < end; i++) {
            Row row = rows.get(i);
            if (row.worker() < 0) {
                continue;
            }
            UUID settler = info.workers().get(row.worker()).assignee().id();
            Button remove = screen.addWidget(tab.index(), Button.builder(Component.literal("✕"),
                    pressed -> ClientPacketDistributor.sendToServer(new WorkersTab.Worker(menu.containerId, settler, false))).bounds(x, screen.top() + rowY(i - first) + 1, ICON, ICON).build());
            remove.setTooltip(Tooltip.create(Component.translatable("civmod.gui.job_block.unassign")));
        }
        List<WorkersToggle> toggles = toggles();
        for (int i = 0; i < toggles.size(); i++) {
            WorkersToggle toggle = toggles.get(i);
            // One row per toggle, the first one on top.
            int y = screen.top() + screen.panelHeight() - BOTTOM_MARGIN - (toggles.size() - i) * TOGGLE_HEIGHT;
            screen.addWidget(tab.index(), Button.builder(toggle.label(), pressed -> screen.clickMenuButton(toggle.buttonId()))
                    .bounds(screen.left() + CivGui.PADDING, y + TOGGLE_HEIGHT - BUTTON_HEIGHT, screen.panelWidth() - 2 * CivGui.PADDING, BUTTON_HEIGHT)
                    .build()).active = toggle.active();
        }
    }

    @Override
    public List<Component> helpLines(JobBlockTab shown) {
        WorkersTabData info = menu.workers();
        List<Component> lines = new ArrayList<>();
        if (!info.workers().isEmpty()) {
            lines.add(Component.translatable("civmod.gui.job_block.help.open_settler"));
        }
        if (info.inSettlement() && !info.connected()) {
            lines.add(Component.translatable(info.nothingToReach() ? "civmod.gui.job_block.help.no_center" : "civmod.gui.job_block.help.connect"));
        }
        if (!info.inSettlement()) {
            lines.add(Component.translatable("civmod.gui.job_block.help.no_settlement"));
        }
        if (leavesToggle()) {
            lines.add(Component.translatable("civmod.gui.job_block.help.leaves"));
        }
        if (treasureToggle()) {
            lines.add(Component.translatable("civmod.gui.job_block.help.treasure"));
        }
        if (supplyToggle()) {
            lines.add(Component.translatable("civmod.gui.job_block.help.supply"));
            lines.add(Component.translatable("civmod.gui.job_block.help.tool"));
        }
        if (guardModeToggle()) {
            lines.add(Component.translatable("civmod.gui.job_block.help.guard_mode"));
        }
        if (menu.getInfo().jobType() == ModJobs.DELIVERYMAN.get()) {
            lines.add(Component.translatable("civmod.gui.job_block.help.worker_auto"));
        }
        // The biomes that change something for the Job, and that all others do not.
        lines.addAll(menu.getInfo().overview());
        return lines;
    }

    // ---------------------------------------------------------------- drawing

    /** What a row needs to draw itself: the graphics, the font, the label colour and the mouse. */
    private record Canvas(GuiGraphicsExtractor graphics, Font font, int color, int mouseX, int mouseY) {
    }

    @Override
    public void extractLabels(GuiGraphicsExtractor graphics, JobBlockTab shown, int mouseX, int mouseY) {
        Font font = screen.getFont();
        WorkersTabData info = menu.workers();
        int color = info.inSettlement() && info.connected() ? CivGui.LABEL_COLOR : CivGui.HINT_COLOR;
        List<Row> rows = rows(info);
        int max = maxOffset(rows);
        int first = scroller.offset(max);
        int end = Math.min(rows.size(), first + visible());
        int right = right(rows);
        Canvas canvas = new Canvas(graphics, font, color, mouseX, mouseY);
        scroller.extract(graphics, scrollbarX(), TOP, visible() * ROW_HEIGHT, max);
        for (int i = first; i < end; i++) {
            Row row = rows.get(i);
            int y = rowY(i - first);
            if (row.worker() < 0) {
                jobLine(canvas, info, row.line(), y, right);
            } else {
                workerRow(canvas, info.workers().get(row.worker()), y, right);
            }
        }
        int y = footerY() + 2;
        int width = screen.panelWidth() - 2 * CivGui.PADDING;
        for (WorkersLine line : footer()) {
            graphics.text(font, CivGui.fit(font, line.text(), width), CivGui.PADDING, y, color, false);
            if (!line.tooltip().isEmpty() && over(CivGui.PADDING, y, Math.min(width, font.width(line.text())), font.lineHeight, mouseX, mouseY)) {
                graphics.setComponentTooltipForNextFrame(font, line.tooltip(), mouseX, mouseY);
            }
            y += LINE_HEIGHT;
        }
    }

    /**
     * A Job line: "Deliveryman 2/4", the first one with today's biome ("· Jungle ★", its effects on hover); in a
     * settlement the automatic assignment icon on the right.
     */
    private void jobLine(Canvas canvas, WorkersTabData info, int index, int y, int right) {
        GuiGraphicsExtractor graphics = canvas.graphics();
        Font font = canvas.font();
        int color = canvas.color();
        int mouseX = canvas.mouseX();
        int mouseY = canvas.mouseY();
        JobPlaces.Line line = info.places().get(index);
        MutableComponent text = JobPickerScreen.label(line).copy();
        WorkersTabData.Biome biome = info.biome();
        boolean withBiome = index == 0 && biome.biome().isPresent();
        if (withBiome) {
            text.append(" · ").append(biome.biome().get());
            if (!biome.effects().isEmpty()) {
                text.append(" ").append(CivGui.STAR.copy().withColor(CivGui.STAR_COLOR & 0xFFFFFF));
            }
        }
        int width = right - CivGui.PADDING - (info.inSettlement() ? ICON + 2 : 0);
        Component shown = CivGui.fit(font, text, width);
        int textY = y + (ROW_HEIGHT - font.lineHeight) / 2 + 1;
        graphics.text(font, shown, CivGui.PADDING, textY, color, false);
        if (withBiome && over(CivGui.PADDING, textY, Math.min(width, font.width(shown)), font.lineHeight, mouseX, mouseY)) {
            List<Component> lines = new ArrayList<>();
            lines.add(biome.biome().get());
            lines.addAll(biome.effects());
            graphics.setComponentTooltipForNextFrame(font, lines, mouseX, mouseY);
        }
        if (!info.inSettlement()) {
            return;
        }
        int x = right - ICON;
        graphics.item(AUTO_ICON, x, y + 1);
        if (!line.auto()) {
            CivGui.slotInactive(graphics, x, y + 1);
        }
        if (over(x, y + 1, ICON, ICON, mouseX, mouseY)) {
            CivGui.slotHover(graphics, x, y + 1);
            graphics.setComponentTooltipForNextFrame(font, List.of(Component.translatable(line.auto()
                    ? "civmod.gui.job_block.auto_assign.on" : "civmod.gui.job_block.auto_assign.off")), mouseX, mouseY);
        }
    }

    /** A settler row: head, name and "Lv 23" (a settler away: greyed, "Away" with the mission on hover, or "In the Nether"). */
    private void workerRow(Canvas canvas, WorkersTabData.Worker worker, int y, int right) {
        GuiGraphicsExtractor graphics = canvas.graphics();
        Font font = canvas.font();
        int color = canvas.color();
        int mouseX = canvas.mouseX();
        int mouseY = canvas.mouseY();
        int x = CivGui.PADDING + INDENT;
        boolean grey = !worker.opensWindow();
        PlayerFaceExtractor.extractRenderState(graphics, SettlerLook.skin(Math.max(0, worker.skin())), x, y + (ROW_HEIGHT - HEAD) / 2, HEAD,
                grey ? GREY_HEAD : 0xFFFFFFFF);
        int textY = y + (ROW_HEIGHT - font.lineHeight) / 2 + 1;
        boolean deliveryman = isDeliveryman(worker);
        int levelRight = right - ICON - 4 - (deliveryman ? ICON + 2 : 0);
        Component level = worker.away().isPresent() ? worker.away().get().mission().isPresent()
                        ? Component.translatable("civmod.gui.job_block.worker.away") : JobStatus.IN_THE_NETHER.displayName()
                : worker.loaded() ? Component.translatable("civmod.gui.settler.level_short", worker.level()) : Component.empty();
        int levelX = levelRight - font.width(level);
        graphics.text(font, level, levelX, textY, worker.away().isPresent() ? CivGui.HINT_COLOR : color, false);
        int nameX = x + HEAD + 4;
        Component name = CivGui.fit(font, Component.literal(worker.assignee().name()), levelX - 4 - nameX);
        graphics.text(font, name, nameX, textY, grey ? CivGui.HINT_COLOR : color, false);
        if (deliveryman) {
            int autoX = autoX(right);
            graphics.item(AUTO_ICON, autoX, y + 1);
            if (!worker.auto()) {
                CivGui.slotInactive(graphics, autoX, y + 1);
            }
            if (over(autoX, y + 1, ICON, ICON, mouseX, mouseY)) {
                CivGui.slotHover(graphics, autoX, y + 1);
                graphics.setComponentTooltipForNextFrame(font, List.of(Component.translatable(worker.auto()
                        ? "civmod.gui.job_block.worker_auto.on" : "civmod.gui.job_block.worker_auto.off")), mouseX, mouseY);
            }
        }
        worker.away().ifPresent(away -> {
            if (away.mission().isPresent() && over(x, y, levelRight - x, ROW_HEIGHT, mouseX, mouseY)) {
                Identifier id = away.mission().get();
                Component mission = MissionRows.title(id, MissionRows.mission(id));
                graphics.setComponentTooltipForNextFrame(font, List.of(Component.translatable("civmod.gui.job_block.worker.away_tooltip", mission,
                        WorkersTabData.Worker.daysLeft(clockNow(), away.returnTime()))), mouseX, mouseY);
            }
        });
    }

    /** Whether the row is a loaded Deliveryman: only then its "Auto" switch is shown. */
    private static boolean isDeliveryman(WorkersTabData.Worker worker) {
        return worker.loaded() && worker.assignee().job() == ModJobs.DELIVERYMAN.get();
    }

    /** The left edge of the "Auto" icon of a Deliveryman row: next to the ✕ button. */
    private static int autoX(int right) {
        return right - 2 * ICON - 2;
    }

    /** Whether the mouse is over an area given in panel coordinates. */
    private boolean over(int x, int y, int width, int height, double mouseX, double mouseY) {
        double relX = mouseX - screen.left();
        double relY = mouseY - screen.top();
        return relX >= x && relX < x + width && relY >= y && relY < y + height;
    }

    // ---------------------------------------------------------------- input

    /**
     * A left click on an automatic assignment icon sets the wanted state, on a settler's head or name opens its window
     * (loaded settlers at home only); a click on the scrollbar drags it.
     */
    @Override
    public boolean mouseClicked(MouseButtonEvent event) {
        return click(event, ClickScope.ALL);
    }

    /** The scrollbar and the settler rows that open a window: a stranger looks at the workers and may open them. */
    @Override
    public boolean mouseClickedReadOnly(MouseButtonEvent event) {
        return click(event, ClickScope.VIEW_ONLY);
    }

    /** Which clicks of the list are taken. */
    private enum ClickScope {
        /** Every click, including the automatic assignment icons. */
        ALL,
        /** Only the clicks that change nothing but what the window shows. */
        VIEW_ONLY
    }

    private boolean click(MouseButtonEvent event, ClickScope scope) {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
            return false;
        }
        boolean changes = scope == ClickScope.ALL;
        WorkersTabData info = menu.workers();
        List<Row> rows = rows(info);
        int max = maxOffset(rows);
        int before = scroller.offset(max);
        if (scroller.press(event.x(), event.y(), scrollbarX(), TOP, visible() * ROW_HEIGHT, max)) {
            rebuildIfMoved(before, max);
            return true;
        }
        int end = Math.min(rows.size(), before + visible());
        int right = right(rows);
        for (int i = before; i < end; i++) {
            Row row = rows.get(i);
            int y = rowY(i - before);
            if (row.worker() < 0) {
                if (changes && info.inSettlement() && over(right - ICON, y + 1, ICON, ICON, event.x(), event.y())) {
                    JobPlaces.Line line = info.places().get(row.line());
                    ClientPacketDistributor.sendToServer(new WorkersTabData.Auto(menu.containerId, line.job(), !line.auto()));
                    screen.clickSound();
                    return true;
                }
            } else if (isDeliveryman(info.workers().get(row.worker())) && over(autoX(right), y + 1, ICON, ICON, event.x(), event.y())) {
                if (!changes) {
                    return false;
                }
                WorkersTabData.Worker worker = info.workers().get(row.worker());
                ClientPacketDistributor.sendToServer(new WorkersTab.WorkerAuto(menu.containerId, worker.assignee().id(), !worker.auto()));
                screen.clickSound();
                return true;
            } else if (info.workers().get(row.worker()).opensWindow()
                    && over(CivGui.PADDING + INDENT, y, right - ICON - 4 - CivGui.PADDING - INDENT, ROW_HEIGHT, event.x(), event.y())) {
                ClientPacketDistributor.sendToServer(new WorkersTab.Worker(menu.containerId, info.workers().get(row.worker()).assignee().id(), true));
                screen.clickSound();
                return true;
            }
        }
        return false;
    }

    /** Scrolls the list by one row per wheel step. */
    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        int max = maxOffset(rows(menu.workers()));
        int before = scroller.offset(max);
        if (!scroller.wheel(scrollY, max)) {
            return false;
        }
        rebuildIfMoved(before, max);
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event) {
        int max = maxOffset(rows(menu.workers()));
        int before = scroller.offset(max);
        if (!scroller.drag(event.y(), TOP, visible() * ROW_HEIGHT, max)) {
            return false;
        }
        rebuildIfMoved(before, max);
        return true;
    }

    @Override
    public boolean mouseReleased() {
        return scroller.release();
    }

    /** The ✕ buttons move with the list: rebuilt when the first row shown changed. */
    private void rebuildIfMoved(int before, int max) {
        if (scroller.offset(max) != before) {
            screen.rebuild();
        }
    }
}
