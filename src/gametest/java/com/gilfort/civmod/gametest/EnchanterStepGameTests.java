package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.OfferProvider;
import com.gilfort.civmod.api.TableOffer;
import com.gilfort.civmod.enchanting.TableOffers;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.DeliveryTask;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.TestSettlements;
import com.gilfort.civmod.settlement.Warehouses;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the review fixes of spec #503: the book step reads the Home Clerk store only (also on "Deliveryman"), a book is
 * made only from the offer it was priced at, a failed execution counts no craft, and the offers of the table are not scanned again
 * while the inputs are missing.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class EnchanterStepGameTests {

    /** Plenty of work time of the previous workday for a few books at job factor 0.3. */
    private static final long WORK_TICKS = EnchanterGameTests.WORK_TICKS;
    /** The level a book is planned at and the stronger level the table offers once shelves were added. */
    private static final int PLANNED_LEVEL = 8;
    private static final int STRONGER_LEVEL = 14;
    /** Decisions in a row that must scan the table once while the inputs are missing. */
    private static final int DECISIONS = 3;

    private EnchanterStepGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "enchanter_deliveryman_cap_home_only", EnchanterStepGameTests::deliverymanCapHomeOnly);
            TestFunctions.register(helper, "enchanter_deliveryman_pays_from_home_only", EnchanterStepGameTests::deliverymanPaysFromHomeOnly);
            TestFunctions.register(helper, "enchanter_stronger_offer_makes_nothing", EnchanterStepGameTests::strongerOfferMakesNothing);
            TestFunctions.register(helper, "enchanter_gone_offer_counts_no_craft", EnchanterStepGameTests::goneOfferCountsNoCraft);
            TestFunctions.register(helper, "enchanter_missing_inputs_scan_once", EnchanterStepGameTests::missingInputsScanOnce);
        });
    }

    /**
     * The Home Clerk, a second Clerk served by its Warehouse (so a Deliveryman's round reads its store), an Enchanter at a workshop
     * on "Deliveryman".
     */
    private record Layout(EnchanterGameTests.Setup setup, BlockPos second, Container secondStore, BlockPos craft, Settler settler) {
    }

    private static Layout deliverymanLayout(GameTestHelper helper, List<ItemStack> homeStock, List<ItemStack> secondStock) {
        EnchanterGameTests.Setup setup = EnchanterGameTests.setup(helper, homeStock);
        TestSettlements.setBlock(helper, new BlockPos(9, 1, 1), ModBlocks.CLERK_BLOCK.get());
        Container secondStore = ClerkGameTests.linkChest(helper, new BlockPos(9, 1, 1), new BlockPos(9, 1, 2));
        for (int i = 0; i < secondStock.size(); i++) {
            secondStore.setItem(i, secondStock.get(i).copy());
        }
        BlockPos second = helper.absolutePos(new BlockPos(9, 1, 1));
        BlockPos craft = EnchanterGameTests.workshop(helper, new BlockPos(1, 1, 5), true);
        Settler dora = ClerkGameTests.settler(helper, new BlockPos(2, 1, 3), setup.data(), setup.settlement());
        ResultDeliveryGameTests.deliveryman(helper, setup.clerk(), dora.getUUID());
        helper.assertTrue(Warehouses.link(setup.data(), setup.clerk(), second) == Warehouses.LinkResult.LINKED, "The second Clerk is served by the Home Clerk's Warehouse");
        helper.assertTrue(JobAssignments.setDelivery(setup.data(), craft, true), "Delivery: Deliveryman");
        Settler settler = EnchanterGameTests.enchanterAt(helper, setup, craft);
        dora.discard();
        return new Layout(setup, second, secondStore, craft, settler);
    }

    private static List<DeliveryTask> inputsFrom(Layout layout, BlockPos store) {
        return layout.setup().settlement().deliveries().stream().filter(task -> task.input().isPresent() && task.source().equals(store)).toList();
    }

    private static void end(Layout layout) {
        com.gilfort.civmod.settlement.TestAssignments.unassign(layout.setup().data(), layout.craft());
        EnchanterGameTests.cleanUp(layout.setup(), layout.settler());
    }

    /**
     * On "Deliveryman" the cap counts the books of the Home Clerk store only: 5 enchanted books in a second Clerk (cap 3) do not stop
     * the Enchanter, whose Home Clerk holds none; its inputs are fetched from the Home Clerk.
     */
    private static void deliverymanCapHomeOnly(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TableOffers.use(EnchanterGameTests.distinct(new ArrayList<>(), PLANNED_LEVEL));
        Layout layout = deliverymanLayout(helper, List.of(new ItemStack(Items.BOOK, 1), new ItemStack(ModItems.EXPERIENCE_NUGGET.get(), 3)),
                List.of(new ItemStack(Items.ENCHANTED_BOOK), new ItemStack(Items.ENCHANTED_BOOK), new ItemStack(Items.ENCHANTED_BOOK),
                        new ItemStack(Items.ENCHANTED_BOOK), new ItemStack(Items.ENCHANTED_BOOK)));
        EnchanterGameTests.withCap(3, () -> layout.settler().getWork().decideNow(level));
        helper.assertTrue(!inputsFrom(layout, layout.setup().clerk()).isEmpty(),
                "The Home Clerk holds no book, so the Enchanter fetches its inputs (status " + layout.settler().getWork().status(layout.craft()) + ")");
        end(layout);
        helper.succeed();
    }

    /**
     * On "Deliveryman" the book is paid from the Home Clerk store only: the nuggets in a second Clerk are no payment, so the Enchanter
     * lacks inputs and fetches nothing from that Clerk.
     */
    private static void deliverymanPaysFromHomeOnly(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TableOffers.use(EnchanterGameTests.distinct(new ArrayList<>(), PLANNED_LEVEL));
        Layout layout = deliverymanLayout(helper, List.of(new ItemStack(Items.BOOK, 1)), List.of(new ItemStack(ModItems.EXPERIENCE_NUGGET.get(), 3)));
        layout.settler().getWork().decideNow(level);
        helper.assertTrue(layout.settler().getWork().status(layout.craft()) == JobStatus.MISSING_INPUTS,
                "Status: " + layout.settler().getWork().status(layout.craft()));
        helper.assertTrue(inputsFrom(layout, layout.second()).isEmpty(), "Nothing is fetched from the second Clerk: " + layout.setup().settlement().deliveries());
        end(layout);
        helper.succeed();
    }

    /**
     * A provider that offers {@code planned} the first time it is asked for a seed and {@code later} (0: nothing) every time after,
     * as a table does once shelves were added or taken away between planning and making.
     */
    private static OfferProvider changing(int planned, int later) {
        Map<Long, AtomicInteger> asked = new HashMap<>();
        return (level, table, seed) -> {
            int offered = asked.computeIfAbsent(seed, key -> new AtomicInteger()).getAndIncrement() == 0 ? planned : later;
            return List.of(new TableOffer(0, List.of()), new TableOffer(0, List.of()), offered == 0 ? new TableOffer(0, List.of())
                    : new TableOffer(offered, List.of(new EnchantmentInstance(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                            .getOrThrow(Enchantments.SHARPNESS), 2))));
        };
    }

    /** What the Home Clerk, the buffer and the drop-off of the JobBlock hold of an item together. */
    private static int everywhere(ServerLevel level, EnchanterGameTests.Setup setup, BlockPos craft, Settler settler, Item item) {
        return EnchanterGameTests.count(level, setup.clerk(), item) + ClerkStorage.stock(level, craft, false).count(stack -> stack.is(item))
                + settler.getWork().buffer(craft).stacks().stream().filter(stack -> stack.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    /**
     * Shelves were added between planning and making: the table now offers a stronger book than the one priced. The inputs stay
     * where they are, no book is made at the old price, and the failed execution earns no Job EXP.
     */
    private static void strongerOfferMakesNothing(GameTestHelper helper) {
        changedTable(helper, STRONGER_LEVEL);
    }

    /** The table offers nothing any more when the book is made: the same, nothing is made, counted or paid. */
    private static void goneOfferCountsNoCraft(GameTestHelper helper) {
        changedTable(helper, 0);
    }

    private static void changedTable(GameTestHelper helper, int later) {
        ServerLevel level = helper.getLevel();
        TableOffers.use(changing(PLANNED_LEVEL, later));
        EnchanterGameTests.Setup setup = EnchanterGameTests.setup(helper, List.of(new ItemStack(Items.BOOK, 1), new ItemStack(ModItems.EXPERIENCE_NUGGET.get(), 3)));
        BlockPos craft = EnchanterGameTests.workshop(helper, new BlockPos(1, 1, 5), true);
        Settler settler = EnchanterGameTests.enchanterAt(helper, setup, craft);
        int exp = settler.getSkills().get(EnchanterGameTests.enchanter()).exp();
        CraftspersonGameTests.catchUp(level, settler, WORK_TICKS);

        helper.assertTrue(everywhere(level, setup, craft, settler, Items.ENCHANTED_BOOK) == 0, "No book is made");
        helper.assertTrue(everywhere(level, setup, craft, settler, Items.BOOK) == 1, "The plain book is not lost: " + everywhere(level, setup, craft, settler, Items.BOOK));
        helper.assertTrue(everywhere(level, setup, craft, settler, ModItems.EXPERIENCE_NUGGET.get()) == 3, "The nuggets are not lost");
        helper.assertTrue(settler.getSkills().get(EnchanterGameTests.enchanter()).exp() == exp, "A failed execution earns no EXP");
        EnchanterGameTests.cleanUp(setup, settler);
        helper.succeed();
    }

    /**
     * Without an XP item the Enchanter scans the table once and shows "Missing inputs"; the next decisions within the skip show the
     * same without scanning again.
     */
    private static void missingInputsScanOnce(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<Long> seeds = new ArrayList<>();
        TableOffers.use(EnchanterGameTests.fixed(seeds, 0, 0, PLANNED_LEVEL));
        EnchanterGameTests.Setup setup = EnchanterGameTests.setup(helper, List.of(new ItemStack(Items.BOOK, 1)));
        BlockPos craft = EnchanterGameTests.workshop(helper, new BlockPos(1, 1, 5), true);
        Settler settler = EnchanterGameTests.enchanterAt(helper, setup, craft);
        for (int i = 0; i < DECISIONS; i++) {
            settler.getWork().decideNow(level);
            helper.assertTrue(settler.getWork().status(craft) == JobStatus.MISSING_INPUTS, "Decision " + i + ", status: " + settler.getWork().status(craft));
        }
        helper.assertTrue(seeds.size() == 1, "The table is scanned once: " + seeds);
        List<Item> icons = settler.getWork().recentThoughts().stream().filter(show -> show.bubble() == ThoughtBubble.MISSING_INPUTS)
                .map(ThoughtBubble.Show::icon).distinct().toList();
        helper.assertTrue(icons.size() == 1 && icons.getFirst() != Items.CRAFTING_TABLE,
                "One missing item in the bubble while the step is skipped: " + icons);
        EnchanterGameTests.cleanUp(setup, settler);
        helper.succeed();
    }
}
