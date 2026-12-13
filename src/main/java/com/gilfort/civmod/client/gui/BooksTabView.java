package com.gilfort.civmod.client.gui;

import java.util.List;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.menu.BooksTab;
import com.gilfort.civmod.menu.BooksTabData;
import com.gilfort.civmod.menu.JobBlockTab;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/**
 * The "Books" tab of an Enchanter's JobBlock in the {@link JobBlockScreen} (vault {@code Jobs/Enchanter.md}); the client side of
 * {@link BooksTab}: a line with the enchanted books in the store against the number where the Enchanter stops, and the button
 * that switches the book making on or off.
 */
final class BooksTabView implements JobBlockTabView {

    /** Top of the line with the book count (panel coordinates). */
    private static final int COUNT_Y = 24;
    /** Top of the switch button (panel coordinates). */
    private static final int BUTTON_Y = 40;
    private static final int BUTTON_HEIGHT = 20;

    private final JobBlockScreen screen;
    private final BooksTab books;
    private @Nullable Button toggle;

    /**
     * @param screen the screen showing the tab
     * @param tab    the tab
     */
    BooksTabView(JobBlockScreen screen, BooksTab tab) {
        this.screen = screen;
        this.books = tab;
    }

    private BooksTabData data() {
        return books.data().get();
    }

    @Override
    public void init() {
        toggle = screen.addWidget(books.index(), Button.builder(label(), pressed -> screen.clickMenuButton(books.switchButtonId(!data().on())))
                .bounds(screen.left() + CivGui.PADDING, screen.top() + BUTTON_Y, screen.panelWidth() - 2 * CivGui.PADDING, BUTTON_HEIGHT).build());
    }

    @Override
    public void dataChanged() {
        if (toggle != null) {
            toggle.setMessage(label());
        }
    }

    private Component label() {
        return Component.translatable(data().on() ? "civmod.gui.books.on" : "civmod.gui.books.off");
    }

    @Override
    public void extractLabels(GuiGraphicsExtractor graphics, JobBlockTab shown, int mouseX, int mouseY) {
        Font font = screen.getFont();
        Component count = Component.translatable("civmod.gui.books.count", data().books(), data().cap());
        graphics.text(font, CivGui.fit(font, count, screen.panelWidth() - 2 * CivGui.PADDING), CivGui.PADDING, COUNT_Y, CivGui.LABEL_COLOR, false);
    }

    @Override
    public List<Component> helpLines(JobBlockTab shown) {
        return List.of(Component.translatable("civmod.gui.books.help.switch"), Component.translatable("civmod.gui.books.help.cap"));
    }
}
