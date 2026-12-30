package com.gilfort.civmod.client.gui;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

import com.gilfort.civmod.menu.ClerkTabData;
import com.gilfort.civmod.menu.JobBlockTab;
import com.gilfort.civmod.menu.TasksTab;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/**
 * The Clerk's "Tasks" tab of the {@link JobBlockScreen} (vault {@code Jobs/Clerk.md}); the client side of
 * {@link TasksTab}: one row per request and Delivery task (item icon, short text, status icon on the right; the details
 * on hover) in an inset list, blocked first, then in progress, then waiting. The list scrolls (mouse wheel, scrollbar).
 */
final class TasksTabView implements JobBlockTabView {

    /** Top of the list inset (panel coordinates). */
    private static final int LIST_Y = 34;
    /** Height of a row: an item and one line of text. */
    private static final int ROW_HEIGHT = 18;
    /** Pixels a sub-request is indented per level below its main request. */
    private static final int SUB_REQUEST_INDENT = 8;
    /** Size of a sub-request's icon and text relative to a main request's. */
    private static final float SUB_REQUEST_SCALE = 0.75F;
    /** Gap between the rows and the scrollbar. */
    private static final int SCROLLBAR_GAP = 2;

    private final JobBlockScreen screen;
    private final TasksTab tasks;
    private final InsetList list;

    /**
     * @param screen the screen showing the tab
     * @param tab    the tab
     */
    TasksTabView(JobBlockScreen screen, TasksTab tab) {
        this.screen = screen;
        this.tasks = tab;
        this.list = new InsetList(screen, LIST_Y, ROW_HEIGHT, () -> rows().size());
    }

    private List<ClerkTabData.TaskRow> rows() {
        return tasks.data().get().tasks();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, JobBlockTab shown) {
        list.extractBackground(graphics);
    }

    @Override
    public void onTabChanged() {
        list.release();
    }

    /** Left click: drags the scrollbar. Right click on a one-time order: withdraws it. */
    @Override
    public boolean mouseClicked(MouseButtonEvent event) {
        if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
            return withdrawAt(event.x(), event.y());
        }
        return mouseClickedReadOnly(event);
    }

    /** The scrollbar; withdrawing an order is a change. */
    @Override
    public boolean mouseClickedReadOnly(MouseButtonEvent event) {
        return list.press(event);
    }

    private boolean withdrawAt(double mouseX, double mouseY) {
        double rowX = mouseX - screen.left();
        OptionalInt index = list.rowAt(mouseY);
        if (index.isEmpty() || rowX < CivGui.PADDING || rowX >= screen.panelWidth() - CivGui.PADDING) {
            return false;
        }
        Optional<UUID> order = rows().get(index.getAsInt()).order();
        order.ifPresent(request -> {
            ClientPacketDistributor.sendToServer(new ClerkTabData.Withdraw(screen.getMenu().containerId, request));
            screen.clickSound();
        });
        return order.isPresent();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        return list.wheel(scrollY);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event) {
        return list.drag(event);
    }

    @Override
    public boolean mouseReleased() {
        return list.release();
    }

    @Override
    public List<Component> helpLines(JobBlockTab shown) {
        return List.of(Component.translatable("civmod.gui.clerk.tasks.help.what"), Component.translatable("civmod.gui.clerk.tasks.help.in_progress"),
                Component.translatable("civmod.gui.clerk.tasks.help.waiting"), Component.translatable("civmod.gui.clerk.tasks.help.blocked"), Component.translatable("civmod.gui.clerk.tasks.help.withdraw"),
                Component.translatable("civmod.gui.clerk.deliveries.help.what"), Component.translatable("civmod.gui.clerk.deliveries.help.results"),
                Component.translatable("civmod.gui.clerk.deliveries.help.warehouse"));
    }

    /** Draws the tab: the task count, then one row per task; the details of the hovered row as its tooltip. */
    @Override
    public void extractLabels(GuiGraphicsExtractor graphics, JobBlockTab shown, int mouseX, int mouseY) {
        Font font = screen.getFont();
        List<ClerkTabData.TaskRow> rows = rows();
        graphics.text(font, Component.translatable("civmod.gui.clerk.tasks", rows.size()), CivGui.PADDING, 22, CivGui.LABEL_COLOR, false);
        int left = CivGui.PADDING + CivGui.INSET_PADDING;
        int right = screen.panelWidth() - left;
        if (rows.isEmpty()) {
            graphics.text(font, CivGui.fit(font, Component.translatable("civmod.gui.clerk.tasks.none"), right - left), left, list.rowsY() + 1,
                    CivGui.HINT_COLOR, false);
            return;
        }
        int offset = list.offset();
        if (list.maxOffset() > 0) {
            list.extractScrollbar(graphics);
            right = list.scrollbarX() - SCROLLBAR_GAP;
        }
        for (int row = 0; row < list.shown(); row++) {
            ClerkTabData.TaskRow task = rows.get(offset + row);
            int y = list.rowsY() + row * ROW_HEIGHT;
            Component status = task.status().icon();
            int statusWidth = font.width(status);
            int textY = y + (ROW_HEIGHT - font.lineHeight) / 2 + 1;
            graphics.text(font, status, right - statusWidth, textY, task.status().color(), false);
            // A sub-request sits indented and smaller under its main request.
            float scale = task.depth() == 0 ? 1.0F : SUB_REQUEST_SCALE;
            int indent = task.depth() * SUB_REQUEST_INDENT;
            int textWidth = (int) ((right - statusWidth - 4 - left - indent - 20) / scale);
            graphics.pose().pushMatrix();
            graphics.pose().translate(left + indent, y);
            graphics.pose().scale(scale, scale);
            graphics.item(task.icon(), 0, 1);
            // A request's icon carries its amount.
            graphics.itemDecorations(font, task.icon(), 0, 1);
            graphics.text(font, CivGui.fit(font, task.text(), textWidth), 20, textY - y, CivGui.LABEL_COLOR, false);
            graphics.pose().popMatrix();
            if (mouseX >= screen.left() + left && mouseX < screen.left() + right && mouseY >= screen.top() + y
                    && mouseY < screen.top() + y + ROW_HEIGHT) {
                graphics.setComponentTooltipForNextFrame(font, task.details(), mouseX, mouseY);
            }
        }
    }
}
