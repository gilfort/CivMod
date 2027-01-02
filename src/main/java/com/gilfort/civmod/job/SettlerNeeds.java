package com.gilfort.civmod.job;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.api.Entertain;
import com.gilfort.civmod.entertainment.Entertainment;
import com.gilfort.civmod.entertainment.EntertainmentRules;
import com.gilfort.civmod.luxury.HomeSurvey;
import com.gilfort.civmod.luxury.Luxury;
import com.gilfort.civmod.luxury.LuxuryPossessions;
import com.gilfort.civmod.luxury.LuxuryRules;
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
    private final LuxuryOrders luxuryOrders = new LuxuryOrders();
    private NeedState state = NeedState.START;
    private Entertainment entertainment = Entertainment.START;
    private Luxury luxury = Luxury.START;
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
        check(level, day, dayTime, foodPoint);
        // Also picks up a skill level or a JobBlock level that changed since the last check.
        settler.syncTier();
    }

    private void check(ServerLevel level, long day, long dayTime, BooleanSupplier foodPoint) {
        // Before the return: what lies in a luxury slot runs out for the homeless too.
        LuxuryPossessions.age(shell, settler.getInventory(), day);
        if (settler.isHomeless() || !Participation.NEEDS.includes(settler)) {
            return;
        }
        entertainment = entertainment.decayed(day, EntertainmentRules.get());
        tools.step(day);
        lookAtHome(level, day);
        int tier = tier();
        // Before the check: yesterday's wear and the pieces the collect inventory holds count for today.
        settler.getClothing().step(level, day, dayTime, tier);
        luxuryOrders.step(level, settler, day, dayTime, tier);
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

    /**
     * The home part of the luxury score, looked at once a day at wake-up. A settler without an own bed has none; while its
     * surroundings are not loaded, what was seen last stays.
     */
    private void lookAtHome(ServerLevel level, long day) {
        if (day <= luxury.day() || settler.isChild()) {
            return;
        }
        shell.rest().ownBed(level).map(bed -> HomeSurvey.of(level, bed, LuxuryRules.get())).orElseGet(() -> Optional.of(Set.of()))
                .ifPresent(home -> luxury = luxury.withHome(day, home));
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
     * @return the tier the settler works in now: its tier, lower after a downgrade
     */
    int workingTier() {
        return Math.min(state.workTier(), tier());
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
     * Runs the need check of a decision on a given day, at the settler's day time now (tests; live it runs in every decision).
     *
     * @param level the level
     * @param day   the day
     */
    void checkNow(ServerLevel level, long day) {
        long dayTime = shell.moment(level.getOverworldClockTime()).dayTime();
        SettlerMeals.FoodLookup foodLookup = shell.meals().lookup(level, dayTime);
        step(level, day, dayTime, foodLookup::hasFood);
    }

    /**
     * @param level the level
     * @return all needs as the Needs tab shows them now
     */
    NeedsReport report(ServerLevel level) {
        Need.Context context = contextNow(level);
        List<NeedsReport.Row> rows = new ArrayList<>(Needs.rowsFor(settler).stream().map(need -> {
            Need.Check check = Needs.check(need, context);
            return new NeedsReport.Row(need.tier(), need.name(), check.met(), check.detail(), check.requirement(), check.icons(),
                    check.tooltip());
        }).toList());
        rows.addAll(tools.rows());
        return new NeedsReport(workingTier(), rows);
    }

    /**
     * The needs that count for the reputation of the settlement ({@code Inns}): the needs of the tiers up to the one the settler's
     * work is in (not the hunger of the food need, which it can ease by itself) and one tool need per tool Job it has a tool for.
     * Needs that do not exist yet are not counted, so the reputation is not high by default.
     *
     * @param level the level
     * @return how many of them are met now
     */
    NeedTally tally(ServerLevel level) {
        int tier = tier();
        Need.Context context = context(level, shell.moment(level.getOverworldClockTime()).day(), () -> false);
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
     * @param level the level
     * @return whether a need of its tier or below is unmet now. Tool needs do not count: they are a matter of work. A grace day
     *         does not count as met
     */
    boolean missesNeed(ServerLevel level) {
        return unmetInTier(contextNow(level)).findAny().isPresent();
    }

    /**
     * @param level the level
     * @return the names of the needs missing now: those of the settler's tier and below, each name once, and the tool needs
     */
    List<Component> missing(ServerLevel level) {
        return missing(contextNow(level));
    }

    private List<Component> missing(Need.Context context) {
        return Stream.concat(unmetInTier(context).map(Need::name).distinct(), tools.missing().stream()).toList();
    }

    private Stream<Need> unmetInTier(Need.Context context) {
        int tier = tier();
        return Needs.ALL.stream().filter(need -> need.tier() <= tier && !Needs.check(need, context).met());
    }

    /** The context of a check now: the settler's day, and whether a food point has food at its day time. */
    private Need.Context contextNow(ServerLevel level) {
        Schedule.Moment moment = shell.moment(level.getOverworldClockTime());
        SettlerMeals.FoodLookup foodLookup = shell.meals().lookup(level, moment.dayTime());
        return context(level, moment.day(), foodLookup::hasFood);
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

    /**
     * @return the settler's luxury (saved with it)
     */
    Luxury luxury() {
        return luxury;
    }

    /**
     * @param luxury the luxury to keep
     */
    void setLuxury(Luxury luxury) {
        this.luxury = luxury;
    }

    /**
     * Adds points of Entertainment from a Service act, once per day and kind of act ({@link Entertainment#addCapped}).
     *
     * @param points the points to add
     * @param cap    the daily cap of the act's kind
     * @param day    the settler day of the act
     */
    void entertain(double points, Entertain.Cap cap, long day) {
        entertainment = entertainment.addCapped(points, cap, day);
    }

    /**
     * @param day the day of a Tavern evening whose record bubble is settled (saved with the Entertainment)
     */
    void markRecord(long day) {
        entertainment = entertainment.markRecord(day);
    }

    /**
     * @param day the settler day of an evening
     * @return how many drinks the settler took at the Tavern that evening
     */
    int drinksOn(long day) {
        return entertainment.drinks().on(day);
    }

    /**
     * @param day the settler day of the evening: counts a drink taken at the counter
     */
    void countDrinkTaken(long day) {
        entertainment = entertainment.tookDrink(day);
    }

    /**
     * @param points the Entertainment the finished drink gives
     * @param day    the settler day of the evening
     */
    void countDrinkDrunk(double points, long day) {
        entertainment = entertainment.drankDrink(points, day);
    }
}
