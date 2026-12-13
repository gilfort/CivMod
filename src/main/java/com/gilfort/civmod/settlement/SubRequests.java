package com.gilfort.civmod.settlement;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.gilfort.civmod.logistics.CraftPlan;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Producers;
import com.gilfort.civmod.logistics.Request;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Sub-requests of a producer (vault {@code Systems/Sub-Requests.md}): a producer that lacks an input it cannot make
 * itself asks the settlement for it. The child request goes to the parent's Clerk, inherits its priority and is claimed by
 * any producer with a checked pattern for the item; the result is held for the parent ({@link Holds}). Delivery mode makes
 * no difference here, it only changes how things are carried.
 */
public final class SubRequests {

    private SubRequests() {
    }

    /**
     * Posts a child request for every missing input that a producer of the settlement can make, unless the chain is too
     * long, the item is already asked for along the parent chain (a cycle), or the parent already has an open child for it.
     * What stays missing shows on the parent as "Missing: …".
     *
     * @param level      the level
     * @param data       the dimension's settlement data
     * @param settlement the settlement
     * @param parent     the request the producer lacks inputs for
     * @param missing    what it lacks
     * @return how many child requests were posted
     */
    public static int post(ServerLevel level, SettlementData data, Settlement settlement, Request parent, List<Request.Missing> missing) {
        return post(level, data, settlement, parent, missing, parent.target());
    }

    /**
     * Like {@link #post(ServerLevel, SettlementData, Settlement, Request, List)} with the child requests going to another Clerk than
     * the parent's: the one the producer that lacks the inputs reads (the Enchanter's Home Clerk for a request of another Clerk).
     * The result is held there for the parent.
     *
     * @param level      the level
     * @param data       the dimension's settlement data
     * @param settlement the settlement
     * @param parent     the request the producer lacks inputs for
     * @param missing    what it lacks
     * @param clerk      the Clerk the child requests go to
     * @return how many child requests were posted
     */
    public static int post(ServerLevel level, SettlementData data, Settlement settlement, Request parent, List<Request.Missing> missing,
            Optional<BlockPos> clerk) {
        if (clerk.isEmpty() || depth(settlement, parent) >= CraftPlan.MAX_DEPTH) {
            return 0;
        }
        Set<ItemKey> chain = chainItems(settlement, parent);
        int posted = 0;
        for (Request.Missing lacking : missing) {
            ItemKey item = lacking.item();
            if (lacking.anyFuel() || lacking.count() <= 0 || chain.contains(item) || hasChildFor(settlement, parent, item)
                    || !Producers.canMake(level, settlement, item)) {
                continue;
            }
            Requests.post(data, settlement, item, lacking.count(), clerk, Optional.of(parent.id()));
            posted++;
        }
        return posted;
    }

    /**
     * Posts a request at the Clerk for every missing input that a producer of the settlement can make, for work that has no
     * request above it (the Enchanter making books on its own, vault {@code Jobs/Enchanter.md}). The result is plain stock at
     * the Clerk. An input the Clerk already has an open request for is not asked for again.
     *
     * @param level      the level
     * @param data       the dimension's settlement data
     * @param settlement the settlement
     * @param clerk      the Clerk the work takes its inputs from and the results go to
     * @param missing    what the work lacks
     * @return how many requests were posted
     */
    public static int postForOwnWork(ServerLevel level, SettlementData data, Settlement settlement, BlockPos clerk, List<Request.Missing> missing) {
        int posted = 0;
        for (Request.Missing lacking : missing) {
            ItemKey item = lacking.item();
            if (lacking.anyFuel() || lacking.count() <= 0 || isAskedFor(settlement, clerk, item) || !Producers.canMake(level, settlement, item)) {
                continue;
            }
            Requests.post(data, settlement, item, lacking.count(), Optional.of(clerk), Optional.empty());
            posted++;
        }
        return posted;
    }

    private static boolean isAskedFor(Settlement settlement, BlockPos clerk, ItemKey item) {
        return Requests.byPriority(settlement).stream()
                .anyMatch(request -> request.item().equals(item) && request.target().filter(clerk::equals).isPresent());
    }

    /** How many parents a request has: 0 for a main request. */
    private static int depth(Settlement settlement, Request request) {
        int depth = 0;
        Optional<Request> up = request.parent().flatMap(id -> Requests.get(settlement, id));
        // The limit also stops a parent loop in broken data.
        while (up.isPresent() && depth <= CraftPlan.MAX_DEPTH) {
            depth++;
            up = up.get().parent().flatMap(id -> Requests.get(settlement, id));
        }
        return depth;
    }

    /** The items of a request and of every request above it. */
    private static Set<ItemKey> chainItems(Settlement settlement, Request request) {
        Set<ItemKey> items = new HashSet<>();
        Set<UUID> seen = new HashSet<>();
        Optional<Request> current = Optional.of(request);
        while (current.isPresent() && seen.add(current.get().id())) {
            // A marked request asks for the enchanted piece, so the plain piece is no loop: it is what the Smith makes for it.
            if (!current.get().marked()) {
                items.add(current.get().item());
            }
            current = current.get().parent().flatMap(id -> Requests.get(settlement, id));
        }
        return items;
    }

    private static boolean hasChildFor(Settlement settlement, Request parent, ItemKey item) {
        return Requests.children(settlement, parent.id()).stream().anyMatch(child -> child.item().equals(item));
    }
}
