package com.gilfort.civmod.menu;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.job.StudyMaterialSwitch;
import com.gilfort.civmod.job.StudyMaterials;

import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The "Materials" tab of a Researcher's desk (vault {@code Jobs/Researcher.md}): one switch per study material, also for
 * those a data pack adds ({@link StudyMaterialsTabData}). The switches are menu buttons, so a stranger's press is refused by
 * the window like every other change.
 */
public final class StudyMaterialsTab extends JobBlockTab {

    /** The most materials that have a switch; the tab shows no more rows than that. */
    static final int MAX_SWITCHES = 64;
    /** Each switch has a button for off and one for on. */
    private static final int BUTTONS_PER_SWITCH = 2;

    private final TabData<StudyMaterialsTabData> data = new TabData<>(StudyMaterialsTabData.EMPTY,
            (menu, level, pos) -> StudyMaterialsTabData.of(level, pos), StudyMaterialsTabData.Sync::new);

    StudyMaterialsTab() {
    }

    @Override
    public Component label() {
        return Component.translatable("civmod.gui.materials.tab");
    }

    @Override
    public ItemStack icon() {
        return new ItemStack(Items.PAPER);
    }

    @Override
    int buttons() {
        return MAX_SWITCHES * BUTTONS_PER_SWITCH;
    }

    /**
     * @param row the material's row in the tab's data
     * @param on  the wanted state
     * @return the menu button id that switches it
     */
    public int switchButtonId(int row, boolean on) {
        return buttonId(row * BUTTONS_PER_SWITCH + (on ? 1 : 0));
    }

    @Override
    boolean clickButton(Player player, int button) {
        JobBlockMenu menu = menu();
        return menu.validSite().map(site -> {
            List<Item> materials = StudyMaterials.items();
            int row = button / BUTTONS_PER_SWITCH;
            if (row >= materials.size()) {
                return false;
            }
            if (StudyMaterialSwitch.set(site.level(), site.pos(), materials.get(row), button % BUTTONS_PER_SWITCH == 1)) {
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
    public TabData<StudyMaterialsTabData> data() {
        return data;
    }
}
