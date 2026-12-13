package com.gilfort.civmod.settlement;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;

import com.gilfort.civmod.logistics.CraftPlan;
import com.gilfort.civmod.logistics.EnchantMark;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.ReservedFor;

import net.minecraft.core.BlockPos;

/**
 * The requests of a settlement (vault {@code Jobs/Clerk.md}, {@code Systems/Producing Jobs.md}), kept in its
 * {@link Settlement}. Clerk stock rules post them ({@link StockRules}); every producer of the settlement sees them by
 * priority and claims the part it can do in one round, so several producers split a request without double work.
 * <p>
 * Claim lifecycle for producers: {@link #claimable} → {@link #claim} → craft → deliver to {@link Request#target()} →
 * {@link #finish}. A producer that stops (switches job, the day ends, leaves the JobBlock, dies) calls
 * {@link #release} / {@link #releaseAll}; the amount is open again. {@link #setMissing} shows why it cannot work on one.
 */
public final class Requests {

    /** Priority of requests from sources other than a stock rule. */
    public static final int DEFAULT_PRIORITY = 0;

    /** Highest priority first; equal priorities in posting order (the list order). */
    private static final Comparator<Request> BY_PRIORITY = Comparator.comparingInt(Request::priority).reversed();

    private Requests() {
    }

    /**
     * @param settlement a settlement
     * @return all its requests, highest priority first (also those fully claimed)
     */
    public static List<Request> byPriority(Settlement settlement) {
        return settlement.requests().stream().sorted(BY_PRIORITY).toList();
    }

    /**
     * @param settlement a settlement
     * @return the requests with an open amount a producer can claim, highest priority first
     */
    public static List<Request> claimable(Settlement settlement) {
        return settlement.requests().stream().filter(request -> request.amount() > 0).sorted(BY_PRIORITY).toList();
    }

    /**
     * @param settlement a settlement
     * @param id         a request id
     * @return that request, if it is still there
     */
    public static Optional<Request> get(Settlement settlement, UUID id) {
        return settlement.requests().stream().filter(request -> request.id().equals(id)).findFirst();
    }

    /**
     * @param settlement a settlement
     * @param clerk      a Clerk JobBlock
     * @param slot       a rule slot
     * @return the request the rule in that slot posted, if any
     */
    public static Optional<Request> forRule(Settlement settlement, BlockPos clerk, int slot) {
        return settlement.requests().stream().filter(request -> request.postedBy(clerk, slot)).findFirst();
    }

    /**
     * @param settlement a settlement
     * @param clerk      a Clerk JobBlock
     * @return the requests that Clerk's rules posted, highest priority first
     */
    public static List<Request> ofClerk(Settlement settlement, BlockPos clerk) {
        return byPriority(settlement).stream().filter(request -> request.rule().isPresent()
                && request.target().filter(clerk::equals).isPresent()).toList();
    }

    /**
     * @param settlement a settlement
     * @param clerk      a Clerk JobBlock
     * @return the one-time orders of that Clerk, highest priority first
     */
    public static List<Request> oneTime(Settlement settlement, BlockPos clerk) {
        return byPriority(settlement).stream().filter(request -> request.oneTime() && request.target().filter(clerk::equals).isPresent()).toList();
    }

    /**
     * Posts a request from a source other than a stock rule: priority {@value #DEFAULT_PRIORITY}, a sub-request the
     * priority of its parent.
     *
     * @param data       the dimension's settlement data
     * @param settlement the settlement
     * @param item       the requested thing (item and relevant components)
     * @param amount     the amount
     * @param target     the Clerk the result goes to, if any
     * @param parent     the request this is a sub-request of
     * @return the posted request
     */
    public static Request post(SettlementData data, Settlement settlement, ItemKey item, int amount, Optional<BlockPos> target,
            Optional<UUID> parent) {
        int priority = parent.flatMap(id -> get(settlement, id)).map(Request::priority).orElse(DEFAULT_PRIORITY);
        Request request = new Request(UUID.randomUUID(), item, amount, priority, target, Optional.empty(), parent, List.of(), List.of(),
                Optional.empty());
        add(data, settlement, request);
        return request;
    }

