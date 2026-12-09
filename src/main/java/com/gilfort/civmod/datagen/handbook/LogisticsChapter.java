package com.gilfort.civmod.datagen.handbook;

import java.util.function.IntUnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.job.DeliverymanLoop;
import com.gilfort.civmod.job.Schedule;
import com.gilfort.civmod.job.SkillRules;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.CraftPlan;
import com.gilfort.civmod.logistics.DeliverySlip;
import com.gilfort.civmod.logistics.Pickups;
import com.gilfort.civmod.logistics.StockRule;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.OneTimeOrders;
import com.gilfort.civmod.settlement.SettlementRules;
import com.gilfort.civmod.settlement.SlipOrders;
import com.gilfort.civmod.settlement.StockRules;
import com.klikli_dev.modonomicon.api.datagen.book.BookEntryModel;
import com.klikli_dev.modonomicon.api.datagen.book.BookIconModel;

import net.minecraft.SharedConstants;
import net.minecraft.world.item.Items;

/**
 * Logistics: warehouses, stock rules, requests, deliveries, the Clerk and the Deliveryman (#448). Further entries hang
 * on {@code overview}, directly or through each other.
 */
final class LogisticsChapter extends HandbookChapter {

    /** Day time 0 is this hour of the clock. */
    private static final int FIRST_HOUR = 6;
    /** Game ticks in an hour of the clock. */
    private static final int TICKS_PER_HOUR = 1000;

    LogisticsChapter(HandbookBook book) {
        super(book);
    }

    @Override
    public String categoryId() {
        return "logistics";
    }

    @Override
    protected String categoryName() {
        return "Logistics";
    }

    @Override
    protected BookIconModel categoryIcon() {
        return BookIconModel.create(ModItems.CLERK_BLOCK.get());
    }

    @Override
    protected void generateEntries() {
        BookEntryModel overview = overview().withLocation(0, 0);
        BookEntryModel clerk = clerk().withLocation(2, 0).withParent(overview);

        BookEntryModel stockRules = stockRules().withLocation(4, -1).withParent(clerk);
        BookEntryModel requests = requests().withLocation(6, -1).withParent(stockRules);
        subRequests().withLocation(8, -2).withParent(requests);
        oneTimeOrders().withLocation(8, 0).withParent(requests);

        BookEntryModel deliveryman = deliveryman().withLocation(4, 2).withParent(clerk);
        warehouses().withLocation(6, 1).withParent(deliveryman);
        deliverySlips().withLocation(6, 3).withParent(deliveryman);
    }

    private BookEntryModel overview() {
        return node("overview", "Moving goods", Items.CHEST,
                new HandbookPage.Text("clerk_block", "The Clerk Block", """
                        Logistics start at the Clerk Block. It offers two Jobs.

                        The Clerk looks after the settlement's storage. The Deliveryman carries goods from one place to
                        another.
                        """),
                new HandbookPage.Recipes("recipes", CivMod.id("clerk_block"), CivMod.id("ledger")),
                new HandbookPage.Text("home", "Home Clerk", """
                        Each JobBlock belongs to the nearest Clerk Block of its settlement, its Home Clerk.

                        Deliverymen take its goods there, and the stock rules there decide when it has collected enough.
                        """));
    }

