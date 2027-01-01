package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

import com.gilfort.civmod.api.ResourceCollectionProfile;
import com.gilfort.civmod.logistics.EnchantMark;
import com.gilfort.civmod.logistics.InnateRecipes;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Producers;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Holds;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.ToolPreference;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;

/**
 * The automatic tool supply (vault {@code Systems/Needs.md}, decisions of 2026-11-15): a settler of any Job with a tool
 * (fishing rod and shears included) that has no tool meeting its requirement asks the settlement for one, from skill 1.
 * A fitting tool in the Home Clerk's store is held for it and nothing is ordered (a golden tool counts there). Otherwise the
 * request goes to the Home Clerk of its JobBlock, reserved for that settler, for the highest tier its skill allows for which
 * a producer has a checked pattern; where no tier has one, for the highest tier its skill allows. Golden tools are never
 * ordered (decision of 2026-11-16). The chain of producers makes the tool ({@code Systems/Sub-Requests.md}), the result
 * waits in the Clerk for the settler ({@link Holds}), and an input delivery carries it into the collect inventory. With the
 * Clerk as collect inventory nothing needs to be carried.
 * <p>
 * The Home Clerk's tool toggle ({@link ToolPreference}) turns "highest tier" around: with "smallest" the store gives the lowest
 * tier that is enough, the order names the lowest such tier a producer can make, and a dead end asks the next higher tier that
 * can be made (below the requirement only when there is none).
 * <p>
 * The check runs inside the hourly search of the collect inventory ({@link ToolNeeds#search}) and only after a search that
 * found nothing, so it adds no polling. The same check looks at an open request: when its tree has a dead end
 * ({@link Requests#deadEnd}), the request is withdrawn and one tier lower is asked, whether or not that tier has a pattern.
 * A settler is never offered a tool that is not better than the one it carries. A tier that needs an enchanted tool (need tier 4 or 5)
 * orders a plain piece of the tier its requirement names with the mark of its need tier ({@link EnchantMark#ofNeedTier}): the Smith
 * makes the piece and the Enchanter enchants it ({@code Jobs/Enchanter.md}). An enchanted piece in the store is held first, such a
 * request never steps down, and without an Enchanter it stays open. A request ends when the tool is on the belt, the Job goes away
 * or the settler is gone ({@link #cancel}).
 */
public final class ToolOrders {

    /** The tier of a settler without a tool of the kind. */
    private static final int NO_TOOL = -1;

    private ToolOrders() {
    }

    /**
     * Called after a search of the collect inventory found no tool that meets the requirement. Hands a finished tool on
     * (releases it where the collect inventory is the Clerk, posts an input delivery otherwise) or, when nothing is on its
     * way, posts the request for one.
     *
     * @param level   the level
     * @param settler the settler without the tool
     * @param job     its tool Job
     * @param tool    the kind of the Job's tool
     * @param site    the JobBlock of the Job
     * @return whether a held tool is free stock in the collect inventory now: the settler looks again at once
     */
    static boolean supply(ServerLevel level, Settler settler, SettlerJob job, ToolKind tool, JobBlockSite site) {
        ToolStaircase.Rule rule = settler.getWork().toolRule(job, tool);
        Settlement settlement = site.settlement();
        Optional<BlockPos> home = supplyClerk(site);
        if (home.isEmpty()) {
            return false;
        }
        ReservedFor me = ReservedFor.settler(settler.getUUID());
        // A rule that asks for an enchanted tool orders it with the mark of the settler's need tier.
        EnchantMark mark = rule.enchanted() ? EnchantMark.ofNeedTier(NeedState.tierOf(settler.getWork().cappedLevel(job))) : EnchantMark.NONE;
        // What the settler may still gain: a tool must rank above the best allowed one it carries, so it is never offered a
        // tool that is not better (and never moves down). An enchanted tool is better than a plain one of its tier, and what the
        // settler carries does not meet the rule or the supply would not run.
        int floor = mark.isMarked() ? NO_TOOL : settler.getWork().tool(job, tool).map(ToolTiers::tier).orElse(NO_TOOL);
        Need need = new Need(level, settlement, site, job, me, tool, rule, home.get(), floor, mark, preference(site));
        HeldSupply.Held held = HeldSupply.handOver(need.want());
        if (held != HeldSupply.Held.NOTHING) {
            return held == HeldSupply.Held.IN_COLLECT;
        }
        if (HeldSupply.onItsWay(need.want())) {
            return false;
        }
        Optional<Request> asked = HeldSupply.asked(need.want());
        if (asked.isPresent() && asked.get().mark() == mark) {
            afterDeadEnd(need, asked.get());
            return false;
        }
        // A request of another mark is out of date: the skill rose into an enchanted band, or into the next one.
        asked.ifPresent(old -> Requests.withdrawReserved(SettlementData.get(level), settlement, old.id()));
        if (reserveFromStore(need)) {
            return HeldSupply.handOver(need.want()) == HeldSupply.Held.IN_COLLECT;
        }
        chooseTool(need).ifPresent(item -> Requests.postReserved(SettlementData.get(level), settlement, ItemKey.of(item), 1, home.get(), me, mark));
        return false;
    }

