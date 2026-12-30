package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

import com.gilfort.civmod.api.ResourceCollectionProfile;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Producers;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.Holds;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.transfer.item.ItemResource;

/**
 * What a Job's work uses up, fetched like a tool ({@link ToolOrders}): the Animal Farmer's food and shears (vault
 * {@code Jobs/Animal Farmer.md}, decisions of 2026-11-15) and the stocks of the Doctor ({@link DoctorSupply}) and the Researcher ({@link ResearcherSupply}). A thing that lies
 * in the Home Clerk's store is held for the settler first; otherwise a request goes to the Home Clerk, reserved for the
 * settler, for the first item of the kind a producer of the settlement can make (or the first one when none can). The
 * result waits in the Clerk and {@link HeldSupply} carries it into the collect inventory. {@link Rest} says what becomes of
 * the rest where the store has only a part.
 * <p>
 * The store is looked into also while a request is open: no producer takes a request for kelp, wheat and the like, so what
 * a collecting Job brought is taken from there. An open request shrinks to what is still missing, however the rest arrived;
 * what a producer already works on counts as coming.
 * <p>
 * The Animal Farmer checks before every roll and only does anything while something is missing. The switch "Auto supply"
 * of the Home Clerk covers it too.
 */
final class ConsumableOrders {

    /**
     * Who is supplied.
     *
     * @param level   the level
     * @param settler the settler that is supplied
     * @param job     its Job
     * @param site    the JobBlock of the Job
     */
    record Worker(ServerLevel level, Settler settler, SettlerJob job, JobBlockSite site) {
    }

    /**
     * One thing a Job takes from the Home Clerk.
     *
     * @param kind      the things that count as it
     * @param preferred what is asked for, the first a producer can make; also the order in which the store is searched
     * @param amount    how many are missing
     * @param rest      what becomes of the rest where the store has only a part
     * @param stacks    which stacks of the store count
     */
    record Wanted(Predicate<ItemKey> kind, List<ItemKey> preferred, int amount, Rest rest, Stacks stacks) {
    }

    /** Which stacks of a thing in the store can be fetched. */
    enum Stacks {
        /** All of them: a custom name or lore does not matter. */
        ANY,
        /** Only those without any changed component, for work that takes no others. */
        UNCHANGED
    }

    /** What becomes of the rest where the store has only a part of what is wanted. */
    enum Rest {
        /** Nothing: what the store gave does for now, and the rest is asked for once the thing is missing again. */
        LATER,
        /** It is asked for in the same step, so the supply goes on until the whole amount is there. */
        AT_ONCE
    }

    private ConsumableOrders() {
    }

    /**
     * Asks for what the collect inventory lacks, and takes over what lies in the store. When something reached the collect
     * inventory the view is read again.
     *
     * @param who     the settler and its Job
     * @param profile the Job's profile
     * @param context the production context
     * @param tools   the collect inventory, one view for the whole roll
     * @return what is still lacking after that; {@link ConsumablesProfile.Needs#stuck()} says the Job has no food
     */
    static ConsumablesProfile.Needs orderMissing(Worker who, ConsumablesProfile profile, ResourceCollectionProfile.Context context, CollectTools tools) {
        ConsumablesProfile.Needs needs = profile.needs(context, tools);
        if (needs.missing().isEmpty()) {
            return needs;
        }
        Optional<BlockPos> home = ToolOrders.supplyClerk(who.site());
        if (home.isEmpty()) {
            return needs;
        }
        boolean arrived = false;
        for (ConsumablesProfile.Need need : needs.missing()) {
            arrived |= supply(who, home.get(), need);
        }
        if (!arrived) {
            return needs;
        }
        // Something reached the collect inventory: look again with a fresh view of it.
        tools.refresh();
        return profile.needs(context, tools);
    }

    /** @return whether the need reached the collect inventory */
    private static boolean supply(Worker who, BlockPos home, ConsumablesProfile.Need need) {
        Set<Item> kind = Set.copyOf(need.items());
        Wanted wanted = new Wanted(key -> kind.contains(key.item()), need.items().stream().map(ItemKey::of).toList(), need.amount(),
                Rest.LATER, Stacks.ANY);
        return fetch(who, ReservedFor.settler(who.settler().getUUID()), home, wanted);
    }

