package com.gilfort.civmod.job;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.entertainment.Entertainment;
import com.gilfort.civmod.entertainment.EntertainmentRules;
import com.gilfort.civmod.npc.Participation;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.SettlementRoster;
import com.google.common.base.Suppliers;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;

/**
 * The need tier of a settler for the Settler Shell (vault {@code Systems/Needs.md}): the full check once per day at
 * wake-up, the cheap re-check in the 5 s decision step (only a settler that can climb asks its needs), the complaints,
 * and the limit on the level the settler works at. Live play and catch-up take the same {@link #step}.
 */
final class SettlerNeeds {

    /** Players within this distance get the message. */
    private static final double COMPLAIN_RANGE = 32.0;

    private final SettlerWork shell;
    private final Settler settler;
    private final ToolNeeds tools;
    private NeedState state = NeedState.START;
    private Entertainment entertainment = Entertainment.START;
    /** The need the settler complains about (not saved: found again by the re-check of a grace day). */
    private @Nullable Need missing;
    /** The item of the missing need's thought bubble, read when it was found (a clothing need shows the piece that is missing). */
    private @Nullable Item missingIcon;

    /**
     * @param shell the Settler Shell
     */
    SettlerNeeds(SettlerWork shell) {
        this.shell = shell;
        this.settler = shell.settler();
        this.tools = new ToolNeeds(shell);
    }

    /**
     * @return the tool needs, one per tool Job (judged with the skill of that Job)
     */
    ToolNeeds tools() {
        return tools;
    }

    /**
     * The check of a decision: the full one on the first decision of a day, else the re-check.
     *
     * @param level     the level
     * @param day       the day
     * @param dayTime   the day time of the check
     * @param foodPoint whether a food point has food for the settler now
     */
    void step(ServerLevel level, long day, long dayTime, BooleanSupplier foodPoint) {
        if (settler.isHomeless() || !Participation.NEEDS.includes(settler)) {
            return;
        }
        entertainment = entertainment.decayed(day, EntertainmentRules.get());
        tools.step(day);
        int tier = tier();
        // Before the check: yesterday's wear and the pieces the collect inventory holds count for today.
        settler.getClothing().step(level, day, dayTime, tier);
        boolean morning = day > state.checkedDay();
        if (!morning && state.settled(tier)) {
            return;
        }
        Need.Context context = context(level, day, foodPoint);
        Optional<Need> unmet = Needs.firstUnmet(context);
        int highestMet = Needs.highestMet(unmet);
        NeedState before = state;
        state = morning ? state.morning(day, tier, highestMet) : state.climb(tier, highestMet);
        missing = state.inGrace() ? unmet.orElse(null) : null;
        missingIcon = missing == null ? null : missing.icon(context);
        if (morning || !state.equals(before)) {
            // The settlement keeps it for the Roster, also once the settler is unloaded.
            SettlementRoster.record(settler, missing(context));
        }
        if (morning && missing != null && !shell.quiet()) {
            complain(level, missing);
        }
    }

    private void complain(ServerLevel level, Need need) {
        Component message = Component.translatable("civmod.settler.need_message", settler.getName(), need.name());
        for (net.minecraft.server.level.ServerPlayer player : level.players()) {
            if (player.distanceToSqr(settler) <= COMPLAIN_RANGE * COMPLAIN_RANGE) {
                player.sendOverlayMessage(message);
            }
        }
    }

    /**
     * @return the settler's tier: the highest capped target level among its current jobs decides
     */
    int tier() {
        return NeedState.tierOf(settler.getJobs().stream().mapToInt(shell::cappedLevel).max().orElse(1));
    }

    /**
     * @param job   a Job
     * @param level the capped target level of that Job
     * @return the level the settler works at instead: lower with an unmet need, and in a tool Job with an unmet tool need
     */
    int limit(SettlerJob job, int level) {
        return tools.limit(job, state.limit(level));
    }

