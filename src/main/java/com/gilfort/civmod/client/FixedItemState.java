package com.gilfort.civmod.client;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * The render state of an item that floats above something as a symbol: shown as {@link ItemDisplayContext#FIXED} and
 * without an owner, so a compass needle does not turn and the state can be kept.
 */
final class FixedItemState {

    private FixedItemState() {
    }

    static ItemStackRenderState of(ItemModelResolver resolver, ItemStack stack, @Nullable Level level) {
        ItemStackRenderState state = new ItemStackRenderState();
        resolver.updateForTopItem(state, stack, ItemDisplayContext.FIXED, level, null, 0);
        return state;
    }
}
