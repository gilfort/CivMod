package com.gilfort.civmod.client.gui;

import java.util.Map;

import net.minecraft.client.renderer.Rect2i;
import net.minecraft.world.item.ItemStack;

/**
 * A screen with ghost slots that take an item dragged from a recipe viewer (JEI / REI): the item is copied, not
 * consumed. The REI plugin serves every such screen; the JEI plugin registers them one by one.
 */
public interface GhostSlotScreen {

    /**
     * @return target id → absolute area of the screen areas that take a dragged item
     */
    Map<Integer, Rect2i> ghostTargets();

    /**
     * @param x the mouse x position
     * @param y the mouse y position
     * @return the ghost target under the mouse, {@code -1} if none
     */
    default int ghostTargetAt(double x, double y) {
        return ghostTargets().entrySet().stream()
                .filter(target -> target.getValue().contains((int) Math.floor(x), (int) Math.floor(y)))
                .mapToInt(Map.Entry::getKey)
                .findFirst().orElse(-1);
    }

    /**
     * Puts a dragged item into a ghost target (not consumed).
     *
     * @param target the target id from {@link #ghostTargets()}
     * @param stack  the item
     * @return whether the target took it
     */
    boolean acceptGhost(int target, ItemStack stack);
}
