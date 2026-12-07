package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.Optional;

import com.gilfort.civmod.guard.GuardEffectRules;
import com.gilfort.civmod.guard.GuardEffectRules.ControlRules;
import com.gilfort.civmod.guard.GuardTrades;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.DayClock;

import net.minecraft.server.level.ServerLevel;

/**
 * The Control trades one settler makes as a Guard (vault {@code Systems/Needs.md}, "Guards"): once an in-game hour, while it
 * stands at a stop and has trades left, it takes Entertainment from the nearest eligible settler it sees and gives it a point of
 * Control. A trade is instant, shows nothing and stops nobody. Live only: a catch-up makes none. One look at the entities around
 * the Guard per search, nothing per tick.
 */
public final class ControlTrades {

    private final Settler guard;
    /** The trades of the day (saved with the settler). */
    private GuardTrades trades = GuardTrades.NONE;

    ControlTrades(Settler guard) {
        this.guard = guard;
    }

    /**
     * @return the trades of the day, to be saved with the settler
     */
    public GuardTrades saved() {
        return trades;
    }

    /**
     * @param saved the trades loaded with the settler
     */
    public void restore(GuardTrades saved) {
        trades = saved;
    }

    /** Every tick of the settler: searches when its hour has come round. */
    void step(ServerLevel level) {
        if (GuardEffectRules.get().control().searchDue(level.getGameTime(), guard.getId())) {
            searchNow(level);
        }
    }

    /**
     * One search, as the Guard makes it once an in-game hour: nothing happens unless it stands at a stop, has a trade left today
     * and sees a settler to trade with.
     *
     * @param level the level
     */
    public void searchNow(ServerLevel level) {
        SettlerWork work = guard.getWork();
        if (!work.standsAtGuardStop() || work.hasPendingCatchUp()) {
            return;
        }
        ControlRules rules = GuardEffectRules.get().control();
        long day = DayClock.day(level);
        // A Guard at a stop works its Guard Job.
        int skill = work.activeJob().map(work::effectiveLevel).orElseThrow(() -> new IllegalStateException("Settler " + guard.getUUID()
                + " stands at a Guard stop without an active Job: activity " + work.activity() + ", jobs " + guard.getJobs()));
        if (trades.usedOn(day) < rules.tradesPerDay(skill)) {
            partner(level, rules, rules.reach(skill), day).ifPresent(partner -> trade(partner, rules, day));
        }
    }

    /** The nearest eligible settler in reach and in sight; sight is checked from the nearest on, until one is seen. */
    private Optional<Settler> partner(ServerLevel level, ControlRules rules, double reach, long day) {
        return level.getEntitiesOfClass(Settler.class, guard.getBoundingBox().inflate(reach),
                        other -> guard.distanceToSqr(other) <= reach * reach && trades.withOn(other.getUUID(), day) < rules.limitPerSettler()
                                && eligible(other, rules))
                .stream()
                .sorted(Comparator.comparingDouble(guard::distanceToSqr))
                .filter(guard::hasLineOfSight)
                .findFirst();
    }

    /**
     * A settler of the Guard's settlement that is awake and not on a mission, neither a visitor nor of the Guard class (so never
     * the Guard itself), caught up, and with the Entertainment a trade takes.
     */
    private boolean eligible(Settler other, ControlRules rules) {
        SettlerWork work = other.getWork();
        return other.isAlive() && other.getSettlementId() == guard.getSettlementId() && !other.isVisitor()
                && !GuardDuty.holdsGuardJob(other) && work.awakeAndNotOnMission() && !work.hasPendingCatchUp()
                && work.entertainment().value() >= rules.tradeSize();
    }

    private void trade(Settler partner, ControlRules rules, long day) {
        SettlerWork work = partner.getWork();
        work.setEntertainment(work.entertainment().tradedAway(rules.tradeSize()));
        work.setControl(work.control().add(1, day));
        trades = trades.add(partner.getUUID(), day);
    }
}