    /**
     * @return the item of the need the settler complains about, if any
     */
    Optional<Item> missingIcon() {
        return Optional.ofNullable(missingIcon);
    }

    /**
     * @param level     the level
     * @param day       the day
     * @param foodPoint whether a food point has food for the settler now
     * @return all needs as they are now
     */
    NeedsReport report(ServerLevel level, long day, BooleanSupplier foodPoint) {
        Need.Context context = context(level, day, foodPoint);
        List<NeedsReport.Row> rows = new ArrayList<>(Needs.rowsFor(settler).stream().map(need -> {
            Need.Check check = Needs.check(need, context);
            return new NeedsReport.Row(need.tier(), need.name(), check.met(), check.detail(), check.requirement(), check.icons(),
                    check.tooltip());
        }).toList());
        rows.addAll(tools.rows());
        return new NeedsReport(Math.min(state.workTier(), tier()), rows);
    }

    /**
     * The needs that count for the reputation of the settlement ({@code Inns}): the needs of the tiers up to the one the settler's
     * work is in (not the hunger of the food need, which it can ease by itself) and one tool need per tool Job it has a tool for.
     * Needs that do not exist yet are not counted, so the reputation is not high by default.
     *
     * @param level the level
     * @param day   the day
     * @return how many of them are met
     */
    NeedTally tally(ServerLevel level, long day) {
        int tier = tier();
        Need.Context context = context(level, day, () -> false);
        int met = 0;
        int total = 0;
        for (Need need : Needs.ALL) {
            if (need != Needs.FOOD && need.tier() <= tier) {
                total++;
                met += Needs.check(need, context).met() ? 1 : 0;
            }
        }
        for (SettlerJob job : settler.getJobs()) {
            if (tools.band(job) > 0 && tools.view(job) != ToolNeeds.View.NONE) {
                total++;
                met += tools.view(job) == ToolNeeds.View.HAPPY ? 1 : 0;
            }
        }
        return new NeedTally(met, total);
    }

    /**
     * @param level     the level
     * @param day       the day
     * @param foodPoint whether a food point has food for the settler now
     * @return whether a need of its tier or below is unmet now. Tool needs do not count: they are a matter of work. A grace day
     *         does not count as met
     */
    boolean missesNeed(ServerLevel level, long day, BooleanSupplier foodPoint) {
        return unmetInTier(context(level, day, foodPoint)).findAny().isPresent();
    }

    /**
     * @param level     the level
     * @param day       the day
     * @param foodPoint whether a food point has food for the settler now
     * @return the names of the needs missing now: those of the settler's tier and below, each name once, and the tool needs
     */
    List<Component> missing(ServerLevel level, long day, BooleanSupplier foodPoint) {
        return missing(context(level, day, foodPoint));
    }

    private List<Component> missing(Need.Context context) {
        return Stream.concat(unmetInTier(context).map(Need::name).distinct(), tools.missing().stream()).toList();
    }

    private Stream<Need> unmetInTier(Need.Context context) {
        int tier = tier();
        return Needs.ALL.stream().filter(need -> need.tier() <= tier && !Needs.check(need, context).met());
    }

    private Need.Context context(ServerLevel level, long day, BooleanSupplier foodPoint) {
        return new Need.Context(level, day, settler, shell.meals(), shell.rest(), foodPoint,
                Suppliers.memoize(() -> Guarded.of(level, settler, shell.rest())));
    }

    /**
     * @return the state to save
     */
    NeedState state() {
        return state;
    }

    /**
     * @param saved the saved state
     */
    void restore(NeedState saved) {
        state = saved;
    }

    /**
     * @return the settler's Entertainment (saved with it)
     */
    Entertainment entertainment() {
        return entertainment;
    }

    /**
     * @param entertainment the Entertainment to keep
     */
    void setEntertainment(Entertainment entertainment) {
        this.entertainment = entertainment;
    }
}