    private BookEntryModel clerk() {
        return node("clerk", "The Clerk", ModItems.CLERK_BLOCK.get(),
                new HandbookPage.Text("job", "At the counter", text("""
                        A Clerk Block takes %d Clerk (default), who gets up between %s and %s and works until %s.

                        The Clerk makes nothing. It serves settlers one at a time, taking %d seconds at skill 1 and %d at
                        skill %d. Each hand-out earns EXP.
                        """,
                        places("clerk", SettlementRules.MIN_LEVEL), clock(-Schedule.WINDOW_TICKS), clock(0),
                        clock(ClerkStorage.SHIFT_END), serviceSeconds(1), serviceSeconds(SkillRules.MAX_LEVEL),
                        SkillRules.MAX_LEVEL)),
                new HandbookPage.Text("storage", "Storage", text("""
                        The Clerk Block has no slots of its own. Bind the scroll to it, then use the scroll on chests in
                        the settlement. Use it on one again to unlink it.

                        A chest serves one Clerk. By block level you can link %s.
                        """,
                        perLevel(SettlementRules::clerkStorage))),
                new HandbookPage.Text("access", "Who can take", """
                        Settlers can put goods in at any time. Taking them out needs the Clerk on shift.

                        The Deliverymen who serve this Clerk can always take. Without a linked chest the store takes
                        nothing.
                        """),
                new HandbookPage.Text("stand", "Stand spots", text("""
                        Use the bound scroll on a solid block with room to stand on it. The Clerk stands there, looking
                        back toward you. You can set up to %d spots.

                        The Clerk picks one each morning and at noon. Without any, it stands by its block.
                        """,
                        SettlementRules.MAX_STAND_SPOTS)),
                new HandbookPage.Text("window", "Your own access", """
                        Right-click your Clerk and open the Storage tab to take and store items from one list, while the
                        Clerk is on shift.

                        Stock rules pause while the tab is open, so a wrong click cannot start a big order.
                        """),
                new HandbookPage.Text("supply", "Auto supply", """
                        The Workers tab of the Clerk Block has an Auto supply switch, on at first.

                        Settlers with this Home Clerk then get missing tools, clothing and Job supplies from the store.
                        Missing things are ordered and end up in their collect inventory.
                        """));
    }

    private BookEntryModel stockRules() {
        return node("stock_rules", "Stock rules", ModItems.LEDGER.get(),
                new HandbookPage.Text("rule", "One rule per item", """
                        In the Stock tab of a Clerk Block, click a slot with an item. Each item gets one rule.

                        - Min: below this, more is ordered
                        - Max: this is enough
                        - Order: how much to order on top of Min
                        """),
                new HandbookPage.Text("target", "How much is ordered", text("""
                        An order fills up to Min plus Order, but not past Max. Without Order it fills to Max, or to Min
                        if there is no Max.

                        Set Min, Max or both, from 1 to %d. Equal values keep exactly that many.
                        """,
                        StockRule.MAX_AMOUNT)),
                new HandbookPage.Text("check", "When rules act", text("""
                        Rules are checked every %d seconds while the Clerk is on shift. At %s their open requests are
                        withdrawn. Work already started is finished.

                        Priority goes from %d to %d. Higher numbers are made first.
                        """,
                        StockRules.CHECK_INTERVAL / SharedConstants.TICKS_PER_SECOND, clock(ClerkStorage.SHIFT_END),
                        StockRule.MIN_PRIORITY, StockRule.MAX_PRIORITY)),
                new HandbookPage.Text("ledgers", "Ledgers", text("""
                        A Clerk Block has %d rules per level. A Ledger used on the block adds %d more.

                        One block takes up to %d Ledgers.
                        """,
                        StockRule.RULES_PER_ROW, StockRule.RULES_PER_ROW, SettlementRules.MAX_LEDGERS)),
                new HandbookPage.Text("max", "What Max does", """
                        Once the Home Clerk holds the Max of an item, collecting Jobs stop getting it, and producers stop
                        their Always produce patterns for it.

                        Anything above Max is surplus, which a Warehouse can take over.
                        """));
    }

    private BookEntryModel requests() {
        return node("requests", "Requests", Items.PAPER,
                new HandbookPage.Text("who", "Who fills them", """
                        A rule below Min posts a request. Producers such as the Craftsperson or Smelter take it if they
                        have a checked pattern for the item. Several can share one.

                        Collecting Jobs take no requests.
                        """),
                new HandbookPage.Text("self", "Delivery: Self", """
                        The Workers tab of a producer's JobBlock has a Delivery switch. It starts on Self.

                        The producer takes materials from its collect inventory and the Clerk that asked, then brings the
                        result to that Clerk.
                        """),
                new HandbookPage.Text("carried", "Delivery: Deliveryman", """
                        On this setting, Deliverymen bring materials from the settlement's Clerks to the producer's
                        collect inventory.

                        Results go into its drop-off, and a Deliveryman takes them to the Clerk that asked.
                        """),
                new HandbookPage.Text("tasks", "The Tasks tab", """
                        The Tasks tab of a Clerk Block lists its requests and deliveries.

                        "Missing: ..." names what a producer lacks. "No Craftsperson can make this" means no producer has
                        a checked pattern for the item.
                        """));
    }