    /**
     * Posts a one-time order of a Clerk ({@link OneTimeOrders}): priority {@value #DEFAULT_PRIORITY}, the result goes to
     * that Clerk.
     *
     * @param data       the dimension's settlement data
     * @param settlement the settlement
     * @param item       the requested thing (item and relevant components)
     * @param amount     the amount
     * @param clerk      the Clerk the result goes to
     * @param mark       whether it asks for an enchanted piece of the item
     * @return the posted request
     */
    static Request postOneTime(SettlementData data, Settlement settlement, ItemKey item, int amount, BlockPos clerk, EnchantMark mark) {
        Request request = new Request(UUID.randomUUID(), plain(item, mark), amount, DEFAULT_PRIORITY, Optional.of(clerk), Optional.empty(), Optional.empty(),
                List.of(), List.of(), Optional.empty(), true, mark);
        add(data, settlement, request);
        return request;
    }

    /**
     * Posts a request for items whose result is held for someone once it is in the Clerk (the tool supply, vault
     * {@code Systems/Needs.md}, and the Animal Farmer's food and shears, vault {@code Jobs/Animal Farmer.md}).
     *
     * @param data        the dimension's settlement data
     * @param settlement  the settlement
     * @param item        the requested thing (item and relevant components)
     * @param amount      how many
     * @param clerk       the Clerk the result goes to
     * @param reservedFor who the result is held for
     * @return the posted request
     */
    public static Request postReserved(SettlementData data, Settlement settlement, ItemKey item, int amount, BlockPos clerk, ReservedFor reservedFor) {
        return postReserved(data, settlement, item, amount, clerk, reservedFor, EnchantMark.NONE);
    }

    /**
     * Posts a request for an enchanted piece (or, with {@link EnchantMark#NONE}, a plain one) whose result is held for
     * someone once it is in the Clerk. The item is the plain piece; {@link Request#fulfilledBy} tells which stored piece
     * fulfils it.
     *
     * @param data        the dimension's settlement data
     * @param settlement  the settlement
     * @param item        the requested piece; enchantments on it are dropped when the request is marked
     * @param amount      how many
     * @param clerk       the Clerk the result goes to
     * @param reservedFor who the result is held for
     * @param mark        the mark
     * @return the posted request
     */
    public static Request postReserved(SettlementData data, Settlement settlement, ItemKey item, int amount, BlockPos clerk, ReservedFor reservedFor,
            EnchantMark mark) {
        Request request = new Request(UUID.randomUUID(), plain(item, mark), amount, DEFAULT_PRIORITY, Optional.of(clerk), Optional.empty(), Optional.empty(),
                List.of(), List.of(), Optional.of(reservedFor), false, mark);
        add(data, settlement, request);
        return request;
    }

    /** A marked request asks for the plain piece; the enchantments are what the mark stands for. */
    private static ItemKey plain(ItemKey item, EnchantMark mark) {
        return mark.isMarked() ? item.withoutEnchantments() : item;
    }

    /**
     * Claims up to {@code max} of a request's open amount for a producer.
     *
     * @param data       the dimension's settlement data
     * @param settlement the settlement
     * @param id         the request id
     * @param settler    the producer settler
     * @param name       its name
     * @param max        the most it can do in one round
     * @return the claimed amount, 0 if the request is gone or nothing is open
     */
    public static int claim(SettlementData data, Settlement settlement, UUID id, UUID settler, String name, int max) {
        Optional<Request> request = get(settlement, id);
        int claimed = request.map(found -> Math.min(Math.max(0, max), found.amount())).orElse(0);
        if (claimed > 0) {
            update(data, settlement, id, found -> found.withClaim(settler, name, claimed));
        }
        return claimed;
    }

    /**
     * A producer stops working on a request: its claimed amount is open again.
     *
     * @param data       the dimension's settlement data
     * @param settlement the settlement
     * @param id         the request id
     * @param settler    the producer settler
     */
    public static void release(SettlementData data, Settlement settlement, UUID id, UUID settler) {
        update(data, settlement, id, found -> found.withReleasedClaim(settler));
    }

