package com.gilfort.civmod.client.gui;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.improvement.Improvement;
import com.gilfort.civmod.menu.ResearchInfo;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.menu.SettlerMenu;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/**
 * The research part of a job tab: one button per improvement of the job. A click researches it, a click on the chosen one
 * stops.
 */
final class ResearchRows {

    /** The least Y of the research heading on a job tab; a longer buffer pushes it down. */
    static final int MIN_Y = 122;
    private static final int BUTTON_HEIGHT = 16;

    private ResearchRows() {
    }

    /**
     * @param containerId the settler window's container id
     * @param index       the index of the job in the priority list
     * @param state       the job's state, empty if the window has none
     * @param x           the left edge of the buttons
     * @param top         the Y of the first button
     * @param width       the width of the buttons
     * @return the buttons of the job, top to bottom
     */
    static List<Button> buttons(int containerId, int index, Optional<SettlerInfo.JobState> state, int x, int top, int width) {
        if (state.isEmpty()) {
            return List.of();
        }
        int skill = state.get().skill().level();
        List<ResearchInfo> research = state.get().research();
        Button[] buttons = new Button[research.size()];
        for (int i = 0; i < buttons.length; i++) {
            ResearchInfo improvement = research.get(i);
            Optional<Identifier> choice = improvement.chosen() ? Optional.empty() : Optional.of(improvement.id());
            buttons[i] = Button.builder(label(improvement, skill), b ->
                    ClientPacketDistributor.sendToServer(new SettlerMenu.ChooseResearch(containerId, index, choice)))
                    .bounds(x, top + i * (BUTTON_HEIGHT + 1), width, BUTTON_HEIGHT).build();
            buttons[i].setTooltip(Tooltip.create(Component.translatable(
                    Util.makeDescriptionId("civmod_improvement", improvement.id()) + ".description", improvement.percentPerTier())));
            buttons[i].active = improvement.cost() > 0;
        }
        return List.of(buttons);
    }

    /** "Quick Work II: 35/500", with a mark on the chosen one; the skill it waits for, or just the tier after the last one. */
    private static Component label(ResearchInfo improvement, int skill) {
        Component name = improvement.tier() == 0 ? Improvement.name(improvement.id())
                : Component.empty().append(Improvement.name(improvement.id())).append(CommonComponents.SPACE)
                        .append(Component.translatable("enchantment.level." + improvement.tier()));
        if (improvement.cost() == 0) {
            return name;
        }
        Component line = skill < improvement.minSkill()
                ? Component.translatable("civmod.gui.settler.research.needs_skill", name, improvement.minSkill())
                : Component.translatable("civmod.gui.settler.research.progress", name, improvement.exp(), improvement.cost());
        return improvement.chosen() ? Component.translatable("civmod.gui.settler.research.chosen", line) : line;
    }
}
