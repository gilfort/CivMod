package com.gilfort.civmod.job;

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.job.Schedule.Activity;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.registry.ModItems;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * What a settler shows of what it does (vault {@code Systems/Thought Bubbles.md}): the thought bubbles of its activity
 * and its problems, sent through {@link SettlerThoughts}, the item in its hand, and the story aspect it shares once a day.
 * It chooses the held item; the shell puts it into the hand.
 */
final class SettlerDisplay {

    private final SettlerWork shell;
    private final Settler settler;
    private final SettlerThoughts thoughts;
    /** What the held item was last chosen for: it changes with the activity. */
    private @Nullable HandKey handKey;

    /** What the held item depends on (the food while eating: a meal of several items shows each in turn; the drink of a Tavern guest). */
    private record HandKey(Activity activity, @Nullable SettlerJob job, JobStatus status, Item carried) {
    }

    /**
     * @param shell    the Settler Shell
     * @param thoughts the thought bubbles of the settler
     */
    SettlerDisplay(SettlerWork shell, SettlerThoughts thoughts) {
        this.shell = shell;
        this.settler = shell.settler();
        this.thoughts = thoughts;
    }

    /**
     * Sends the thought bubbles of what changed and chooses the held item anew when what it depends on changed.
     *
     * @param activity  what the settler does
     * @param activeJob the job it works on, null for none
     * @return the item to hold now, empty while the hand stays as it is
     */
    Optional<ItemStack> observe(Activity activity, @Nullable SettlerJob activeJob) {
        JobStatus status = activeJob == null ? JobStatus.IDLE : shell.status(activeJob.jobBlock());
        thoughts.update(new SettlerThoughts.Now(activeJob, activityBubble(activity, status), problems(activeJob)), !shell.quiet());
        HandKey key = new HandKey(activity, activeJob, status,
                activity == Activity.EATING ? shell.meals().eatingItem().getItem() : shell.tavern().drinkInHand(activity).getItem());
        if (key.equals(handKey)) {
            return Optional.empty();
        }
        handKey = key;
        return Optional.of(heldItem(activity, activeJob, status));
    }

    private static @Nullable ThoughtBubble activityBubble(Activity activity, JobStatus status) {
        return switch (activity) {
            case DELIVER -> ThoughtBubble.DROP_OFF;
            case GO_TO_BED -> ThoughtBubble.BED;
            case FETCH_FOOD, WAIT_FOR_FOOD, EATING -> ThoughtBubble.EATING;
            case JOB -> switch (status) {
                case FETCHING_TOOL, FETCHING_INPUTS, COLLECTING -> ThoughtBubble.COLLECT;
                case CRAFTING -> ThoughtBubble.CRAFTING;
                case DELIVERING, UNLOADING -> ThoughtBubble.DROP_OFF;
                case ON_MISSION -> ThoughtBubble.MISSION;
                case PLAYING -> ThoughtBubble.PLAYING;
                case CARRYING_THE_DEAD, BURYING -> ThoughtBubble.CARRYING;
                default -> null;
            };
            default -> null;
        };
    }

    /**
     * Uses up the settler's chance to share a story aspect on today's day: it told one, or it was hired as a visitor today. The story
     * bubble goes at the next look.
     *
     * @param level the level
     */
    void spendStoryToday(ServerLevel level) {
        long day = shell.moment(level.getOverworldClockTime()).day();
        settler.getPast().updateChronicle(chronicle -> chronicle.withStorySpent(day));
    }

    /**
     * @param level the level
     * @return whether the settler has a story aspect to tell now (see {@link StoryShare}): it shows the story bubble, and a talk tells one
     */
    boolean sharesStory(ServerLevel level) {
        Schedule.Moment moment = shell.moment(level.getOverworldClockTime());
        return StoryShare.shares(settler, moment, shell.dayTimes(moment.day()), shell.missions().isAway());
    }