    /**
     * A producer stops working altogether (job switch, end of day, left the JobBlock, died): all its claims in all
     * settlements of the dimension are released.
     *
     * @param data    the dimension's settlement data
     * @param settler the producer settler
     */
    public static void releaseAll(SettlementData data, UUID settler) {
        for (Settlement settlement : data.settlements()) {
            for (Request request : List.copyOf(settlement.requests())) {
                if (request.claimOf(settler).isPresent()) {
                    release(data, settlement, request.id(), settler);
                }
            }
        }
    }

    /**
     * A producer delivered what it made of its claimed amount, which can be less than the claim (the Composter's single
     * items make no bone meal): the delivered part is done, the rest of the claim is open again for the next round. A
     * request with nothing open and no claim left is done and removed; the posting Clerk checks its rules right after the
     * delivery. The result of a sub-request is held at its Clerk for the parent request, that of a request with a
     * reservation for its holder ({@link Holds}).
     *
     * @param data       the dimension's settlement data
     * @param settlement the settlement
     * @param id         the request id
     * @param settler    the producer settler
     * @param delivered  how many of the item it delivered (a claim of at most this is delivered in full)
     */
    public static void finish(SettlementData data, Settlement settlement, UUID id, UUID settler, int delivered) {
        get(settlement, id).ifPresent(found -> holdResult(settlement, found, settler, Map.of(found.item(), delivered)));
        update(data, settlement, id, found -> found.withDelivered(settler, delivered));
    }

    /**
     * Like {@link #finish(SettlementData, Settlement, UUID, UUID, int)} for a producer that knows what it made: the result is
     * held under the keys it made, which for a request with the mark "enchanted" are the enchanted pieces and not the plain
     * piece the request names.
     *
     * @param data       the dimension's settlement data
     * @param settlement the settlement
     * @param id         the request id
     * @param settler    the producer settler
     * @param made       what it delivered of the request's thing, by thing (item and relevant components)
     */
    public static void finish(SettlementData data, Settlement settlement, UUID id, UUID settler, Map<ItemKey, Integer> made) {
        get(settlement, id).ifPresent(found -> holdResult(settlement, found, settler, made));
        int delivered = made.values().stream().mapToInt(Integer::intValue).sum();
        update(data, settlement, id, found -> found.withDelivered(settler, delivered));
    }

    /**
     * The delivered part of a sub-request waits in its Clerk for the parent request, that of a request with a reservation
     * for its holder.
     */
    private static void holdResult(Settlement settlement, Request done, UUID settler, Map<ItemKey, Integer> made) {
        Optional<ReservedFor> holder = done.reservedFor().or(() -> done.parent().map(ReservedFor::request));
        if (holder.isPresent() && done.target().isPresent()) {
            done.claimOf(settler).ifPresent(claim -> {
                int rest = claim.amount();
                for (Map.Entry<ItemKey, Integer> entry : made.entrySet()) {
                    int held = Math.min(rest, entry.getValue());
                    Holds.hold(settlement, done.target().get(), holder.get(), entry.getKey(), held);
                    rest -= held;
                }
            });
        }
    }

    /**
     * @param settlement a settlement
     * @param id         a request id
     * @return the sub-requests posted for that request (open or being worked on), in posting order
     */
    public static List<Request> children(Settlement settlement, UUID id) {
        return settlement.requests().stream().filter(request -> request.parent().filter(id::equals).isPresent()).toList();
    }

    /**
     * Whether a request's tree has a dead end: a request somewhere in it shows "Missing: ..." while nobody crafts it and
     * some missing item is covered by no open sub-request, so nobody is working on getting it. A missing input that an
     * open sub-request makes is no dead end, as long as every other missing input has one too. A request nobody has
     * looked at yet (nothing missing shown) is none either.
     *
     * @param settlement a settlement
     * @param id         the request id
     * @return whether the request or one of its sub-requests is stuck
     */
    public static boolean deadEnd(Settlement settlement, UUID id) {
        return get(settlement, id).filter(request -> deadEnd(settlement, request, 0)).isPresent();
    }