    /**
     * The tool supply of an innate recipe of a Producing Job (vault {@code Systems/Producing Jobs.md}), called when the
     * recipe lacks its tool and an open request or "Always produce" wants it. The tool staircase does not apply: any tool
     * of the recipe's kind in the Home Clerk's store is held for the settler, the highest tier first (the lowest with "smallest"). When none is in
     * stock, the request goes to the Home Clerk, reserved for the settler, for the lowest tier a producer of the
     * settlement can make, else for the lowest tier; golden tools are never ordered. A request nobody can make waits
     * with "Missing: ..." and never steps down. Same Home Clerk, same "Auto supply" switch and same hand-over as
     * {@link #supply}.
     *
     * @param level   the level
     * @param settler the settler without the tool
     * @param job     its Producing Job
     * @param site    the JobBlock of the Job
     * @param tool    the recipe's tool
     * @return whether a tool is free stock in the collect inventory now: the settler can work the recipe at once
     */
    static boolean supplyRecipeTool(ServerLevel level, Settler settler, SettlerJob job, JobBlockSite site, Ingredient tool) {
        Optional<BlockPos> home = supplyClerk(site);
        if (home.isEmpty()) {
            return false;
        }
        Settlement settlement = site.settlement();
        ReservedFor me = ReservedFor.settler(settler.getUUID());
        Predicate<Item> items = kindOf(tool);
        Predicate<ItemKey> kind = byItem(items);
        HeldSupply.Want want = new HeldSupply.Want(level, settlement, site, job, me, kind, stack -> true);
        HeldSupply.Held held = HeldSupply.handOver(want);
        if (held != HeldSupply.Held.NOTHING) {
            return held == HeldSupply.Held.IN_COLLECT;
        }
        if (HeldSupply.onItsWay(want) || HeldSupply.asked(want).isPresent()) {
            return false;
        }
        int direction = preference(site) == ToolPreference.SMALLEST ? 1 : -1;
        Comparator<ItemKey> byTier = Comparator.comparingInt((ItemKey key) -> direction * ToolTiers.tier(key.toStack())).thenComparing(vanillaFirst());
        if (HeldSupply.holdFromStore(want, home.get(), kind, byTier, 1) > 0) {
            return HeldSupply.handOver(want) == HeldSupply.Held.IN_COLLECT;
        }
        List<Item> cheapestFirst = ToolStaircase.orderable(items, ToolStaircase.Rule.NONE)
                .sorted(Comparator.comparingInt((Item item) -> ToolTiers.tier(new ItemStack(item)))
                        .thenComparing(ItemKey::of, vanillaFirst()))
                .toList();
        cheapestFirst.stream().filter(item -> Producers.canMake(level, settlement, ItemKey.of(item))).findFirst()
                .or(() -> cheapestFirst.stream().findFirst())
                .ifPresent(item -> Requests.postReserved(SettlementData.get(level), settlement, ItemKey.of(item), 1, home.get(), me));
        return false;
    }

    /**
     * The settler has an innate recipe's tool on its belt or in its collect inventory: its request for that kind of tool
     * ends ({@link #cancel}).
     *
     * @param level   the level
     * @param settler the settler
     * @param tool    the recipe's tool
     */
    static void recipeToolAtHand(ServerLevel level, UUID settler, Ingredient tool) {
        cancel(level, settler, byItem(kindOf(tool)));
    }

    /**
     * @param site the JobBlock of a settler
     * @return its Home Clerk, empty when it has none or the Clerk's switch "Auto supply" is off
     */
    static Optional<BlockPos> supplyClerk(JobBlockSite site) {
        return site.block().homeClerk().filter(home -> site.settlement().block(home).filter(SettlementBlock::autoSupply).isPresent());
    }

    /**
     * @param site the JobBlock of a settler
     * @return which tool its Home Clerk's supply takes and orders; "best" when it has none or "Auto supply" is off
     */
    static ToolPreference preference(JobBlockSite site) {
        return supplyClerk(site).flatMap(home -> site.settlement().block(home)).map(SettlementBlock::toolPreference).orElse(ToolPreference.BEST);
    }

