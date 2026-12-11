package com.gilfort.civmod.client.gui;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.api.DiaryEntryType;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.chronicle.DiaryEntry;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.registry.ModDiaryEntryTypes;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;

/**
 * The Chronicle tab of the settler window (vault {@code Systems/Chronicle.md}): the settler's diary in its own words. Entries from
 * before the arrival are listed first under "Before day X", then the others in the order they were written, each with its day. The
 * text is wrapped to the panel and scrolls when it is longer than the window. The name is in the window's header on every tab.
 */
final class ChronicleTabView {

    /** Y of the first line (panel coordinates). */
    private static final int TOP = 22;

    private final SettlerMenu menu;
    private final ScrollText page;

    /**
     * @param screen the settler screen the tab is drawn on
     * @param menu   the settler menu
     */
    ChronicleTabView(SettlerScreen screen, SettlerMenu menu) {
        this.menu = menu;
        this.page = new ScrollText(new ListScroller(screen));
    }

    /**
     * Wraps the diary to the panel; call whenever the screen is laid out.
     *
     * @param width  the panel width
     * @param height the panel height
     */
    void init(int width, int height) {
        SettlerInfo.Person person = menu.getInfo().person();
        page.layout(width, TOP, height - CivGui.PADDING);
        if (!person.hasOrigin()) {
            page.add(Component.translatable("civmod.gui.chronicle.no_origin"), CivGui.HINT_COLOR);
        }
        if (!person.talent().isEmpty()) {
            Component jobs = ComponentUtils.formatList(person.talent(), Component.literal(", "), Job::displayName);
            page.add(Component.translatable("civmod.gui.chronicle.talent", jobs), CivGui.LABEL_COLOR);
        }
        List<DiaryEntry> before = person.diary().stream().filter(entry -> type(entry).filter(DiaryEntryType::beforeArrival).isPresent()).toList();
        List<DiaryEntry> since = person.diary().stream().filter(entry -> type(entry).filter(type -> !type.beforeArrival()).isPresent()).toList();
        if (!before.isEmpty()) {
            // The arrival entry leads; without a number (a visitor, an older save) the heading names no day.
            Component heading = since.stream().findFirst().flatMap(DiaryEntry::settlementDay)
                    .<Component>map(day -> Component.translatable("civmod.gui.chronicle.before_day", day))
                    .orElseGet(() -> Component.translatable("civmod.gui.chronicle.before_arrival"));
            page.add(heading, CivGui.HINT_COLOR);
            before.forEach(entry -> page.add(text(entry), CivGui.LABEL_COLOR));
        }
        since.forEach(entry -> page.add(line(entry), CivGui.LABEL_COLOR));
    }

    private static Optional<DiaryEntryType> type(DiaryEntry entry) {
        return ModDiaryEntryTypes.REGISTRY.getOptional(entry.type());
    }

    /**
     * @param entry a diary entry
     * @return its words behind the day number, or the words alone for an entry without one
     */
    static Component line(DiaryEntry entry) {
        return entry.settlementDay().<Component>map(day -> Component.translatable("civmod.gui.chronicle.entry", day, text(entry)))
                .orElseGet(() -> text(entry));
    }

    /** The words of an entry, empty for an entry whose type is not registered any more. */
    private static Component text(DiaryEntry entry) {
        return type(entry).map(type -> type.text().apply(entry.params())).orElse(Component.empty());
    }

    /** Back to the top of the diary. */
    void reset() {
        page.reset();
    }

    /**
     * Draws the diary (panel coordinates).
     *
     * @param graphics the graphics extractor
     */
    void extractLabels(GuiGraphicsExtractor graphics) {
        page.extract(graphics, 0, 0);
    }

    private boolean isActive() {
        return menu.getActiveTab() == SettlerMenu.TAB_CHRONICLE;
    }

    boolean mouseClicked(MouseButtonEvent event) {
        return isActive() && page.mouseClicked(event);
    }

    boolean mouseScrolled(double scrollY) {
        return isActive() && page.mouseScrolled(scrollY);
    }

    boolean mouseDragged(MouseButtonEvent event) {
        return isActive() && page.mouseDragged(event);
    }

    boolean mouseReleased() {
        return page.mouseReleased();
    }
}
