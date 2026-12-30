package com.gilfort.civmod.client.gui;

import java.util.Optional;

import com.gilfort.civmod.menu.SetJobWindow;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.TimeWindow;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/**
 * The hours of one job in the Jobs tab of the settler window (vault {@code Systems/Jobs.md}): from and to in whole hours,
 * "All day" to take the window away again. It takes the place of the job list, like the job switcher.
 */
final class JobHoursView {

    private static final int FROM_Y = 34;
    private static final int TO_Y = 58;
    private static final int ALL_DAY_Y = 84;
    private static final int BACK_Y = 108;
    private static final int STEP_X = 60;
    private static final int VALUE_WIDTH = 40;
    private static final int BUTTON_SIZE = 20;
    /** Distance of a row's text from the top of its buttons. */
    private static final int TEXT_OFFSET = 6;

    private final SettlerScreen screen;
    private final SettlerMenu menu;
    /** The index of the job whose hours are shown, -1 while the list shows. */
    private int job = -1;

    JobHoursView(SettlerScreen screen, SettlerMenu menu) {
        this.screen = screen;
        this.menu = menu;
    }

    /** @return whether the view stands in place of the job list */
    boolean shown() {
        return job >= 0 && job < menu.getInfo().jobs().size();
    }

    void open(int index) {
        job = index;
        screen.rebuild();
    }

    /** Back to the job list; the caller rebuilds the widgets. */
    void close() {
        job = -1;
    }

    void init(int left, int top, int width) {
        Optional<TimeWindow> window = window();
        TimeWindow hours = window.orElse(TimeWindow.ALL_DAY);
        step(left, top + FROM_Y, "-", new TimeWindow(hours.from() - 1, hours.to()));
        step(left + BUTTON_SIZE + VALUE_WIDTH, top + FROM_Y, "+", new TimeWindow(hours.from() + 1, hours.to()));
        step(left, top + TO_Y, "-", new TimeWindow(hours.from(), hours.to() - 1));
        step(left + BUTTON_SIZE + VALUE_WIDTH, top + TO_Y, "+", new TimeWindow(hours.from(), hours.to() + 1));
        Button allDay = button(Component.translatable("civmod.gui.settler.job.hours.all_day"), left + CivGui.PADDING, top + ALL_DAY_Y,
                width - 2 * CivGui.PADDING, () -> choose(Optional.empty()));
        allDay.active = window.isPresent();
        button(CommonComponents.GUI_BACK, left + CivGui.PADDING, top + BACK_Y, width - 2 * CivGui.PADDING, () -> {
            close();
            screen.rebuild();
        });
    }

    private void step(int x, int y, String label, TimeWindow next) {
        Button button = button(Component.literal(label), x + STEP_X, y, BUTTON_SIZE, () -> choose(Optional.of(next)));
        button.active = next.isValid();
        button.setTooltip(Tooltip.create(Component.translatable("-".equals(label) ? "civmod.gui.settler.job.hours.earlier"
                : "civmod.gui.settler.job.hours.later")));
    }

    private Button button(Component label, int x, int y, int width, Runnable action) {
        return screen.addJobsWidget(Button.builder(label, pressed -> action.run()).bounds(x, y, width, BUTTON_SIZE).build());
    }

    private void choose(Optional<TimeWindow> window) {
        if (menu.setJobWindow(screen.player(), job, window)) {
            ClientPacketDistributor.sendToServer(new SetJobWindow(menu.containerId, job, window));
        }
        screen.rebuild();
    }

    private Optional<TimeWindow> window() {
        return menu.getInfo().jobs().get(job).window();
    }

    /** The labels, relative to the window. */
    void extractLabels(GuiGraphicsExtractor graphics, int width) {
        SettlerJob shownJob = menu.getInfo().jobs().get(job);
        graphics.text(screen.font(), CivGui.fit(screen.font(), Component.translatable("civmod.gui.settler.job.hours.title",
                shownJob.jobType().displayName()), width - 2 * CivGui.PADDING), CivGui.PADDING, 22, CivGui.LABEL_COLOR, false);
        TimeWindow hours = shownJob.window().orElse(TimeWindow.ALL_DAY);
        row(graphics, "civmod.gui.settler.job.hours.from", hours.from(), FROM_Y);
        row(graphics, "civmod.gui.settler.job.hours.to", hours.to(), TO_Y);
    }

    private void row(GuiGraphicsExtractor graphics, String labelKey, int hour, int y) {
        graphics.text(screen.font(), Component.translatable(labelKey), CivGui.PADDING, y + TEXT_OFFSET, CivGui.LABEL_COLOR, false);
        Component value = TimeWindow.clock(hour);
        int center = STEP_X + BUTTON_SIZE + VALUE_WIDTH / 2;
        graphics.text(screen.font(), value, center - screen.font().width(value) / 2, y + TEXT_OFFSET,
                window().isPresent() ? CivGui.LABEL_COLOR : CivGui.HINT_COLOR, false);
    }
}