    private BookEntryModel subRequests() {
        return node("sub_requests", "Sub-requests", Items.CRAFTING_TABLE,
                new HandbookPage.Text("parts", "Asking for parts", """
                        A producer makes missing parts itself if it has their patterns. For other parts it posts a
                        sub-request, which any producer who can make the part takes.

                        If nobody can, the request keeps showing "Missing: ...".
                        """),
                new HandbookPage.Text("held", "Held for the order", text("""
                        A finished part waits in the Clerk, held for the request that needs it.

                        A sub-request has its parent's priority and is withdrawn with it. Chains go up to %d deep. Fuel
                        is never ordered this way.
                        """,
                        CraftPlan.MAX_DEPTH)));
    }

    private BookEntryModel oneTimeOrders() {
        return node("one_time_orders", "One-time orders", Items.WRITABLE_BOOK,
                new HandbookPage.Text("order", "Order once", text("""
                        The Stock tab has a Once area. Click its slot with an item (you keep it), type an amount up to %d
                        and press Order.

                        Producers make that many, even if you have some in store.
                        """,
                        OneTimeOrders.MAX_AMOUNT)),
                new HandbookPage.Text("stays", "How it behaves", """
                        It uses no rule slot, has no time limit and stays open after the Clerk's shift.

                        Right-click it in the Tasks tab to withdraw it. Work already started is finished.
                        """));
    }

    private BookEntryModel deliveryman() {
        return node("deliveryman", "The Deliveryman", Items.BUNDLE,
                new HandbookPage.Text("job", "Carrying", text("""
                        Deliverymen work from a Clerk Block, which takes %s of them by block level (default).

                        They need no tool. One carries %d stacks at skill 1 and %d at skill %d, and earns EXP for the
                        stacks it delivers.
                        """,
                        perLevel(level -> places("deliveryman", level)), DeliverymanLoop.MIN_CARRY,
                        DeliverymanLoop.MAX_CARRY, SkillRules.MAX_LEVEL)),
                new HandbookPage.Text("trips", "What they carry", """
                        - goods from collecting Jobs to the Home Clerk
                        - materials and results of producers
                        - surplus from other Clerks
                        - your Delivery Slips

                        A Clerk Block with a Deliveryman is a Warehouse.
                        """),
                new HandbookPage.Text("pickups", "Pickups", text("""
                        A collecting Job's drop-off is emptied once it holds %d items or half its slots are used, and
                        after work if anything is left. Tools stay if it is also the collect inventory.

                        With a Clerk Block as drop-off, goods go straight into its store.
                        """,
                        Pickups.STACK)),
                new HandbookPage.Text("order", "What goes first", """
                        Delivery Slips usually go first, then other trips by waiting time and distance.

                        A full drop-off is urgent. While one waits, other trips go before slips.
                        """),
                new HandbookPage.Text("auto", "The Auto switch", """
                        In the Workers tab, every Deliveryman has an Auto switch.

                        With Auto off, that settler works Delivery Slips only.
                        """));
    }

    private BookEntryModel warehouses() {
        return node("warehouses", "Warehouses", Items.BARREL,
                new HandbookPage.Text("served", "Served Clerks", text("""
                        A Warehouse can look after other Clerk Blocks too. Bind the scroll to the Warehouse and use it on
                        another Clerk Block. Do it again to unlink.

                        By block level it serves %s of them.
                        """,
                        perLevel(SettlementRules::servedClerks))),
                new HandbookPage.Text("limits", "Limits", """
                        A Clerk with Deliverymen of its own cannot be served. A Served Clerk has one Warehouse, and
                        Warehouses cannot serve each other.

                        Without a Warehouse for the Home Clerk, nothing is carried for a JobBlock.
                        """),
                new HandbookPage.Text("surplus", "Surplus", """
                        Goods above a Served Clerk's Max are carried to its Warehouse, up to the Warehouse's own Max for
                        the item.

                        If there is nowhere to take them, the Stock tab says "Surplus: nowhere to go".
                        """));
    }