    /** The bubbles that stay on while they last: the problems now (one per kind; the first job with it gives the icon) and the story bubble. */
    private Map<ThoughtBubble, Item> problems(@Nullable SettlerJob activeJob) {
        Map<ThoughtBubble, Item> on = new EnumMap<>(ThoughtBubble.class);
        for (SettlerJob job : settler.getJobs()) {
            Job type = job.jobType();
            switch (shell.status(job.jobBlock())) {
                case NO_TOOL -> on.putIfAbsent(ThoughtBubble.NO_TOOL,
                        ToolKind.of(job).map(kind -> kind.icon().get()).orElseGet(() -> type.bubbleIcon().getItem()));
                case NO_FOOD -> on.putIfAbsent(ThoughtBubble.NO_FOOD, SettlerThoughts.problemIcon(ThoughtBubble.NO_FOOD));
                case DROP_OFF_FULL, STORAGE_FULL -> on.putIfAbsent(ThoughtBubble.DROP_OFF_FULL,
                        SettlerThoughts.problemIcon(ThoughtBubble.DROP_OFF_FULL));
                case NO_WORK_PLACE, NO_FREE_WORK_PLACE -> on.putIfAbsent(ThoughtBubble.NO_WORK_PLACE, type.icon().getItem());
                case MISSING_INPUTS -> on.putIfAbsent(ThoughtBubble.MISSING_INPUTS, missingItem(job));
                case MISSING_FUEL -> on.putIfAbsent(ThoughtBubble.MISSING_INPUTS,
                        SettlerThoughts.problemIcon(ThoughtBubble.MISSING_INPUTS));
                case BLOCKED -> on.putIfAbsent(ThoughtBubble.BLOCKED,
                        shell.workplaces().existing(job.jobBlock()).flatMap(Workplace::statusIcon).orElse(Items.BARRIER));
                default -> {
                }
            }
            GuardOffhand.addBubble(settler, job, on);
        }
        if (shell.meals().hungryNoFood()) {
            on.put(ThoughtBubble.HUNGRY_NO_FOOD,
                    SettlerThoughts.problemIcon(ThoughtBubble.HUNGRY_NO_FOOD));
        }
        if (SettlerHealing.isSevere(settler)) {
            on.put(ThoughtBubble.SEVERELY_INJURED, SettlerThoughts.problemIcon(ThoughtBubble.SEVERELY_INJURED));
        }
        if (shell.books().hasWrittenBook()) {
            on.put(ThoughtBubble.KNOWLEDGE_BOOK, ModItems.BOOK_OF_KNOWLEDGE.get());
        }
        if (settler.level() instanceof ServerLevel level && sharesStory(level)) {
            on.put(ThoughtBubble.STORY, SettlerThoughts.problemIcon(ThoughtBubble.STORY));
        }
        SettlerNeeds needs = shell.needs();
        needs.missingIcon().ifPresent(icon -> on.put(ThoughtBubble.NEED_UNMET, icon));
        if (activeJob != null && needs.tools().view(activeJob) == ToolNeeds.View.WEAK) {
            // The tool need of the worked Job: its tool, while the need is unmet.
            ToolKind.of(activeJob).ifPresent(kind -> on.put(ThoughtBubble.NEED_UNMET, kind.icon().get()));
        }
        return on;
    }

    /** The item the job waits for, else the general icon of "Missing materials". */
    private Item missingItem(SettlerJob job) {
        return Optional.ofNullable(shell.loop(job)).flatMap(loop -> loop.missingItem(job))
                .orElseGet(() -> SettlerThoughts.problemIcon(ThoughtBubble.MISSING_INPUTS));
    }

    /**
     * The item in the hand for what the settler does: working, the job's real tool or its display item (a Craftsperson
     * carrying its result shows the result, a Deliveryman its bundle on the whole tour); eating, the food in the mouth;
     * anything else (bed, drop-off, fetching) an empty hand. Always a display copy, never an inventory item.
     */
    private ItemStack heldItem(Activity activity, @Nullable SettlerJob job, JobStatus status) {
        if (activity == Activity.EATING) {
            return shell.meals().eatingItem();
        }
        ItemStack drink = shell.tavern().drinkInHand(activity);
        if (!drink.isEmpty()) {
            return drink;
        }
        Optional<ItemStack> fighting = shell.guards().fightingHand();
        if (fighting.isPresent()) {
            return fighting.get();
        }
        if (job == null) {
            return ItemStack.EMPTY;
        }
        Job type = job.jobType();
        boolean carriesResult = type.category() == JobCategory.PRODUCING
                && (activity == Activity.DELIVER || (activity == Activity.JOB && status == JobStatus.DELIVERING));
        if (carriesResult) {
            return shell.buffer(job.jobBlock()).stacks().stream().filter(stack -> !stack.isEmpty()).findFirst()
                    .map(stack -> stack.copyWithCount(1)).orElse(ItemStack.EMPTY);
        }
        if (shell.loop(job) instanceof DeliverymanLoop && (activity == Activity.DELIVER || activity == Activity.JOB)) {
            return type.displayItem().map(ItemStack::new).orElse(ItemStack.EMPTY);
        }
        if (activity != Activity.JOB || status == JobStatus.FETCHING_TOOL || status == JobStatus.FETCHING_INPUTS
                || status == JobStatus.DELIVERING) {
            return ItemStack.EMPTY;
        }
        Optional<ToolKind> kind = ToolKind.of(job);
        if (kind.isPresent()) {
            return shell.tool(job, kind.get()).map(ItemStack::copy).orElse(ItemStack.EMPTY);
        }
        if (type.category() == JobCategory.SERVICE && status != JobStatus.PLAYING && !UndertakerLoop.holdsItem(status)) {
            // A performer holds its instrument only while it plays; an Undertaker holds its bone while it carries.
            return ItemStack.EMPTY;
        }
        return type.displayItem().map(ItemStack::new).orElse(ItemStack.EMPTY);
    }
}
