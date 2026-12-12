package com.gilfort.civmod.client.gui;

import java.util.List;

import com.gilfort.civmod.menu.DeadTab;
import com.gilfort.civmod.menu.DeadTabData;
import com.gilfort.civmod.menu.JobBlockTab;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * The Mortuary's "Dead" tab of the {@link JobBlockScreen} (vault {@code Jobs/Undertaker.md}); the client side of
 * {@link DeadTab}: one two-line row per dead settler in an inset list, the oldest death first. The first line has the name
 * and, on the right, the days left; the second the place. The list scrolls (mouse wheel, scrollbar); nothing is clicked.
 */
final class DeadTabView implements JobBlockTabView {

    /** Top of the list inset (panel coordinates). */
    private static final int LIST_Y = 34;
    /** Top of the line that counts the dead (panel coordinates). */
    private static final int COUNT_Y = 22;
    /** Height of a row: two lines of text and a gap. */
    private static final int ROW_HEIGHT = 22;
    /** Gap between a row's two lines. */
    private static final int LINE_GAP = 2;
    /** Gap between the rows and the scrollbar. */
    private static final int SCROLLBAR_GAP = 2;
    /** Gap between the name and the days left. */
    private static final int NAME_GAP = 4;

    private final JobBlockScreen screen;
    private final DeadTab dead;
    private final ListScroller scroller;

    /**
     * @param screen the screen showing the tab
     * @param tab    the tab
     */
    DeadTabView(JobBlockScreen screen, DeadTab tab) {
        this.screen = screen;
        this.dead = tab;
        this.scroller = new ListScroller(screen);
    }

    private List<DeadTabData.Row> rows() {
        return dead.data().get().dead();
    }

    /** Top of the first row (panel coordinates). */
    private static int rowsY() {
        return LIST_Y + CivGui.INSET_PADDING;
    }

    /** How many rows fit the inset. */
    private int visible() {
        return Math.max(1, (screen.panelHeight() - CivGui.PADDING - rowsY() - CivGui.INSET_PADDING) / ROW_HEIGHT);
    }

    private int maxOffset() {
        return Math.max(0, rows().size() - visible());
    }

    /** Left edge of the scrollbar (panel coordinates): inside the inset's right edge. */
    private int scrollbarX() {
        return screen.panelWidth() - CivGui.PADDING - CivGui.INSET_PADDING - CivGui.SCROLLBAR_WIDTH;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, JobBlockTab shown) {
        CivGui.inset(graphics, screen.left() + CivGui.PADDING, screen.top() + LIST_Y, screen.panelWidth() - 2 * CivGui.PADDING,
                screen.panelHeight() - LIST_Y - CivGui.PADDING);
    }

    @Override
    public void onTabChanged() {
        scroller.release();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event) {
        return event.button() == InputConstants.MOUSE_BUTTON_LEFT
                && scroller.press(event.x(), event.y(), scrollbarX(), rowsY(), visible() * ROW_HEIGHT, maxOffset());
    }

    /** The tab's only click is the scrollbar. */
    @Override
    public boolean mouseClickedReadOnly(MouseButtonEvent event) {
        return mouseClicked(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        return scroller.wheel(scrollY, maxOffset());
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event) {
        return scroller.drag(event.y(), rowsY(), visible() * ROW_HEIGHT, maxOffset());
    }

    @Override
    public boolean mouseReleased() {
        return scroller.release();
    }

    @Override
    public List<Component> helpLines(JobBlockTab shown) {
        return List.of(Component.translatable("civmod.gui.dead.help.what"), Component.translatable("civmod.gui.dead.help.days_left"));
    }

    /**
     * @param days the days the window of a dead settler still runs
     * @return the text for it: "last day" for the final one, else the count
     */
    static Component daysLeft(int days) {
        return days == 1 ? Component.translatable("civmod.gui.dead.last_day") : Component.translatable("civmod.gui.dead.days_left", days);
    }

    private static Component place(DeadTabData.Row row) {
        return switch (row.state()) {
            case CORPSE -> Component.translatable("civmod.gui.dead.corpse", row.pos().getX(), row.pos().getY(), row.pos().getZ());
            case CARRIED -> Component.translatable("civmod.gui.dead.carried");
            case GRAVE -> Component.translatable("civmod.gui.dead.grave", row.pos().getX(), row.pos().getY(), row.pos().getZ());
        };
    }

    /** Draws the tab: the count of the dead, then one row per dead settler. */
    @Override
    public void extractLabels(GuiGraphicsExtractor graphics, JobBlockTab shown, int mouseX, int mouseY) {
        Font font = screen.getFont();
        List<DeadTabData.Row> rows = rows();
        graphics.text(font, Component.translatable("civmod.gui.dead.count", rows.size()), CivGui.PADDING, COUNT_Y, CivGui.LABEL_COLOR, false);
        int left = CivGui.PADDING + CivGui.INSET_PADDING;
        int right = screen.panelWidth() - left;
        if (rows.isEmpty()) {
            graphics.text(font, CivGui.fit(font, Component.translatable("civmod.gui.dead.none"), right - left), left, rowsY() + 1,
                    CivGui.HINT_COLOR, false);
            return;
        }
        int max = maxOffset();
        int offset = scroller.offset(max);
        if (max > 0) {
            scroller.extract(graphics, scrollbarX(), rowsY(), visible() * ROW_HEIGHT, max);
            right = scrollbarX() - SCROLLBAR_GAP;
        }
        for (int row = 0; row < Math.min(visible(), rows.size() - offset); row++) {
            DeadTabData.Row entry = rows.get(offset + row);
            int y = rowsY() + row * ROW_HEIGHT + 1;
            Component days = daysLeft(entry.daysLeft());
            int daysWidth = font.width(days);
            graphics.text(font, days, right - daysWidth, y, CivGui.LABEL_COLOR, false);
            graphics.text(font, CivGui.fit(font, entry.name(), right - daysWidth - NAME_GAP - left), left, y, CivGui.LABEL_COLOR, false);
            graphics.text(font, CivGui.fit(font, place(entry), right - left), left, y + font.lineHeight + LINE_GAP, CivGui.HINT_COLOR, false);
        }
    }
}
