package com.gilfort.civmod.client.gui;

import java.util.List;

import com.gilfort.civmod.chronicle.DiaryEntry;
import com.gilfort.civmod.npc.GraveReading;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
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

    private final GraveReading reading;
    private final ScrollText page = new ScrollText(new ListScroller(() -> leftPos, () -> topPos));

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
        page.layout(imageWidth, TOP, imageHeight - CivGui.PADDING);
        Component cause = reading.cause().orElseGet(() -> Component.translatable("civmod.gui.grave.cause_unknown"));
        Component died = reading.deathSettlementDay().<Component>map(day -> Component.translatable("civmod.gui.grave.died", day, cause))
                .orElseGet(() -> Component.translatable("civmod.gui.grave.died_undated", cause));
        page.add(died, CivGui.LABEL_COLOR);
        page.add(windowLine(), reading.memorial() ? CivGui.HINT_COLOR : CivGui.LABEL_COLOR);
        if (reading.diary().isEmpty()) {
            page.add(Component.translatable("civmod.gui.grave.no_diary"), CivGui.HINT_COLOR);
        }
        for (DiaryEntry entry : reading.diary()) {
            page.add(ChronicleTabView.line(entry), CivGui.LABEL_COLOR);
        }
    }

    private Component windowLine() {
        if (reading.memorial()) {
            return Component.translatable("civmod.gui.grave.memorial");
        }
        return DeadTabView.daysLeft(reading.daysLeft());
    }

    @Override
    protected void extractPanelContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        page.extract(graphics, leftPos, topPos);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return page.mouseClicked(event) || super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        return page.mouseScrolled(scrollY) || super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return page.mouseDragged(event) || super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        return page.mouseReleased() || super.mouseReleased(event);
    }

    @Override
    protected List<Component> helpLines() {
        return List.of(Component.translatable("civmod.gui.grave.help.revive"), Component.translatable("civmod.gui.grave.help.memorial"));
    }
}