    /**
     * @param site the JobBlock
     * @param me   a holder
     * @param kind the things asked about
     * @return whether a request or held stock of the kind is reserved for the holder
     */
    static boolean waitsFor(JobBlockSite site, ReservedFor me, Predicate<ItemKey> kind) {
        boolean asked = site.settlement().requests().stream()
                .anyMatch(request -> request.reservedFor().filter(me::equals).isPresent() && kind.test(request.item()));
        return asked || Holds.heldFor(site.settlement(), me).values().stream().anyMatch(held -> held.keySet().stream().anyMatch(kind));
    }

    /**
     * One step of the supply of one thing: hands over what is held, else takes what lies in the store, else asks for it.
     * Nothing happens while a delivery brings it.
     *
     * @param who    the settler and its Job
     * @param me     who the stock and the request are reserved for
     * @param home   the Home Clerk that supplies
     * @param wanted what is missing
     * @return whether some of it reached the collect inventory
     */
    static boolean fetch(Worker who, ReservedFor me, BlockPos home, Wanted wanted) {
        ServerLevel level = who.level();
        Settlement settlement = who.site().settlement();
        HeldSupply.Want want = new HeldSupply.Want(level, settlement, who.site(), who.job(), me, wanted.kind(), stack -> true);
        HeldSupply.Held held = HeldSupply.handOver(want);
        if (held != HeldSupply.Held.NOTHING) {
            return held == HeldSupply.Held.IN_COLLECT;
        }
        if (HeldSupply.onItsWay(want)) {
            return false;
        }
        Optional<Request> asked = HeldSupply.asked(want);
        // What a producer already works on is coming: only the rest is taken from the store or stays asked for.
        int toCover = wanted.amount() - asked.map(Request::crafting).orElse(0);
        int reserved = reserveFromStore(want, home, wanted, toCover);
        int stillOpen = Math.max(0, toCover - reserved);
        asked.filter(request -> request.amount() > stillOpen)
                .ifPresent(request -> Requests.cover(SettlementData.get(level), settlement, request.id(), request.amount() - stillOpen));
        if (asked.isEmpty() && stillOpen > 0 && (reserved == 0 || wanted.rest() == Rest.AT_ONCE)) {
            ItemKey item = wanted.preferred().stream().filter(candidate -> Producers.canMake(level, settlement, candidate)).findFirst()
                    .orElse(wanted.preferred().getFirst());
            Requests.postReserved(SettlementData.get(level), settlement, item, stillOpen, home, me);
        }
        return reserved > 0 && HeldSupply.handOver(want) == HeldSupply.Held.IN_COLLECT;
    }

    /**
     * What of the wanted thing lies in the Home Clerk's store is held for the settler, the preferred one first. One thing at
     * a time, so the hand-over carries it whole. Where the Home Clerk is the collect inventory, what lies there is at hand
     * already and nothing is held.
     *
     * @param most the most to hold
     * @return how many are held for the settler now
     */
    private static int reserveFromStore(HeldSupply.Want want, BlockPos home, Wanted wanted, int most) {
        if (most <= 0 || home.equals(want.site().collect())) {
            return 0;
        }
        int usable = wanted.stacks() == Stacks.UNCHANGED ? Math.min(most, unchanged(want.level(), home, wanted)) : most;
        return HeldSupply.holdFromStore(want, home, wanted.kind(),
                Comparator.comparingInt((ItemKey key) -> preference(wanted, key)).thenComparing(ToolOrders.vanillaFirst()), usable);
    }

    /** @return how many unchanged stacks of the preferred things the store holds */
    private static int unchanged(ServerLevel level, BlockPos home, Wanted wanted) {
        Map<ItemResource, Long> store = ClerkStorage.stock(level, home, true).entries();
        long count = wanted.preferred().stream().mapToLong(key -> store.getOrDefault(ItemResource.of(key.toStack()), 0L)).sum();
        return (int) Math.min(Integer.MAX_VALUE, count);
    }

    private static int preference(Wanted wanted, ItemKey key) {
        int index = wanted.preferred().indexOf(key);
        return index < 0 ? wanted.preferred().size() : index;
    }
}
