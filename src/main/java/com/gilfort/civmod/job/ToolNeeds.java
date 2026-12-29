package com.gilfort.civmod.job;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;

import com.gilfort.civmod.api.GuardProfile;
import com.gilfort.civmod.api.ResourceCollectionProfile;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * The tool need of a settler (vault {@code Systems/Needs.md}, decisions of 2026-11-04): one {@link NeedState} per tool
 * Job ({@link ToolStaircase#appliesTo}, and the Guard with its weapon), judged with the skill of that Job, not with the settler's highest skill. The
 * need works like the others (grace day, downgrade of the work level of that Job, climbing back at once), only the
 * tier it is judged for is the band of that Job's capped skill and the tools it reads are the settler's belt tools of the
 * Job's kind. Kept per JobBlock together with the time of the last search of the collect inventory.
 */
public final class ToolNeeds {

    /** The collect inventory is searched at most once per in-game hour (ticks). */
    static final long SEARCH_INTERVAL = 1000L;

    /** What is kept per tool Job. */
    private static final class Entry {
        private NeedState state = NeedState.START;
        /** The game time the collect inventory may be searched again for a better tool (not saved). */
        private long searchAfter = Long.MIN_VALUE;
        /**
         * The same for the offhand gear of a Guard Job (not saved). Kept apart: a weapon search that finds nothing says
         * nothing about the gear.
         */
        private long gearSearchAfter = Long.MIN_VALUE;
        /** Whether the slot still held some of the gear when that wait started ({@link #searchGear}). */
        private boolean gearMissedHoldingSome;
        /** The same for the sidearm of a Guard Job (not saved). */
        private long sidearmSearchAfter = Long.MIN_VALUE;
    }

    /**
     * One saved entry.
     *
     * @param block the JobBlock of the Job
     * @param state its tool need state
     */
    public record Saved(BlockPos block, NeedState state) {

        public static final Codec<Saved> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                BlockPos.CODEC.fieldOf("block").forGetter(Saved::block),
                NeedState.CODEC.fieldOf("state").forGetter(Saved::state)
        ).apply(instance, Saved::new));

        /** Save codec of all entries; a save without tool needs starts with none. */
        public static final Codec<List<Saved>> LIST = CODEC.listOf();
    }

    private final Settler settler;
    private final SettlerWork shell;
    /** Keyed by JobBlock: a settler holds at most one Job per JobBlock ({@link Settler#jobAt}). */
    private final Map<BlockPos, Entry> entries = new HashMap<>();

    /**
     * @param shell the Settler Shell
     */
    ToolNeeds(SettlerWork shell) {
        this.shell = shell;
        this.settler = shell.settler();
    }

    /**
     * The check of a decision for every tool Job: at wake-up (first check of a day) and the cheap re-check of a Job that
     * can climb. Live play and catch-up take the same step.
     *
     * @param day the day
     */
    void step(long day) {
        Set<BlockPos> current = new HashSet<>();
        for (SettlerJob job : settler.getWorkingJobs()) {
            Optional<ToolKind> kind = judgedKind(job);
            if (kind.isEmpty()) {
                continue;
            }
            current.add(job.jobBlock());
            Entry entry = entries.computeIfAbsent(job.jobBlock(), block -> new Entry());
            int skill = shell.cappedLevel(job);
            int tier = NeedState.tierOf(skill);
            boolean morning = day > entry.state.checkedDay();
            if (!morning && entry.state.settled(tier)) {
                continue;
            }
            int highestMet = highestMet(kind.get(), skill);
            entry.state = morning ? entry.state.morning(day, tier, highestMet) : entry.state.climb(tier, highestMet);
        }
        entries.keySet().retainAll(current);
    }

    /**
     * Re-checks one Job at once, after the belt changed (a tool swap in catch-up): it climbs back if the need is met now.
     *
     * @param job the Job
     */
    void recheck(SettlerJob job) {
        Entry entry = entries.get(job.jobBlock());
        Optional<ToolKind> kind = judgedKind(job);
        if (entry == null || kind.isEmpty()) {
            return;
        }
        int skill = shell.cappedLevel(job);
        entry.state = entry.state.climb(NeedState.tierOf(skill), highestMet(kind.get(), skill));
    }

    /**
     * @return the highest band whose tool requirement the belt meets; a settler without any usable tool is not judged here
     *         (it has the status "No tool" and falls back to its next Job), so every band counts as met
     */
    private int highestMet(ToolKind kind, int skill) {
        ToolStaircase.Rule rule = kind.ruleOf().apply(skill);
        List<ItemStack> tools = SettlerTools.belt(settler).stream().filter(stack -> !stack.isEmpty() && kind.isTool().test(stack) && rule.allows(stack)).toList();
        return tools.isEmpty() ? NeedState.MAX_TIER : ToolStaircase.highestMet(kind.ruleOf(), skill, tools);
    }

    /**
     * @param job a Job
     * @return the kind of its tool if the staircase judges it: the axe, hoe, shovel or pickaxe of a Resource Collection Job
     *         and the weapon of a Guard Job
     */
    private static Optional<ToolKind> judgedKind(SettlerJob job) {
        return job.jobType().profile(ResourceCollectionProfile.class).filter(ToolStaircase::appliesTo).map(ToolKind::of)
                .or(() -> job.jobType().profile(GuardProfile.class).map(guard -> GuardSpecializationProfile.of(job).weapon()));
    }

    /**
     * @param job   a Job
     * @param level the capped target level of the Job
     * @return the level the settler works at in that Job: lower when its tool does not meet the requirement
     */
    int limit(SettlerJob job, int level) {
        Entry entry = entries.get(job.jobBlock());
        return entry == null ? level : entry.state.limit(level);
    }

    /**
     * @param job  the Job
     * @param time the game time
     * @return whether the collect inventory may be searched for a better tool now (no search found nothing within the
     *         last hour)
     */
    boolean searchDue(SettlerJob job, long time) {
        Entry entry = entries.get(job.jobBlock());
        return entry == null || time >= entry.searchAfter;
    }

    /**
     * A search of the collect inventory found no better tool (or the swap failed): the next one waits an hour. A search
     * that found one is not recorded, so the settler can walk there over several decisions.
     *
     * @param job  the Job
     * @param time the game time
     */
    void searched(SettlerJob job, long time) {
        entries.computeIfAbsent(job.jobBlock(), block -> new Entry()).searchAfter = time + SEARCH_INTERVAL;
    }

    /**
     * A Guard walked to its collect inventory and took nothing, neither a weapon nor its offhand gear nor a sidearm: the next
     * search for any of them waits an hour.
     *
     * @param job  the Guard Job
     * @param time the game time
     */
    void visitedInVain(SettlerJob job, long time) {
        searched(job, time);
        gearMissed(job, time, false);
        sidearmMissed(job, time);
    }

    /**
     * {@link #search(SettlerJob, long, BooleanSupplier)} for the sidearm of a Guard Job, with a waiting hour of its own: a
     * collect inventory without one says nothing about the weapon or the offhand gear.
     *
     * @param job    the Guard Job
     * @param time   the game time
     * @param search the search; answers whether a sidearm is there
     * @return whether the search ran and found one
     */
    boolean searchSidearm(SettlerJob job, long time, BooleanSupplier search) {
        Entry entry = entries.get(job.jobBlock());
        boolean due = entry == null || time >= entry.sidearmSearchAfter;
        return due && run(search, () -> false, () -> sidearmMissed(job, time));
    }

    private void sidearmMissed(SettlerJob job, long time) {
        entries.computeIfAbsent(job.jobBlock(), block -> new Entry()).sidearmSearchAfter = time + SEARCH_INTERVAL;
    }

    /**
     * {@link #search(SettlerJob, long, BooleanSupplier, BooleanSupplier)} for the offhand gear of a Guard Job, with a waiting
     * hour of its own. An hour that started while the slot still held some ends once it holds none.
     *
     * @param job       the Guard Job
     * @param time      the game time
     * @param holdsSome whether the slot holds any of the gear
     * @param search    the search of the collect inventory; answers whether the gear is there
     * @param onMiss the supply, run after a fruitless search; answers whether the gear reached the collect inventory meanwhile
     * @return whether the search ran and found the gear
     */
    boolean searchGear(SettlerJob job, long time, boolean holdsSome, BooleanSupplier search, BooleanSupplier onMiss) {
        Entry entry = entries.get(job.jobBlock());
        boolean due = entry == null || time >= entry.gearSearchAfter || !holdsSome && entry.gearMissedHoldingSome;
        return due && run(search, onMiss, () -> gearMissed(job, time, holdsSome));
    }

    private void gearMissed(SettlerJob job, long time, boolean holdsSome) {
        Entry entry = entries.computeIfAbsent(job.jobBlock(), block -> new Entry());
        entry.gearSearchAfter = time + SEARCH_INTERVAL;
        entry.gearMissedHoldingSome = holdsSome;
    }

    /**
     * Ends the wait after a fruitless search of the collect inventory: the next check searches again ("Try again").
     *
     * @param jobBlock the JobBlock of the Job
     */
    void forgetSearch(BlockPos jobBlock) {
        Entry entry = entries.get(jobBlock);
        if (entry != null) {
            entry.searchAfter = Long.MIN_VALUE;
            entry.gearSearchAfter = Long.MIN_VALUE;
            entry.sidearmSearchAfter = Long.MIN_VALUE;
        }
    }

    /**
     * The one way to search the collect inventory for a tool: runs the search only if one is due, and records a fruitless
     * search so the next waits an hour.
     *
     * @param job    the Job
     * @param time   the game time
     * @param search the search; answers whether it found (or took) a tool
     * @return whether the search ran and found a tool
     */
    boolean search(SettlerJob job, long time, BooleanSupplier search) {
        return search(job, time, search, () -> false);
    }

    /**
     * Like {@link #search(SettlerJob, long, BooleanSupplier)}; after a search that found nothing, the tool supply
     * ({@link ToolOrders}) gets its turn.
     *
     * @param job      the Job
     * @param time     the game time
     * @param search   the search; answers whether it found (or took) a tool
     * @param onMiss   runs after a fruitless search; answers whether a tool reached the collect inventory meanwhile, which
     *                 starts no waiting hour, so the next check looks again
     * @return whether the search ran and found a tool
     */
    boolean search(SettlerJob job, long time, BooleanSupplier search, BooleanSupplier onMiss) {
        return searchDue(job, time) && run(search, onMiss, () -> searched(job, time));
    }

    /** One search that is due; a fruitless one that the supply cannot make good starts the wait. */
    private static boolean run(BooleanSupplier search, BooleanSupplier onMiss, Runnable startWait) {
        boolean found = search.getAsBoolean();
        if (!found && !onMiss.getAsBoolean()) {
            startWait.run();
        }
        return found;
    }

    /** How a tool Job's tool need looks to the player. */
    public enum View {
        /** The settler has a usable tool and the need is met. */
        HAPPY,
        /** It has a usable tool that is too weak for its skill: the need is unmet. */
        WEAK,
        /** It has no usable tool: the status "No tool" speaks, the tool need does not judge it. */
        NONE
    }

    /**
     * @param job a Job
     * @return the tool band (1-{@value NeedState#MAX_TIER}) of the settler's skill in that Job if it is a tool Job, else 0
     */
    int band(SettlerJob job) {
        return judgedKind(job).isPresent() ? NeedState.tierOf(shell.cappedLevel(job)) : 0;
    }

    /**
     * @param job a tool Job
     * @return whether its tool need is unmet: on a grace day, or the work level is lowered
     */
    boolean unmet(SettlerJob job) {
        Entry entry = entries.get(job.jobBlock());
        return entry != null && (entry.state.inGrace() || entry.state.workTier() < NeedState.MAX_TIER);
    }

    /**
     * @param job a tool Job
     * @return how the tool need shows
     */
    View view(SettlerJob job) {
        if (shell.tool(job).isEmpty()) {
            return View.NONE;
        }
        return unmet(job) ? View.WEAK : View.HAPPY;
    }

    /**
     * @return the names of the unmet tool needs, each with its Job: those a row of the Needs tab shows as unmet
     */
    List<Component> missing() {
        return settler.getWorkingJobs().stream().filter(job -> judgedKind(job).isPresent() && view(job) != View.HAPPY)
                .<Component>map(job -> Component.translatable("civmod.need.tool.of", job.jobType().displayName())).distinct().toList();
    }

    /**
     * @return the Needs tab rows: one per tool Job, in the tier of the Job's skill
     */
    List<NeedsReport.Row> rows() {
        List<NeedsReport.Row> rows = new ArrayList<>();
        for (SettlerJob job : settler.getWorkingJobs()) {
            Optional<ToolKind> kind = judgedKind(job);
            if (kind.isPresent()) {
                rows.add(ToolTexts.row(NeedState.tierOf(shell.cappedLevel(job)), job.jobType().displayName(),
                        new ItemStack(kind.get().icon().get()), view(job)));
            }
        }
        return rows;
    }

    /**
     * @return the states to save
     */
    List<Saved> snapshot() {
        return entries.entrySet().stream().map(entry -> new Saved(entry.getKey(), entry.getValue().state)).toList();
    }

    /**
     * @param saved the saved states
     */
    void restore(List<Saved> saved) {
        entries.clear();
        for (Saved one : saved) {
            Entry entry = new Entry();
            entry.state = one.state();
            entries.put(one.block(), entry);
        }
    }
}
