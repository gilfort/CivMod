package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.OwnStep;
import com.gilfort.civmod.enchanting.TableOffers;
import com.gilfort.civmod.job.EnchanterProfile;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.BookSwitch;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the Enchanter's combining (#512, spec #503, vault {@code Jobs/Enchanter.md}): two equal books of one
 * enchantment and one rank become one book of the next rank, for free, up to the highest level the enchantment allows,
 * before the next new book, also in catch-up. The setup helpers are those of {@link EnchanterGameTests}.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class BookCombiningGameTests {

    private BookCombiningGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "enchanter_combine_pair", BookCombiningGameTests::combinePair);
            TestFunctions.register(helper, "enchanter_combine_chain", BookCombiningGameTests::combineChain);
            TestFunctions.register(helper, "enchanter_combine_stops_at_max", BookCombiningGameTests::stopsAtMax);
            TestFunctions.register(helper, "enchanter_combine_leaves_unequal", BookCombiningGameTests::leavesUnequal);
            TestFunctions.register(helper, "enchanter_combine_before_new_book", BookCombiningGameTests::beforeNewBook);
            TestFunctions.register(helper, "enchanter_combine_at_cap", BookCombiningGameTests::atCap);
            TestFunctions.register(helper, "enchanter_combine_switch_off", BookCombiningGameTests::switchOff);
        });
    }

    /** An enchanted book with the given enchantments, each at its level. */
    private static ItemStack book(ServerLevel level, int amount, Object... enchantmentAndLevel) {
        ItemStack book = new ItemStack(Items.ENCHANTED_BOOK, amount);
        EnchantmentHelper.updateEnchantments(book, enchantments -> {
            for (int i = 0; i < enchantmentAndLevel.length; i += 2) {
                @SuppressWarnings("unchecked")
                ResourceKey<Enchantment> key = (ResourceKey<Enchantment>) enchantmentAndLevel[i];
                enchantments.set(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key), (Integer) enchantmentAndLevel[i + 1]);
            }
        });
        return book;
    }

    /** How many enchanted books of exactly this single enchantment and level the Home Clerk store holds. */
    private static int books(ServerLevel level, BlockPos clerk, ResourceKey<Enchantment> enchantment, int rank) {
        return EnchanterGameTests.count(level, clerk, stack -> {
            ItemEnchantments stored = stack.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
            return stack.is(Items.ENCHANTED_BOOK) && stored.size() == 1
                    && stored.keySet().stream().anyMatch(holder -> holder.is(enchantment) && stored.getLevel(holder) == rank);
        });
    }

    private static int allBooks(ServerLevel level, BlockPos clerk) {
        return EnchanterGameTests.count(level, clerk, Items.ENCHANTED_BOOK);
    }

    private static void run(GameTestHelper helper, List<ItemStack> stock, int cap, Check check) {
        run(helper, stock, cap, craft -> {
        }, check);
    }

    private static void run(GameTestHelper helper, List<ItemStack> stock, int cap, Consumer<BlockPos> before, Check check) {
        ServerLevel level = helper.getLevel();
        TableOffers.use(EnchanterGameTests.fixed(new ArrayList<>(), 0, 0, 8));
        EnchanterGameTests.Setup setup = EnchanterGameTests.setup(helper, singles(stock));
        BlockPos craft = EnchanterGameTests.workshop(helper, new BlockPos(1, 1, 5), true);
        Settler settler = EnchanterGameTests.enchanterAt(helper, setup, craft);
        EnchanterGameTests.withCap(cap, () -> {
            before.accept(craft);
            CraftspersonGameTests.catchUp(level, settler, EnchanterGameTests.WORK_TICKS);
        });
        check.after(level, setup.clerk());
        EnchanterGameTests.cleanUp(setup, settler);
        helper.succeed();
    }

    /** Enchanted books do not stack: a stack of several becomes that many single books, one per chest slot. */
    private static List<ItemStack> singles(List<ItemStack> stock) {
        List<ItemStack> singles = new ArrayList<>();
        for (ItemStack stack : stock) {
            if (stack.getMaxStackSize() == 1) {
                for (int i = 0; i < stack.getCount(); i++) {
                    singles.add(stack.copyWithCount(1));
                }
            } else {
                singles.add(stack);
            }
        }
        return singles;
    }

    private interface Check {
        void after(ServerLevel level, BlockPos clerk);
    }

    /** Two Sharpness II books become one Sharpness III book in catch-up; the plain book and the nuggets in the store stay untouched. */
    private static void combinePair(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        run(helper, List.of(book(level, 2, Enchantments.SHARPNESS, 2), new ItemStack(Items.BOOK, 1), new ItemStack(ModItems.EXPERIENCE_NUGGET.get(), 3)), 1,
                (l, clerk) -> {
                    helper.assertTrue(books(l, clerk, Enchantments.SHARPNESS, 3) == 1, "One Sharpness III: " + allBooks(l, clerk));
                    helper.assertTrue(allBooks(l, clerk) == 1, "Only the two books were used up and no new book was made at the cap: " + allBooks(l, clerk));
                    helper.assertTrue(EnchanterGameTests.count(l, clerk, Items.BOOK) == 1, "The plain book stays");
                    helper.assertTrue(EnchanterGameTests.count(l, clerk, ModItems.EXPERIENCE_NUGGET.get()) == 3, "Combining costs no XP");
                });
    }

    /** Four Sharpness II books become two Sharpness III books and those one Sharpness IV book; an odd book stays. */
    private static void combineChain(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        run(helper, List.of(book(level, 5, Enchantments.SHARPNESS, 2)), 20, (l, clerk) -> {
            helper.assertTrue(books(l, clerk, Enchantments.SHARPNESS, 4) == 1, "One Sharpness IV");
            helper.assertTrue(books(l, clerk, Enchantments.SHARPNESS, 2) == 1, "The odd Sharpness II stays");
            helper.assertTrue(allBooks(l, clerk) == 2, "Nothing else: " + allBooks(l, clerk));
        });
    }

    /**
     * Combining stops at the enchantment's own maximum, read from the enchantment (so a mod's higher maximum counts): Sharpness V
     * (maximum 5) and Mending I (maximum 1) stay as pairs, Protection III (maximum 4) becomes IV and no further.
     */
    private static void stopsAtMax(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        run(helper, List.of(book(level, 2, Enchantments.SHARPNESS, 5), book(level, 2, Enchantments.MENDING, 1), book(level, 4, Enchantments.PROTECTION, 3)), 20,
                (l, clerk) -> {
                    helper.assertTrue(books(l, clerk, Enchantments.SHARPNESS, 5) == 2, "Sharpness V stays a pair");
                    helper.assertTrue(books(l, clerk, Enchantments.MENDING, 1) == 2, "Mending I stays a pair");
                    helper.assertTrue(books(l, clerk, Enchantments.PROTECTION, 4) == 2, "Protection III pairs become two IV");
                    helper.assertTrue(books(l, clerk, Enchantments.PROTECTION, 3) == 0, "No Protection III left");
                    helper.assertTrue(allBooks(l, clerk) == 6, "Nothing else: " + allBooks(l, clerk));
                });
    }

    /**
     * Not equal means not combined: another rank, another enchantment, and books with several enchantments, even two equal
     * ones.
     */
    private static void leavesUnequal(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        run(helper, List.of(book(level, 1, Enchantments.SHARPNESS, 2), book(level, 1, Enchantments.SHARPNESS, 3), book(level, 1, Enchantments.PROTECTION, 2),
                book(level, 2, Enchantments.SHARPNESS, 2, Enchantments.UNBREAKING, 1)), 20, (l, clerk) -> {
                    helper.assertTrue(allBooks(l, clerk) == 5, "All five books stay: " + allBooks(l, clerk));
                    helper.assertTrue(books(l, clerk, Enchantments.SHARPNESS, 2) == 1 && books(l, clerk, Enchantments.SHARPNESS, 3) == 1
                            && books(l, clerk, Enchantments.PROTECTION, 2) == 1, "The single books are as they were");
                    helper.assertTrue(EnchanterGameTests.count(l, clerk, stack -> stack.is(Items.ENCHANTED_BOOK)
                            && stack.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY).size() == 2) == 2, "The two-enchantment books stay");
                });
    }

    /**
     * With a pair in stock and everything for a new book too, the step plans the combining first: its inputs are the two
     * books, not a plain book.
     */
    private static void beforeNewBook(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TableOffers.use(EnchanterGameTests.fixed(new ArrayList<>(), 0, 0, 8));
        EnchanterGameTests.Setup setup = EnchanterGameTests.setup(helper, List.of());
        BlockPos craft = EnchanterGameTests.workshop(helper, new BlockPos(1, 1, 5), true);
        Settler settler = EnchanterGameTests.enchanterAt(helper, setup, craft);
        OwnStep step = new EnchanterProfile().ownStep().orElseThrow();
        OwnStep.Context context = new OwnStep.Context(level, 1, level.getRandom(), false, craft, helper.absolutePos(new BlockPos(3, 1, 5)));
        ItemStack sharp = book(level, 1, Enchantments.SHARPNESS, 2);
        Map<ItemKey, Integer> have = new HashMap<>();
        have.put(ItemKey.of(Items.BOOK), 5);
        have.put(ItemKey.of(ModItems.EXPERIENCE_NUGGET.get()), 20);
        have.put(ItemKey.of(sharp), 2);

        Optional<OwnStep.Plan> plan = step.idle(context, have);
        helper.assertTrue(plan.isPresent(), "A plan");
        helper.assertTrue(plan.get().inputs().equals(List.of(ItemKey.of(sharp), ItemKey.of(sharp))), "The pair is the input: " + plan.get().inputs());
        helper.assertTrue(plan.get().executions() == 1, "One pair, one execution: " + plan.get().executions());

        have.put(ItemKey.of(sharp), 1);
        plan = step.idle(context, have);
        helper.assertTrue(plan.isPresent() && plan.get().inputs().getFirst().equals(ItemKey.of(Items.BOOK)), "A single book makes the next new book: " + plan);
        EnchanterGameTests.cleanUp(setup, settler);
        helper.succeed();
    }

    /**
     * A combine lowers the number of books, so the cap never stops it: at the cap with a pair in stock the pair is combined,
     * and a new book follows only when the count is below the cap again.
     */
    private static void atCap(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        run(helper, List.of(book(level, 2, Enchantments.SHARPNESS, 2)), 2, (l, clerk) -> {
            helper.assertTrue(books(l, clerk, Enchantments.SHARPNESS, 3) == 1, "Combined at the cap");
            helper.assertTrue(allBooks(l, clerk) == 1, "No plain book, so no new book: " + allBooks(l, clerk));
        });
    }

    /** The switch at the JobBlock turns the Enchanter's idle work off, combining too. */
    private static void switchOff(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        run(helper, List.of(book(level, 2, Enchantments.SHARPNESS, 2)), 20, craft -> BookSwitch.set(level, craft, false),
                (l, clerk) -> helper.assertTrue(books(l, clerk, Enchantments.SHARPNESS, 2) == 2, "Nothing combined while off"));
    }
}