    /**
     * @param level the level
     * @param job   a Job of a settler
     * @return {@link #preference(JobBlockSite)} of the Job's JobBlock
     */
    static ToolPreference preference(ServerLevel level, SettlerJob job) {
        return JobBlockSite.at(level, job.jobBlock()).map(ToolOrders::preference).orElse(ToolPreference.BEST);
    }

    /**
     * What the tool supply works with: the settler's need and where it stands.
     *
     * @param floor the tier of the best allowed tool the settler carries, {@link #NO_TOOL} if it has none; only a better one is asked for
     * @param mark  what the order asks: {@link EnchantMark#NONE} for a plain tool, the mark of the need tier for an enchanted one
     * @param preference whether the Home Clerk hands out and orders the best or the smallest tool
     */
    private record Need(ServerLevel level, Settlement settlement, JobBlockSite site, SettlerJob job, ReservedFor me, ToolKind tool,
            ToolStaircase.Rule rule, BlockPos home, int floor, EnchantMark mark, ToolPreference preference) {

        /** The items that are tools of the Job. */
        Predicate<ItemKey> kind() {
            return byItem(kindOf(tool));
        }

        /** What of the settler's tools waits in the Clerk and where it goes. */
        HeldSupply.Want want() {
            return new HeldSupply.Want(level, settlement, site, job, me, kind(), rule::allows);
        }
    }

    /**
     * A tool of the kind that lies in the Home Clerk's store and meets the rule is held for the settler, the first of
     * {@link #fetchOrder} if there are several. Nothing is ordered then.
     *
     * @return whether a tool is held for the settler now
     */
    private static boolean reserveFromStore(Need need) {
        Predicate<ItemKey> fits = need.kind().and(key -> {
            ItemStack stack = key.toStack();
            return need.rule().meets(stack) && ToolTiers.tier(stack) > need.floor();
        });
        return HeldSupply.holdFromStore(need.want(), need.home(), fits, fetchOrder(need), 1) > 0;
    }

    /**
     * The hourly check of an open request: when its tree has a dead end, nobody can make the tool, so the request is
     * withdrawn and another tier is asked. With "best" that is one tier lower, whether or not that tier has a pattern.
     * With "smallest" it is the next higher tier that can be made and, when there is none, the highest tier below the
     * requirement; from there it only goes down, so the request never swings back. At the end of its way the request stays
     * open with "Missing: ...". A request for an enchanted tool never steps: it stays open until the Smith and the
     * Enchanter can serve it.
     */
    private static void afterDeadEnd(Need need, Request asked) {
        if (need.mark().isMarked() || !Requests.deadEnd(need.settlement(), asked.id())) {
            return;
        }
        int tier = ToolTiers.tier(asked.item().toStack());
        Optional<Item> next = need.preference() == ToolPreference.SMALLEST ? higherTool(need, tier)
                .or(() -> lowerTool(need, Math.min(tier, Math.max(need.rule().required(), 0)))) : lowerTool(need, tier);
        next.ifPresent(tool -> {
            SettlementData data = SettlementData.get(need.level());
            Requests.withdrawReserved(data, need.settlement(), asked.id());
            Requests.postReserved(data, need.settlement(), ItemKey.of(tool), 1, need.home(), need.me());
        });
    }

    /**
     * The first tool to ask for: of the {@link #ladder} the first for which a producer of the settlement has a checked
     * pattern. When no producer can make any, the first of the ladder is asked for anyway: the request stays open with
     * "Missing: ..." until somebody can (no timeout).
     */
    private static Optional<Item> chooseTool(Need need) {
        List<Item> ladder = ladder(need, Integer.MAX_VALUE);
        return ladder.stream().filter(item -> Producers.canMake(need.level(), need.settlement(), ItemKey.of(item))).findFirst()
                .or(() -> ladder.stream().findFirst());
    }

    /**
     * The tool a "smallest" request asks after a dead end: of the tiers above the asked one the lowest that a producer can
     * make. Nothing for an asked tier below the requirement, and nothing when no higher tier can be made.
     */
    private static Optional<Item> higherTool(Need need, int above) {
        if (above < need.rule().required()) {
            return Optional.empty();
        }
        return ladder(need, Integer.MAX_VALUE).stream()
                .filter(item -> ToolTiers.tier(new ItemStack(item)) > above && Producers.canMake(need.level(), need.settlement(), ItemKey.of(item)))
                .findFirst();
    }

