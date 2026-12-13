package com.gilfort.civmod.job;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.api.OwnStep;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;

import net.minecraft.world.item.ItemStack;

/**
 * The decisions around the own work step of a Producing Job (vault {@code Systems/Producing Jobs.md}): how many of the
 * step's executions the stock covers, and taking the inputs of one execution out of the buffer. The Producing loop does the
 * rest of the round (claim, fetch, work, deliver) as for a pattern.
 */
final class OwnWork {

    /** The always-produce skip slot of the step's work without a request (a pattern's slot is 0 or more). */
    static final int IDLE_SLOT = -1;

    /**
     * The skip slot of the step's work without a request while its inputs are missing: the step is not asked again (for the Enchanter
     * that is a scan of the enchanting table) until the skip ends; the status stays "Missing inputs".
     */
    static final int MISSING_SLOT = -2;

    private OwnWork() {
    }

    /**
     * What a round of the step can do.
     *
     * @param executions how many executions the round makes; 0 if not even one is covered
     * @param takes      what is fetched, by thing
     * @param missing    what one execution lacks when none is covered, empty otherwise
     */
    record Cover(int executions, Map<ItemKey, Integer> takes, List<Request.Missing> missing) {
    }

    /**
     * @param plan   the step's plan
     * @param wanted the most executions wanted (the request's amount, the claim)
     * @param held   what the buffer holds
     * @param stock  what can be fetched
     * @param room   how many items the buffer can still take
     * @return the executions the inputs cover and the buffer holds, and what is fetched for them
     */
    static Cover cover(OwnStep.Plan plan, int wanted, Map<ItemKey, Integer> held, Map<ItemKey, Integer> stock, int room) {
        Map<ItemKey, Integer> perExecution = new LinkedHashMap<>();
        plan.inputs().forEach(input -> perExecution.merge(input, 1, Integer::sum));
        int executions = Math.max(0, Math.min(plan.executions(), wanted));
        for (Map.Entry<ItemKey, Integer> input : perExecution.entrySet()) {
            executions = Math.min(executions, reach(input.getKey(), held, stock) / input.getValue());
        }
        Map<ItemKey, Integer> takes = takes(perExecution, executions, held);
        while (executions > 0 && total(takes) > room) {
            takes = takes(perExecution, --executions, held);
        }
        List<Request.Missing> missing = new ArrayList<>();
        if (executions == 0 && plan.executions() > 0 && wanted > 0) {
            perExecution.forEach((input, count) -> {
                int lacking = count - reach(input, held, stock);
                if (lacking > 0) {
                    missing.add(new Request.Missing(input, lacking));
                }
            });
        }
        return new Cover(executions, takes, List.copyOf(missing));
    }

    private static int reach(ItemKey input, Map<ItemKey, Integer> held, Map<ItemKey, Integer> stock) {
        return held.getOrDefault(input, 0) + stock.getOrDefault(input, 0);
    }

    /** What has to be fetched for some executions: the inputs the buffer does not hold. */
    private static Map<ItemKey, Integer> takes(Map<ItemKey, Integer> perExecution, int executions, Map<ItemKey, Integer> held) {
        Map<ItemKey, Integer> takes = new LinkedHashMap<>();
        perExecution.forEach((input, count) -> {
            int fetched = count * executions - held.getOrDefault(input, 0);
            if (fetched > 0) {
                takes.put(input, fetched);
            }
        });
        return takes;
    }

    private static int total(Map<ItemKey, Integer> counts) {
        return counts.values().stream().mapToInt(Integer::intValue).sum();
    }

    /**
     * The inputs of one execution out of the buffer.
     *
     * @param consumed the stacks taken, in the order of the plan's inputs; everything taken goes back if one is missing
     * @param missing  the first input the buffer lacks
     */
    record Taken(List<ItemStack> consumed, Optional<ItemKey> missing) {
    }

    /**
     * @param buffer the Job's buffer
     * @param inputs what one execution takes
     * @return what was taken, or the first input that is gone (then nothing was taken)
     */
    static Taken takeInputs(JobBuffer buffer, List<ItemKey> inputs) {
        List<ItemStack> consumed = new ArrayList<>();
        for (ItemKey input : inputs) {
            ItemStack one = buffer.takeOne(input::matches);
            if (one.isEmpty()) {
                consumed.forEach(buffer::add);
                return new Taken(List.of(), Optional.of(input));
            }
            consumed.add(one);
        }
        return new Taken(consumed, Optional.empty());
    }
}