    private BookEntryModel deliverySlips() {
        return node("delivery_slips", "Delivery Slips", ModItems.DELIVERY_SLIP.get(),
                new HandbookPage.Text("slip", "Your own routes", """
                        A Delivery Slip is a standing order: take items from one container and bring them to others.

                        You craft it with your Scroll of Assignment, which stays in the crafting grid.
                        """),
                new HandbookPage.Recipes("recipes", CivMod.id("delivery_slip"), CivMod.id("scroll_of_assignment")),
                new HandbookPage.Text("write", "Writing a slip", """
                        Sneak and use the slip on the source. Use it on each target, and again to remove one. All must be
                        in the same settlement. A Clerk Block counts as its store.

                        Use the slip in the air to set the rest.
                        """),
                new HandbookPage.Text("filter", "Filter and limits", text("""
                        The filter lists up to %d items. Whitelist carries only those, Blacklist everything else. A new
                        slip has an empty whitelist and carries nothing.

                        "Fill target up to" and "Keep at the source" go to %d. 0 is off.
                        """,
                        DeliverySlip.FILTER_SLOTS, DeliverySlip.MAX_LIMIT)),
                new HandbookPage.Text("variants", "Delivery variants", """
                        - Nearest or Furthest first: by distance from the source
                        - Random: targets in random order
                        - Round robin: one target per visit, full ones skipped
                        - Forced round robin: one target per visit, waits for a full one
                        """),
                new HandbookPage.Text("orders", "Delivery Orders", text("""
                        A slip with a source and a target goes into the Delivery Orders tab of a Warehouse or Served
                        Clerk, and stays until you take it out. The top left slot goes first.

                        There are %d slots per block level and %d more per Ledger.
                        """,
                        StockRule.RULES_PER_ROW, StockRule.RULES_PER_ROW)),
                cooldownPage(),
                new HandbookPage.Text("missing", "Missing containers", """
                        A red slot in the Delivery Orders means a container of that slip is gone.

                        Without its source the slip stops. Without one target it still serves the others.
                        """));
    }

    private HandbookPage cooldownPage() {
        int seconds = CivModConfig.SLIP_COOLDOWN_SECONDS.getDefault();
        int step = SlipOrders.EMPTY_VISITS_PER_STEP;
        return new HandbookPage.Text("cooldown", "Rest between visits", text("""
                After a visit a slip rests for %d seconds (default). After %d empty visits in a row it rests %d
                seconds, after %d more %d seconds.

                A visit that moves something starts over.
                """,
                seconds, step, seconds * SlipOrders.cooldownFactor(step), step,
                seconds * SlipOrders.cooldownFactor(2 * step)));
    }

    /** The settlers a Clerk Block holds in a Job at a level, from the shipped data file. */
    private static int places(String job, int level) {
        return shippedData("civmod_job_blocks/" + job + ".json").getAsJsonObject().getAsJsonArray("settlers")
                .get(level - SettlementRules.MIN_LEVEL).getAsInt();
    }

    /** A number for each JobBlock level, "2 / 4 / 6". */
    private static String perLevel(IntUnaryOperator value) {
        return IntStream.rangeClosed(SettlementRules.MIN_LEVEL, SettlementRules.MAX_LEVEL)
                .mapToObj(level -> String.valueOf(value.applyAsInt(level)))
                .collect(Collectors.joining(" / "));
    }

    private static int serviceSeconds(int skill) {
        return ClerkStorage.serviceTicks(skill) / SharedConstants.TICKS_PER_SECOND;
    }

    /** The clock time of a day time, "18:00"; a negative one lies before the first hour. */
    private static String clock(long dayTime) {
        long ticks = dayTime + FIRST_HOUR * TICKS_PER_HOUR;
        return text("%02d:%02d", ticks / TICKS_PER_HOUR, ticks % TICKS_PER_HOUR * 60 / TICKS_PER_HOUR);
    }
}
