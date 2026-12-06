package com.gilfort.civmod.menu;

import java.util.Optional;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The Mortuary's "Dead" tab (vault {@code Jobs/Undertaker.md}): the dead of the settlement whose window still runs
 * ({@link DeadTabData}, synced while the window is open). It only shows; nothing on it is clicked.
 */
public final class DeadTab extends JobBlockTab {

    private final TabData<DeadTabData> data = new TabData<>(DeadTabData.EMPTY, (menu, level, pos) -> DeadTabData.of(level, pos),
            DeadTabData.Sync::new);

    @Override
    public Component label() {
        return Component.translatable("civmod.gui.job_block.tab.dead");
    }

    @Override
    public ItemStack icon() {
        return new ItemStack(Items.BONE);
    }

    @Override
    public Optional<TabData<?>> synced() {
        return Optional.of(data);
    }

    /**
     * @return the dead as last synced
     */
    public TabData<DeadTabData> data() {
        return data;
    }
}
