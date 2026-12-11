package com.gilfort.civmod.client.gui;

import java.util.List;

import com.gilfort.civmod.menu.AdministratorMenu;
import com.gilfort.civmod.menu.RosterTabData;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobPlaces;
import com.gilfort.civmod.settlement.RosterEntry;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/**
 * The Roster tab of the Administrator window (vault {@code Jobs/Administrator.md}): one list of the settlers with their Jobs,
 * levels and missing needs, and one of every Job with its places; two buttons under the list switch between them. It asks the
 * server for the Roster each time the tab is selected.
 */
final class RosterTabView {

    /** Y of the first line (panel coordinates). */
    private static final int TOP = 22;
    private static final int BUTTON_HEIGHT = 20;
    /** Space between the two buttons, and between them and the list. */
    private static final int BUTTON_GAP = 4;

    private final AdministratorScreen screen;
    private final AdministratorMenu menu;
    private final ScrollText page;
    private View view = View.SETTLERS;

    /** The two lists of the tab. */
    private enum View {
        SETTLERS("civmod.gui.administrator.roster.settlers"),
        JOBS("civmod.gui.administrator.roster.jobs");

        private final String label;

        View(String label) {
            this.label = label;
        }
    }

    /**
     * @param screen the screen the tab is drawn on
     * @param menu   its menu
     */
    RosterTabView(AdministratorScreen screen, AdministratorMenu menu) {
        this.screen = screen;
        this.menu = menu;
        this.page = new ScrollText(new ListScroller(screen));
    }

    /** The tab was selected: back to the top, and ask for the Roster as it is now. */
    void open() {
        page.reset();
        ClientPacketDistributor.sendToServer(new RosterTabData.Request(menu.containerId));
    }

    /**
     * Lays out the buttons and the list received; call whenever the screen is laid out.
     *
     * @param width  the panel width
     * @param height the panel height
     */
    void init(int width, int height) {
        int buttonTop = height - CivGui.PADDING - BUTTON_HEIGHT;
        int buttonWidth = (width - 2 * CivGui.PADDING - BUTTON_GAP) / View.values().length;
        for (View shown : View.values()) {
            Button button = Button.builder(Component.translatable(shown.label), pressed -> show(shown))
                    .bounds(screen.left() + CivGui.PADDING + shown.ordinal() * (buttonWidth + BUTTON_GAP), screen.top() + buttonTop,
                            buttonWidth, BUTTON_HEIGHT)
                    .build();
            button.active = shown != view;
            screen.addTabWidget(AdministratorMenu.TAB_ROSTER, button);
        }
        page.layout(width, TOP, buttonTop - BUTTON_GAP);
        menu.roster().shown().ifPresent(report -> {
            if (view == View.SETTLERS) {
                addSettlers(report.settlers());
            } else {
                report.jobs().forEach(this::addJob);
            }
        });
    }

    private void show(View shown) {
        view = shown;
        page.reset();
        screen.rebuild();
    }

    private void addSettlers(List<RosterEntry> settlers) {
        if (settlers.isEmpty()) {
            page.add(Component.translatable("civmod.gui.administrator.roster.nobody"), CivGui.HINT_COLOR);
        }
        settlers.forEach(entry -> {
            page.add(entry.name(), CivGui.LABEL_COLOR);
            Component details = jobs(entry);
            if (!entry.missing().isEmpty()) {
                details = Component.empty().append(details).append("\n").append(Component.translatable(
                        "civmod.gui.administrator.roster.missing", ComponentUtils.formatList(entry.missing(), Component.literal(", "))));
            }
            page.add(details, CivGui.HINT_COLOR);
        });
    }

    /** The Jobs of a settler with its level in each; a Job that is not registered any more is left out. */
    private static Component jobs(RosterEntry entry) {
        List<Component> held = entry.jobs().stream()
                .flatMap(job -> ModJobs.REGISTRY.getOptional(job.job()).stream()
                        .<Component>map(type -> Component.translatable("civmod.gui.administrator.roster.job", type.displayName(), job.level())))
                .toList();
        return held.isEmpty() ? Component.translatable("civmod.gui.administrator.roster.no_job")
                : ComponentUtils.formatList(held, Component.literal(", "));
    }

    private void addJob(JobPlaces.Line line) {
        page.add(Component.translatable("civmod.gui.administrator.roster.places", line.job().displayName(), line.taken(), line.places()),
                line.places() == 0 ? CivGui.HINT_COLOR : CivGui.LABEL_COLOR);
    }

    /**
     * Draws the list (panel coordinates).
     *
     * @param graphics the graphics extractor
     */
    void extractLabels(GuiGraphicsExtractor graphics) {
        page.extract(graphics, 0, 0);
    }

    private boolean isActive() {
        return menu.getActiveTab() == AdministratorMenu.TAB_ROSTER;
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