    /**
     * The tool to ask for on the way down after a dead end: of the highest tier below the given one, one with a pattern
     * first. That tier needs no pattern: a lower tool is easier to make, and a producer may get a pattern later. Nothing
     * at the weakest tier.
     */
    private static Optional<Item> lowerTool(Need need, int below) {
        List<Item> ladder = ladder(need, below);
        if (ladder.isEmpty()) {
            return Optional.empty();
        }
        int tier = ladder.stream().mapToInt(item -> ToolTiers.tier(new ItemStack(item))).max().getAsInt();
        List<Item> nextTier = ladder.stream().filter(item -> ToolTiers.tier(new ItemStack(item)) == tier).toList();
        return nextTier.stream().filter(item -> Producers.canMake(need.level(), need.settlement(), ItemKey.of(item))).findFirst()
                .or(() -> nextTier.stream().findFirst());
    }

    /**
     * The items the settler may be ordered: of the Job's tool kind, not golden, allowed by its skill, better than the tool
     * it carries and below the given tier. With "best" the highest tier comes first; with "smallest" the tiers that meet the
     * requirement from the lowest up, then those below it from the highest down. Within a tier {@link #fetchOrder}. An
     * enchanted order names only items the Enchanter can enchant, of exactly the tier the requirement asks (any tier where
     * the requirement names none, as for bows).
     */
    private static List<Item> ladder(Need need, int below) {
        record Rated(Item item, int tier) {
        }
        Comparator<ItemKey> order = fetchOrder(need);
        return ToolStaircase.orderable(item -> need.kind().test(ItemKey.of(item)), need.rule())
                .map(item -> new Rated(item, ToolTiers.tier(new ItemStack(item))))
                .filter(rated -> rated.tier() > need.floor() && rated.tier() < below)
                .filter(rated -> !need.mark().isMarked() || enchantable(need, rated.item(), rated.tier()))
                .sorted(Comparator.comparingInt((Rated rated) -> tierOrder(need, rated.tier()))
                        .thenComparing((first, second) -> order.compare(ItemKey.of(first.item()), ItemKey.of(second.item()))))
                .map(Rated::item)
                .toList();
    }

    /** The place of a tier in the {@link #ladder}, the lowest number first. */
    private static int tierOrder(Need need, int tier) {
        if (need.preference() == ToolPreference.BEST) {
            return -tier;
        }
        return tier >= need.rule().required() ? tier : 2 * ToolTiers.MAX_TIER - tier;
    }

    /** Whether an item of the given tier can be ordered enchanted for the need: the Enchanter can enchant it and its tier is the required one. */
    private static boolean enchantable(Need need, Item item, int tier) {
        int required = need.rule().required();
        return new ItemStack(item).isEnchantable() && (required == ToolStaircase.NO_TIER || tier == required);
    }

    /**
     * The one order of the tools the supply takes, used for the tools in the store and for the items of the ladder:
     * {@link ToolStaircase.Rule#fetchRank} of the Home Clerk's choice; after that the one the tool kind prefers
     * ({@link ToolKind#preferred}), then vanilla before other namespaces, then the later id (so the stone tool comes before the
     * copper one).
     *
     * @param need the settler's need
     * @return the comparator, the tool to take first
     */
    private static Comparator<ItemKey> fetchOrder(Need need) {
        return Comparator.comparingInt((ItemKey key) -> -need.rule().fetchRank(key.toStack(), need.preference()))
                .thenComparing(ItemKey::toStack, need.tool().preferred())
                .thenComparing(vanillaFirst());
    }

    /** Between tools of one rank: vanilla before other namespaces, then the later id (so the stone tool comes before the copper one). */
    static Comparator<ItemKey> vanillaFirst() {
        return Comparator.comparing((ItemKey key) -> !BuiltInRegistries.ITEM.getKey(key.item()).getNamespace().equals(Identifier.DEFAULT_NAMESPACE))
                .thenComparing(key -> BuiltInRegistries.ITEM.getKey(key.item()).toString(), Comparator.reverseOrder());
    }

    /**
     * The settler got a tool of its requirement on the belt: its request for that kind of tool ends ({@link #cancel}).
     *
     * @param level   the level
     * @param settler the settler
     * @param job     its tool Job
     * @param tool    the kind of the Job's tool
     */
    static void settled(ServerLevel level, Settler settler, SettlerJob job, ToolKind tool) {
        Optional<ItemStack> belt = settler.getWork().tool(job, tool);
        if (belt.isPresent() && settler.getWork().toolRule(job, tool).meets(belt.get())) {
            cancel(level, settler.getUUID(), byItem(kindOf(tool)));
        }
    }

