package com.gilfort.civmod.client.gui;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.menu.JobBlockTab;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;

/**
 * The client view of a {@link JobBlockTab} in the {@link JobBlockScreen}: what the tab draws and how it takes input.
 * The screen hands every call to the view of the selected tab, except {@link #init}, {@link #onTabChanged},
 * {@link #mouseReleased} and the Workers tab contributions, which every view of the window gets. Several tabs may share
 * one view (the Patterns tabs of a JobBlock).
 */
interface JobBlockTabView {

    /** A tab without content of its own (Storage: only slots). */
    JobBlockTabView NONE = new JobBlockTabView() {
    };

    /** Adds the view's widgets (called on every widget rebuild). */
    default void init() {
    }

    /**
     * Draws background content of the tab (absolute coordinates).
     *
     * @param graphics the graphics extractor
     * @param tab      the tab
     */
    default void extractBackground(GuiGraphicsExtractor graphics, JobBlockTab tab) {
    }

    /**
     * Draws the tab (coordinates relative to the panel).
     *
     * @param graphics the graphics extractor
     * @param tab      the tab
     * @param mouseX   the mouse x position
     * @param mouseY   the mouse y position
     */
    default void extractLabels(GuiGraphicsExtractor graphics, JobBlockTab tab, int mouseX, int mouseY) {
    }

    /**
     * @param tab the tab
     * @return the tips and usage info of the tab, for the help icon
     */
    default List<Component> helpLines(JobBlockTab tab) {
        return List.of();
    }

    /** Another tab was selected. */
    default void onTabChanged() {
    }

    /**
     * @param event the click
     * @return whether the click was taken
     */
    default boolean mouseClicked(MouseButtonEvent event) {
        return false;
    }

    /**
     * A click in a read-only window (a stranger's, spec #490): the screen asks the view only for the clicks that change nothing
     * but what the window shows, such as a press on the scrollbar or on a settler row that opens the settler's window. Every
     * other click stays with the screen, which swallows it. The server decides again on everything the view sends.
     *
     * @param event the click
     * @return whether the click was taken
     */
    default boolean mouseClickedReadOnly(MouseButtonEvent event) {
        return false;
    }

    /**
     * @param mouseX  the mouse x position
     * @param mouseY  the mouse y position
     * @param scrollY the wheel movement
     * @return whether the wheel was taken
     */
    default boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        return false;
    }

    /**
     * @param event the drag
     * @return whether the drag was taken
     */
    default boolean mouseDragged(MouseButtonEvent event) {
        return false;
    }

    /**
     * @return whether the release ended something the view was doing
     */
    default boolean mouseReleased() {
        return false;
    }

    /**
     * @param event the key
     * @return whether the key was taken
     */
    default boolean keyPressed(KeyEvent event) {
        return false;
    }

    /** The server sent new data of the tab ({@link JobBlockTab#synced()}). */
    default void dataChanged() {
    }

    // ---------------------------------------------------------------- recipe viewers (JEI / REI)

    /**
     * @return target id → absolute area of the screen areas that take a dragged item
     */
    default Map<Integer, Rect2i> ghostTargets() {
        return new LinkedHashMap<>();
    }

    /**
     * @param x the mouse x position
     * @param y the mouse y position
     * @return the ghost target under the mouse, {@code -1} if none
     */
    default int ghostTargetAt(double x, double y) {
        return -1;
    }

    /**
     * Puts a dragged item into a ghost target (not consumed).
     *
     * @param target the target id from {@link #ghostTargets()}
     * @param stack  the item
     * @return whether the target took it
     */
    default boolean acceptGhost(int target, ItemStack stack) {
        return false;
    }

    /**
     * The ghost target Shift + right-click on a player inventory item fills (vault {@code Systems/GUI.md}).
     *
     * @return the next empty ghost target of the tab, {@code -1} if every one is set or the tab has none
     */
    default int nextEmptyGhost() {
        return -1;
    }

    /**
     * Shift + left click on a player inventory item (Shift + right click too, on a tab with ghost slots). A view with
     * ghost slots puts a copy of the item into the next empty one, so the click is taken and the stack stays. Other
     * views leave the click to the menu, which moves the item on the server ({@link JobBlockTab#quickMove}); they may
     * show a notice first.
     *
     * @param stack the clicked stack
     * @return whether the click was taken
     */
    default boolean quickMove(ItemStack stack) {
        if (ghostTargets().isEmpty()) {
            return false;
        }
        int target = nextEmptyGhost();
        if (target >= 0) {
            acceptGhost(target, stack.copy());
        }
        return true;
    }

    /**
     * Takes a recipe from a recipe viewer's transfer button, from any tab of the window.
     *
     * @param type       the recipe type of the recipe the viewer shows
     * @param recipe     the recipe the viewer shows
     * @param grid       the items it shows, row by row
     * @param doTransfer whether to transfer (false: only check)
     * @return empty if the view takes no recipes, else the reason it cannot (empty if it can)
     */
    default Optional<Optional<Component>> transfer(RecipeType<?> type, Optional<ResourceKey<Recipe<?>>> recipe, List<ItemKey> grid,
            boolean doTransfer) {
        return Optional.empty();
    }

    // ---------------------------------------------------------------- contributions to the Workers tab

    /**
     * A toggle button a view adds to the Workers tab's bottom row; it presses the menu button on client and server.
     *
     * @param label    the label (the current state)
     * @param buttonId the menu button id
     * @param active   whether it can be pressed; a greyed one cannot
     */
    record WorkersToggle(Component label, int buttonId, boolean active) {

        /** A toggle that can be pressed. */
        WorkersToggle(Component label, int buttonId) {
            this(label, buttonId, true);
        }
    }

    /**
     * A line a view adds below the Workers tab's list.
     *
     * @param text    the text
     * @param tooltip the lines shown while the mouse is over the text (none: no tooltip)
     */
    record WorkersLine(Component text, List<Component> tooltip) {

        /**
         * @param text    the text
         * @param tooltip the tooltip lines
         */
        public WorkersLine {
            tooltip = List.copyOf(tooltip);
        }
    }

    /**
     * Asked on every widget rebuild and every frame, so the Workers tab's layout and its button always agree.
     *
     * @return the view's toggle button in the Workers tab's bottom row now, empty for none
     */
    default Optional<WorkersToggle> workersToggle() {
        return Optional.empty();
    }

    /**
     * @return the view's lines below the Workers tab's list now
     */
    default List<WorkersLine> workersLines() {
        return List.of();
    }
}
