package com.gilfort.civmod.menu;

import java.util.Optional;

import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.BookSwitch;

import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The "Books" tab of a JobBlock that offers the Enchanter (vault {@code Jobs/Enchanter.md}): the switch of the book making and
 * how many enchanted books the Home Clerk store holds against the number where the Enchanter stops ({@link BooksTabData}). It
 * is shown while the Enchanter is unlocked at the JobBlock. The switch is two menu buttons, so a stranger's press is refused by
 * the window like every other change.
 */
public final class BooksTab extends JobBlockTab {

    /** Buttons: switch the book making off / on ({@link #switchButtonId}). */
    private static final int SWITCH = 0;
    private static final int BUTTONS = 2;

    private final TabData<StationTypesTabData> stations;
    private final TabData<BooksTabData> data = new TabData<>(BooksTabData.EMPTY, (menu, level, pos) -> BooksTabData.of(level, pos),
            BooksTabData.Sync::new);

    /**
     * @param stations the window's Station Types, which decide whether the tab is shown
     */
    BooksTab(TabData<StationTypesTabData> stations) {
        this.stations = stations;
    }

    @Override
    public Component label() {
        return Component.translatable("civmod.gui.books.tab");
    }

    @Override
    public ItemStack icon() {
        return new ItemStack(Items.ENCHANTED_BOOK);
    }

    @Override
    public boolean shown() {
        return stations.get().unlocked().contains(ModJobs.ENCHANTER.get());
    }

    @Override
    int buttons() {
        return BUTTONS;
    }

    /**
     * @param on the wanted state of the book making
     * @return the menu button id that switches it
     */
    public int switchButtonId(boolean on) {
        return buttonId(SWITCH + (on ? 1 : 0));
    }

    @Override
    boolean clickButton(Player player, int button) {
        JobBlockMenu menu = menu();
        return menu.validSite().map(site -> {
            if (BookSwitch.set(site.level(), site.pos(), button - SWITCH == 1)) {
                menu.syncSoon();
            }
            return true;
        }).orElse(false);
    }

    @Override
    public Optional<TabData<?>> synced() {
        return Optional.of(data);
    }

    /**
     * @return the tab's data as last synced
     */
    public TabData<BooksTabData> data() {
        return data;
    }
}
