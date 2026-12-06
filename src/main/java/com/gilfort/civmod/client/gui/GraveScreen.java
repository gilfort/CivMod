package com.gilfort.civmod.client.gui;

import java.util.ArrayList;
import java.util.List;

import com.gilfort.civmod.chronicle.DiaryEntry;
import com.gilfort.civmod.npc.GraveReading;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * The screen of a grave (vault {@code Jobs/Undertaker.md}): read only, opened by a right click on a Gravestone. It says on which day
 * and how the settler died, how many days the window to revive it still runs (or that the grave is a memorial now), and then the
 * diary the settler kept, in its own words. The death line belongs to the grave and is no diary entry. The text is wrapped to the
 * panel and scrolls when it is longer than the window.
 */
public final class GraveScreen extends CivScreen {

    private static final int WIDTH = 200;
    private static final int HEIGHT = 160;
    /** Y of the first line (panel coordinates). */
    private static final int TOP = 22;
    private static final int LINE_HEIGHT = 10;
    /** Space between two entries. */
    private static final int ENTRY_GAP = 4;
    /** Gap between the text and the scrollbar. */
    private static final int SCROLLBAR_GAP = 4;

    private final GraveReading reading;
    private final ListScroller scroller = new ListScroller(() -> leftPos, () -> topPos);
    private List<Line> lines = List.of();
    private int contentHeight;

    /** One wrapped line of text. */
    private record Line(FormattedCharSequence text, int y, int color) {
    }

    private GraveScreen(GraveReading reading) {
        super(Component.translatable("civmod.gui.grave.title", reading.name()), WIDTH, HEIGHT);
        this.reading = reading;
    }

    /**
     * Opens the screen (client payload handler).
     *
     * @param payload what the server sent
     * @param context the payload context
     */
    public static void handle(GraveReading payload, IPayloadContext context) {
        Minecraft.getInstance().gui.setScreen(new GraveScreen(payload));
    }

    @Override
    protected void initContent() {
        int textWidth = imageWidth - 2 * CivGui.PADDING - CivGui.SCROLLBAR_WIDTH - SCROLLBAR_GAP;
        List<Line> built = new ArrayList<>();
        Component cause = reading.cause().orElseGet(() -> Component.translatable("civmod.gui.grave.cause_unknown"));
        int y = append(built, Component.translatable("civmod.gui.grave.died", reading.deathDay() + 1, cause), textWidth, CivGui.LABEL_COLOR, 0);
        y = append(built, windowLine(), textWidth, reading.memorial() ? CivGui.HINT_COLOR : CivGui.LABEL_COLOR, y);
        if (reading.diary().isEmpty()) {
            y = append(built, Component.translatable("civmod.gui.grave.no_diary"), textWidth, CivGui.HINT_COLOR, y);
        }
        for (DiaryEntry entry : reading.diary()) {
            y = append(built, Component.translatable("civmod.gui.chronicle.entry", entry.day() + 1, ChronicleTabView.text(entry)), textWidth,
                    CivGui.LABEL_COLOR, y);
        }
        lines = List.copyOf(built);
        contentHeight = Math.max(0, y - ENTRY_GAP);
    }

    private Component windowLine() {
        if (reading.memorial()) {
            return Component.translatable("civmod.gui.grave.memorial");
        }
        return reading.daysLeft() == 1 ? Component.translatable("civmod.gui.dead.last_day")
                : Component.translatable("civmod.gui.dead.days_left", reading.daysLeft());
    }

    private int append(List<Line> into, Component text, int width, int color, int y) {
        int next = y;
        for (FormattedCharSequence wrapped : font.split(text, width)) {
            into.add(new Line(wrapped, next, color));
            next += LINE_HEIGHT;
        }
        return next + ENTRY_GAP;
    }

    private int viewBottom() {
        return imageHeight - CivGui.PADDING;
    }

    private int maxOffset() {
        return Math.max(0, contentHeight - (viewBottom() - TOP));
    }

    private int scrollbarX() {
        return imageWidth - CivGui.PADDING - CivGui.SCROLLBAR_WIDTH;
    }

    @Override
    protected void extractPanelContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        int offset = scroller.offset(maxOffset());
        graphics.enableScissor(leftPos + CivGui.PADDING - 2, topPos + TOP - 2, leftPos + scrollbarX() - SCROLLBAR_GAP / 2, topPos + viewBottom());
        for (Line line : lines) {
            graphics.text(font, line.text(), leftPos + CivGui.PADDING, topPos + TOP + line.y() - offset, line.color(), false);
        }
        graphics.disableScissor();
        scroller.extract(graphics, leftPos + scrollbarX(), topPos + TOP - 2, viewBottom() - TOP + 2, maxOffset());
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return (event.button() == InputConstants.MOUSE_BUTTON_LEFT
                && scroller.press(event.x(), event.y(), scrollbarX(), TOP - 2, viewBottom() - TOP + 2, maxOffset()))
                || super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        return scroller.wheel(scrollY, maxOffset(), LINE_HEIGHT) || super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return scroller.drag(event.y(), TOP - 2, viewBottom() - TOP + 2, maxOffset()) || super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        return scroller.release() || super.mouseReleased(event);
    }

    @Override
    protected List<Component> helpLines() {
        return List.of(Component.translatable("civmod.gui.grave.help.revive"), Component.translatable("civmod.gui.grave.help.memorial"));
    }
}
