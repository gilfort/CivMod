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
 * The research list of a job tab: one button per improvement of the job. A click researches it, a click on the chosen one
 * stops.
 */
final class ResearchRows {

    private static final int BUTTON_HEIGHT = 16;

    private ResearchRows() {
    }

    /**
     * @param containerId the settler window's container id
     * @param index       the index of the job in the priority list
     * @param state       the job's state
     * @param x           the left edge of the buttons
     * @param top         the Y of the first button
     * @param width       the width of the buttons
     * @return the buttons of the job, top to bottom
     */
    static List<Button> buttons(int containerId, int index, SettlerInfo.JobState state, int x, int top, int width) {
        int skill = state.skill().level();
        List<ResearchInfo> research = state.research();
        Button[] buttons = new Button[research.size()];
        for (int i = 0; i < buttons.length; i++) {
            ResearchInfo improvement = research.get(i);
            Optional<Identifier> choice = improvement.chosen() ? Optional.empty() : Optional.of(improvement.id());
            buttons[i] = Button.builder(label(improvement, skill), b ->
                    ClientPacketDistributor.sendToServer(new SettlerMenu.ChooseResearch(containerId, index, choice)))
                    .bounds(x, top + i * (BUTTON_HEIGHT + 1), width, BUTTON_HEIGHT).build();
            buttons[i].setTooltip(Tooltip.create(tooltip(improvement, skill)));
            buttons[i].active = improvement.cost() > 0;
        }
        return List.of(buttons);
    }

    /** What a tier does, and what still waits from a book. */
    private static Component tooltip(ResearchInfo improvement, int skill) {
        Component description = Component.translatable(
                Util.makeDescriptionId("civmod_improvement", improvement.id()) + ".description", improvement.percentPerTier());
        if (improvement.taught() == 0) {
            return description;
        }
        Component taught = Component.translatable("civmod.gui.settler.research.taught",
                Component.translatable("enchantment.level." + improvement.taught()));
        Component line = Component.empty().append(description).append(CommonComponents.NEW_LINE).append(taught);
        return skill < improvement.minSkill()
                ? Component.empty().append(line).append(CommonComponents.NEW_LINE)
                        .append(Component.translatable("civmod.gui.settler.research.taught_waits", improvement.minSkill()))
                : line;
    }

    /**
     * @param state the job's state
     * @return the label of the button that opens the list: the chosen improvement as its row shows it, or just "Research"
     */
    static Component openLabel(SettlerInfo.JobState state) {
        return state.research().stream().filter(ResearchInfo::chosen).findFirst()
                .map(chosen -> label(chosen, state.skill().level()))
                .orElseGet(() -> Component.translatable("civmod.gui.settler.research"));
    }

    /** "Quick Work II: 35/500", with a mark on the chosen one; the skill it waits for, or just the tier after the last one. */
    private static Component label(ResearchInfo improvement, int skill) {
        Component name = improvement.tier() == 0 ? Improvement.name(improvement.id())
                : Component.empty().append(Improvement.name(improvement.id())).append(CommonComponents.SPACE)
                        .append(Component.translatable("enchantment.level." + improvement.tier()));
        if (improvement.cost() == 0) {
            return name;
        }
        if (improvement.taught() > 0 && skill < improvement.minSkill()) {
            return Component.translatable("civmod.gui.settler.research.waiting", name,
                    Component.translatable("enchantment.level." + improvement.taught()), improvement.minSkill());
        }
        Component line = skill < improvement.minSkill()
                ? Component.translatable("civmod.gui.settler.research.needs_skill", name, improvement.minSkill())
                : Component.translatable("civmod.gui.settler.research.progress", name, improvement.exp(), improvement.cost());
        if (improvement.taught() > 0) {
            line = Component.translatable("civmod.gui.settler.research.learning", line,
                    Component.translatable("enchantment.level." + improvement.taught()));
        }
        return improvement.chosen() ? Component.translatable("civmod.gui.settler.research.chosen", line) : line;
    }
}
