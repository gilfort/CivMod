package com.gilfort.civmod.api;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import org.jetbrains.annotations.ApiStatus;

import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;

/**
 * A work step of a Producing Job's own (vault {@code Systems/Producing Jobs.md}): the Job claims requests that no pattern
 * serves and makes them itself, instead of crafting from a pattern. A profile returns it from
 * {@link ProducingProfile#ownStep()}.
 * <p>
 * CivMod's Producing loop keeps everything around the step: the request claim, fetching the {@linkplain Plan#inputs()
 * inputs} from the Clerk (or waiting for input deliveries), the work time at the station of the day (the shared speed
 * formula × the Job factor), the buffer, fatigue, EXP and XP, the status and thought bubbles ("Missing inputs"), sub-requests for
 * missing inputs, the delivery to the posting Clerk, and catch-up. The step only decides what it serves, what one
 * execution needs and what it makes.
 * <p>
 * A step that claims a request wins over the Job's patterns: a request it claims is never crafted from a pattern. One
 * execution makes one item of the request (or of the idle product). A step runs no Mastery roll and has no tool wear.
 */
@ApiStatus.Experimental
public interface OwnStep {

    /**
     * What a step knows about the settler that works it.
     *
     * @param level    the level
     * @param skill    the settler's effective skill level in the Job
     * @param random   the settler's random source
     * @param catchUp  whether this is catch-up (take the mean instead of rolling)
     * @param jobBlock the JobBlock the settler works at
     * @param station  the station of the day the step is worked at
     */
    record Context(ServerLevel level, int skill, RandomSource random, boolean catchUp, BlockPos jobBlock, BlockPos station) {
    }

    /**
     * What a round of the step makes.
     *
     * @param product    what counts as the made thing: what the round delivers to the Clerk and counts against the request
     * @param inputs     what one execution takes out of the buffer (the same thing twice: two items); the loop fetches
     *                   {@code executions} times this from the Clerk
     * @param executions how many executions the round makes at most; 0 means nothing to do now
     * @param workTime   operations one execution takes (an operation lasts as long as the shared speed formula × job
     *                   factor says)
     * @param seed       a number the step draws while planning and gets back in {@link #execute}, so that the plan and
     *                   the execution agree on what was drawn (a random seed); 0 if the step needs none
     */
    record Plan(Predicate<ItemStack> product, List<ItemKey> inputs, int executions, double workTime, long seed) {

        /**
         * @param product    what counts as the made thing
         * @param inputs     what one execution takes
         * @param executions how many executions at most
         * @param workTime   operations one execution takes
         */
        public Plan(Predicate<ItemStack> product, List<ItemKey> inputs, int executions, double workTime) {
            this(product, inputs, executions, workTime, 0L);
        }

        /**
         * @param count how many executions
         * @return this plan with another number of executions (the loop limits it to what the stock covers)
         */
        public Plan withExecutions(int count) {
            return new Plan(product, inputs, count, workTime, seed);
        }

        /**
         * @param product    what counts as the made thing
         * @param inputs     what one execution takes
         * @param executions how many executions at most
         * @return a plan whose execution takes 1 operation
         */
        public static Plan of(Predicate<ItemStack> product, List<ItemKey> inputs, int executions) {
            return new Plan(product, List.copyOf(inputs), executions, 1.0);
        }
    }

    /**
     * @param level   the level
     * @param request an open request
     * @return whether the step makes it (the Job's patterns then do not serve it)
     */
    boolean claims(ServerLevel level, Request request);

    /**
     * Plans the executions for a request the step claims. The loop fetches the inputs, limits the executions to what the
     * stock covers and the buffer holds, and reports what is missing on the request (and asks the settlement for it with
     * sub-requests) when not even one execution is covered.
     *
     * @param context the settler and the moment
     * @param request the claimed request
     * @param have    what the settler can reach for it: its buffer and the stock, by thing
     * @return the plan; at most {@link Request#amount()} executions are made
     */
    Plan plan(Context context, Request request, Map<ItemKey, Integer> have);

    /**
     * Own work without a request, taken up when no request is open that the Job can serve (like "Always produce"): the
     * result goes to the Home Clerk. When its inputs are not in stock the status is "Missing inputs" and the Home Clerk is asked
     * for the missing inputs that a producer can make (a request without a parent request).
     *
     * @param context the settler and the moment
     * @param have    what the settler can reach for it: its buffer and the stock, by thing
     * @return the plan, empty if there is nothing to make (the default)
     */
    default Optional<Plan> idle(Context context, Map<ItemKey, Integer> have) {
        return Optional.empty();
    }

    /**
     * Executes the step once in the settler's buffer: the {@linkplain Plan#inputs() inputs} are already taken out.
     *
     * @param context  the settler and the moment
     * @param plan     the plan of the round, as the loop kept it (its {@link Plan#seed()} is the one {@link #plan} or
     *                 {@link #idle} drew)
     * @param station  the station of the day the step is worked at
     * @param consumed the inputs taken out, in the order of {@link Plan#inputs()}
     * @return what goes into the buffer: the made thing, and inputs it did not use up; what does not match
     *         {@link Plan#product()} is delivered to the Clerk with the product, no more than this. A step that can make nothing
     *         (the world changed since it planned) returns the inputs and no product: the loop then counts no execution, pays
     *         no EXP or XP and ends the round
     */
    List<ItemStack> execute(Context context, Plan plan, BlockPos station, List<ItemStack> consumed);

    /**
     * The XP one execution earns (vault {@code Systems/Settler XP.md}); a pack's {@code xp} list replaces it.
     *
     * @param context  the settler and the moment
     * @param produced what the execution put into the buffer
     * @return the XP, by default none
     */
    default XpGain xp(Context context, List<ItemStack> produced) {
        return XpGain.NONE;
    }
}