    /**
     * The settler's Job is gone (or another Job took its place): its request for that Job's tool ends.
     *
     * @param level   the level
     * @param settler the settler
     * @param job     the Job that goes away
     */
    public static void jobGone(ServerLevel level, Settler settler, SettlerJob job) {
        // Asked again from a Job the settler still has.
        LuxuryOrders.cancel(level, settler.getUUID());
        ToolKind.of(job).filter(tool -> needsTool(job)).ifPresent(tool -> cancel(level, settler.getUUID(), byItem(kindOf(tool))));
        GuardSpecializationProfile.of(job).offhandGear().ifPresent(gear -> cancel(level, settler.getUUID(), gear.kind()));
        // A farmer asks for nothing but what its Job needs (food, shears), and which items count as food is known only for
        // the animal types seen since the last start: so everything reserved for it goes.
        job.jobType().profile(ConsumablesProfile.class).ifPresent(profile -> cancel(level, settler.getUUID(), key -> true));
        if (MissionWeaponSupply.ordersSword(job)) {
            cancel(level, settler.getUUID(), byItem(kindOf(MissionWeaponSupply.SWORD)));
        }
        if (job.jobType() == ModJobs.DOCTOR.get()) {
            cancel(level, settler.getUUID(), DoctorSupply::isSupply);
        }
        if (job.jobType() == ModJobs.UNDERTAKER.get()) {
            cancel(level, settler.getUUID(), UndertakerSupply::isGravestone);
        }
        if (job.jobType() == ModJobs.NETHERMINER.get()) {
            cancel(level, settler.getUUID(), NetherminerSupply::isPotion);
        }
        if (job.jobType() == ModJobs.RESEARCHER.get()) {
            cancel(level, settler.getUUID(), ResearcherSupply::isSupply);
        }
        List<Ingredient> recipeTools = InnateRecipes.of(level, job.jobType()).stream().flatMap(holder -> holder.value().tool().stream()).toList();
        if (!recipeTools.isEmpty()) {
            cancel(level, settler.getUUID(), key -> recipeTools.stream().anyMatch(tool -> kindOf(tool).test(key.item())));
        }
    }

    /**
     * The settler is gone: all its requests for tools end.
     *
     * @param level   the level
     * @param settler the settler
     */
    public static void settlerGone(ServerLevel level, UUID settler) {
        cancel(level, settler, key -> true);
        LuxuryOrders.cancel(level, settler);
    }

    /**
     * Ends the requests reserved for a settler and the stock held for it: a request nobody works on is withdrawn, one a
     * producer is crafting loses its reservation, so the finished tool stays as normal stock.
     */
    static void cancel(ServerLevel level, UUID settler, Predicate<ItemKey> kind) {
        cancel(level, settler, request -> kind.test(request.item()), kind);
    }

    /**
     * Like {@link #cancel(ServerLevel, UUID, Predicate)} for a kind that tells a plain piece from an enchanted one: a request
     * with a mark names the plain piece, the stock held for the settler holds the enchanted one.
     *
     * @param requests which of the settler's requests end
     * @param held     which of the pieces held for it are let go
     */
    static void cancel(ServerLevel level, UUID settler, Predicate<Request> requests, Predicate<ItemKey> held) {
        cancel(level, ReservedFor.settler(settler), requests, held);
    }

    /** Like {@link #cancel(ServerLevel, UUID, Predicate, Predicate)} for any holder of requests and stock. */
    static void cancel(ServerLevel level, ReservedFor me, Predicate<Request> requests, Predicate<ItemKey> held) {
        SettlementData data = SettlementData.get(level);
        for (Settlement settlement : data.settlements()) {
            for (Request request : settlement.requests().stream().filter(found -> found.reservedFor().filter(me::equals).isPresent() && requests.test(found)).toList()) {
                Requests.withdrawReserved(data, settlement, request.id());
            }
            Holds.release(settlement, me, held);
        }
    }

    /** A bare-handed Resource Collection Job has no tool to cancel; every other Job with a tool kind needs it. */
    private static boolean needsTool(SettlerJob job) {
        return job.jobType().profile(ResourceCollectionProfile.class).map(ResourceCollectionProfile::needsTool).orElse(true);
    }

    /** A kind given by item alone, for the hand-over and the requests, which go by {@link ItemKey}. */
    static Predicate<ItemKey> byItem(Predicate<Item> items) {
        return key -> items.test(key.item());
    }

    static Predicate<Item> kindOf(ToolKind tool) {
        return item -> tool.isTool().test(new ItemStack(item));
    }

    private static Predicate<Item> kindOf(Ingredient tool) {
        return item -> tool.test(new ItemStack(item));
    }
}
