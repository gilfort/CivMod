package com.gilfort.civmod.job;

import java.util.List;
import java.util.Set;

import com.gilfort.civmod.luxury.HomePart;
import com.gilfort.civmod.luxury.Luxury;
import com.gilfort.civmod.luxury.LuxuryPossessions;
import com.gilfort.civmod.luxury.LuxuryRules;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * The luxury need of a tier from 3 on (vault {@code Systems/Needs.md}): the settler's score reaches the tier's threshold of
 * {@link LuxuryRules}. Guards have it too.
 */
final class LuxuryNeed implements Need {

    private final int tier;

    /**
     * @param tier the tier the need belongs to (3 or higher)
     */
    LuxuryNeed(int tier) {
        this.tier = tier;
    }

    @Override
    public int tier() {
        return tier;
    }

    @Override
    public Component name() {
        return Component.translatable("civmod.need.luxury");
    }

    @Override
    public Item icon() {
        return Items.PAINTING;
    }

    @Override
    public Check check(Context context) {
        LuxuryRules rules = LuxuryRules.get();
        Luxury luxury = context.settler().getWork().luxury();
        int score = luxury.score(rules);
        Component detail = Component.translatable("civmod.need.luxury.detail", score, rules.threshold(tier));
        return new Check(score >= rules.threshold(tier), detail, List.of(), tooltip(context, luxury, rules));
    }

    private static Component tooltip(Context context, Luxury luxury, LuxuryRules rules) {
        MutableComponent lines = Component.translatable("civmod.need.luxury.tooltip.home", luxury.homePoints(rules), rules.homeCap());
        if (context.rest().sleepsInOwnBed(context.level())) {
            for (HomePart part : HomePart.values()) {
                lines.append("\n").append(line("part." + part.getSerializedName(), luxury.home().contains(part) ? rules.points(part) : 0,
                        rules.points(part)));
            }
        } else {
            lines.append("\n").append(Component.translatable("civmod.need.luxury.tooltip.no_bed"));
        }
        lines.append("\n").append(Component.translatable("civmod.need.luxury.tooltip.possessions",
                Math.min(rules.possessionsCap(), luxury.possessions()), rules.possessionsCap()));
        Set<String> owned = LuxuryPossessions.owned(context.settler().getInventory(), rules);
        rules.possessions().keySet().stream().sorted().forEach(group -> {
            int points = rules.possessions().get(group).points();
            lines.append("\n").append(line("group." + group, owned.contains(group) ? points : 0, points));
        });
        return lines;
    }

    /** One line of the tooltip: a part of the home or a group of possessions, with the points it gives of those it can give. */
    private static Component line(String nameKey, int points, int possible) {
        return Component.translatable("civmod.need.luxury.tooltip.part", Component.translatable("civmod.need.luxury." + nameKey), points,
                possible);
    }
}