    private static boolean deadEnd(Settlement settlement, Request request, int depth) {
        // The depth limit also stops a loop in broken data.
        if (depth > CraftPlan.MAX_DEPTH) {
            return false;
        }
        List<Request> open = children(settlement, request.id()).stream().filter(child -> child.amount() + child.crafting() > 0).toList();
        // Inputs made for the request wait in the Clerk until its producer looks again; "Missing" may be out of date.
        boolean stuck = !request.missing().isEmpty() && request.claims().isEmpty() && Holds.heldFor(settlement, ReservedFor.request(request.id())).isEmpty()
                && request.missing().stream().anyMatch(missing -> open.stream().noneMatch(child -> child.item().equals(missing.item())));
        return stuck || open.stream().anyMatch(child -> deadEnd(settlement, child, depth + 1));
    }

    /**
     * Sets what a producer misses to work on a request (shown as "Missing: 6× Cobblestone, 4× Stick"); empty clears it.
     *
     * @param data       the dimension's settlement data
     * @param settlement the settlement
     * @param id         the request id
     * @param missing    the missing base inputs
     */
    public static void setMissing(SettlementData data, Settlement settlement, UUID id, List<Request.Missing> missing) {
        if (get(settlement, id).filter(found -> !found.missing().equals(missing)).isPresent()) {
            update(data, settlement, id, found -> found.withMissing(missing));
        }
    }

    /**
     * Withdraws a request and its sub-requests: nothing is open any more; running claims are finished and delivered
     * (the request goes once they are).
     *
     * @param data       the dimension's settlement data
     * @param settlement the settlement
     * @param id         the request id
     */
    public static void withdraw(SettlementData data, Settlement settlement, UUID id) {
        update(data, settlement, id, found -> found.withAmount(0));
        children(settlement, id).forEach(child -> withdraw(data, settlement, child.id()));
    }

    /**
     * Ends a request that was reserved for someone: it is withdrawn like {@link #withdraw}, and a result a producer is
     * still crafting is no longer held for anybody, so it becomes free stock once it is made.
     *
     * @param data       the dimension's settlement data
     * @param settlement the settlement
     * @param id         the request id
     */
    public static void withdrawReserved(SettlementData data, Settlement settlement, UUID id) {
        update(data, settlement, id, Request::withoutReservation);
        withdraw(data, settlement, id);
    }

    /**
     * The holder of a reservation needs less than it still has open, since some of it arrived another way: the open amount
     * shrinks by that, and a request with nothing left open is withdrawn. A part a producer already works on is still made and held for the holder.
     *
     * @param data       the dimension's settlement data
     * @param settlement the settlement
     * @param id         the request id
     * @param amount     how many it no longer needs
     */
    public static void cover(SettlementData data, Settlement settlement, UUID id, int amount) {
        get(settlement, id).ifPresent(found -> {
            if (amount >= found.amount()) {
                withdraw(data, settlement, id);
            } else {
                update(data, settlement, id, request -> request.withAmount(request.amount() - amount));
            }
        });
    }

    /**
     * Changes a request's priority, and with it the priority of its sub-requests.
     *
     * @param data       the dimension's settlement data
     * @param settlement the settlement
     * @param id         the request id
     * @param priority   the new priority
     */
    static void setPriority(SettlementData data, Settlement settlement, UUID id, int priority) {
        if (get(settlement, id).filter(found -> found.priority() != priority).isEmpty()) {
            return;
        }
        update(data, settlement, id, found -> found.withPriority(priority));
        children(settlement, id).forEach(child -> setPriority(data, settlement, child.id(), priority));
    }

    /** Adds a request (a stock rule posted it). */
    static void add(SettlementData data, Settlement settlement, Request request) {
        settlement.mutableRequests().add(request);
        data.setDirty();
    }

    /**
     * Replaces a request; a request that is done afterwards is removed.
     */
    static void update(SettlementData data, Settlement settlement, UUID id, UnaryOperator<Request> change) {
        List<Request> requests = settlement.mutableRequests();
        for (int i = 0; i < requests.size(); i++) {
            Request request = requests.get(i);
            if (request.id().equals(id)) {
                Request changed = change.apply(request);
                if (changed.done()) {
                    requests.remove(i);
                } else if (!changed.equals(request)) {
                    requests.set(i, changed);
                } else {
                    return;
                }
                data.setDirty();
                return;
            }
        }
    }
}
