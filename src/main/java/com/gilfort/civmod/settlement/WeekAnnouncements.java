package com.gilfort.civmod.settlement;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.ownership.Ownership;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Tells the players of a settlement that a good or bad week starts (vault {@code Systems/Resource Collection Jobs.md}): the settler
 * of the Job with the highest level says so in chat. A week is dealt with on the morning of its first day, once, whether or not
 * anybody can say or hear it; a start that was missed is not told later.
 */
public final class WeekAnnouncements {

    private WeekAnnouncements() {
    }

    /**
     * Announces the weeks that start on a day.
     *
     * @param level      the settlement's dimension
     * @param settlement the settlement
     * @param day        today ({@link DayClock})
     * @param online     the players who are online; those who may manage the settlement hear it
     */
    public static void announce(ServerLevel level, Settlement settlement, long day, List<ServerPlayer> online) {
        SettlementData data = SettlementData.get(level);
        for (JobWeek week : JobWeeks.running(data, settlement, day, level.getRandom())) {
            if (week.startDay() == day && !week.announced()) {
                JobWeeks.markAnnounced(data, settlement, week);
                line(settlement, week).ifPresent(line -> online.stream()
                        .filter(player -> Ownership.mayManage(level, settlement, player))
                        .forEach(player -> player.sendSystemMessage(line)));
            }
        }
    }

    /** What the speaker says, empty without a settler in the Job; apprentices and helping Laborers do not have it. */
    private static Optional<Component> line(Settlement settlement, JobWeek week) {
        return settlement.blocks().stream()
                .flatMap(block -> block.assignees().stream())
                .filter(assignee -> assignee.job().id().equals(week.job()))
                .max(Comparator.comparingInt(assignee -> skillLevel(settlement, assignee, week.job())))
                .map(speaker -> Component.translatable("civmod.talk.line",
                        settlement.rosterEntry(speaker.id()).map(RosterEntry::name).orElseGet(() -> Component.literal(speaker.name())),
                        Component.translatable(week.good() ? "civmod.week.announce.good" : "civmod.week.announce.bad",
                                speaker.job().displayName(), week.length())));
    }

    /** The level as the settlement last saw it, which also covers a settler that is not loaded. */
    private static int skillLevel(Settlement settlement, SettlementBlock.Assignee assignee, Identifier job) {
        return settlement.rosterEntry(assignee.id()).stream()
                .flatMap(entry -> entry.jobs().stream())
                .filter(held -> held.job().equals(job))
                .mapToInt(RosterEntry.JobLevel::level)
                .findFirst()
                .orElse(0);
    }
}
