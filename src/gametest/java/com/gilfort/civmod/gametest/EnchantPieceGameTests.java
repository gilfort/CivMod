package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.OfferProvider;
import com.gilfort.civmod.api.TableOffer;
import com.gilfort.civmod.enchanting.TableOffers;
import com.gilfort.civmod.job.EnchantPieceNumbers;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.logistics.EnchantMark;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Holds;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.OneTimeOrders;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the Enchanter's work on a requested piece (#514, spec #503, vault {@code Jobs/Enchanter.md}): the number of
 * books by need tier and skill, the choice of fitting books, the delivery that fulfils the request and is held for its
 * holder, the Sub-Request for the plain piece, the wait without a fitting book, and that nothing starts without a marked
 * request. Every run goes through the catch-up path or a live decision, as the other Producing jobs do.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class EnchantPieceGameTests {

    private static final long WORK_TICKS = 6000L;
    private static final ItemKey PICKAXE = ItemKey.of(Items.IRON_PICKAXE);
    /** Settler skill that gives 2 books at need tier 4, 4 at need tier 5 and 2 to 4 for the player's order. */
    private static final int SKILL_FORTY = 40;

    private EnchantPieceGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "enchant_piece_book_count", EnchantPieceGameTests::bookCount);
            TestFunctions.register(helper, "enchant_piece_tier_four", EnchantPieceGameTests::tierFour);
            TestFunctions.register(helper, "enchant_piece_tier_five_takes_all", EnchantPieceGameTests::tierFiveTakesAll);
            TestFunctions.register(helper, "enchant_piece_minimum_one_book", EnchantPieceGameTests::minimumOneBook);
            TestFunctions.register(helper, "enchant_piece_player_order", EnchantPieceGameTests::playerOrder);
            TestFunctions.register(helper, "enchant_piece_no_fitting_book", EnchantPieceGameTests::noFittingBook);
            TestFunctions.register(helper, "enchant_piece_plain_piece_sub_request", EnchantPieceGameTests::plainPieceSubRequest);
            TestFunctions.register(helper, "enchant_piece_not_on_its_own", EnchantPieceGameTests::notOnItsOwn);
            TestFunctions.register(helper, "enchant_piece_waits_for_made_book", EnchantPieceGameTests::waitsForMadeBook);
            TestFunctions.register(helper, "enchant_piece_other_clerk", EnchantPieceGameTests::otherClerk);
            TestFunctions.register(helper, "enchant_piece_other_clerk_sub_request", EnchantPieceGameTests::otherClerkSubRequest);
        });
    }

    private static Job enchanter() {
        return ModJobs.ENCHANTER.get();
    }

    private static Holder<Enchantment> holder(ServerLevel level, ResourceKey<Enchantment> key) {
        return level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key);
    }

    private static ItemStack book(ServerLevel level, ResourceKey<Enchantment> enchantment, int rank) {
        ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
        EnchantmentHelper.updateEnchantments(book, enchantments -> enchantments.set(holder(level, enchantment), rank));
        return book;
    }

    /** The scene of a test: the Home Clerk with its store, the Enchanter at its workshop. */
    private record Scene(EnchanterGameTests.Setup setup, BlockPos clerk, BlockPos craft, Settler settler) {
    }

    private static Scene scene(GameTestHelper helper, List<ItemStack> stock, int skill) {
        EnchanterGameTests.Setup setup = EnchanterGameTests.setup(helper, stock);
        BlockPos craft = EnchanterGameTests.workshop(helper, new BlockPos(1, 1, 5), true);
        StationTypeGameTests.setLevel(helper, new BlockPos(1, 1, 5), 5);
        Settler settler = EnchanterGameTests.enchanterAt(helper, setup, craft);
        settler.getSkills().set(enchanter(), new SettlerSkills.Skill(skill, 0));
        return new Scene(setup, setup.clerk(), craft, settler);
    }

    private static void end(GameTestHelper helper, Scene scene) {
        TableOffers.useVanilla();
        TestAssignments.unassign(scene.setup().data(), scene.clerk());
        TestAssignments.unassign(scene.setup().data(), scene.craft());
        scene.settler().discard();
        helper.succeed();
    }

    /** What the Clerk's chest holds, by thing; unlike the Clerk's stock it counts what is held for someone. */
    private static Map<ItemKey, Integer> chest(GameTestHelper helper) {
        Container chest = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(new BlockPos(4, 1, 1)));
        Map<ItemKey, Integer> counts = new HashMap<>();
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            ItemStack stack = chest.getItem(slot);
            if (!stack.isEmpty()) {
                counts.merge(ItemKey.of(stack), stack.getCount(), Integer::sum);
            }
        }
        return counts;
    }

    /** The enchanted pieces of an item in the Clerk's chest, by their number of enchantments. */
    private static List<Integer> enchantedPieces(GameTestHelper helper, ItemKey plain) {
        List<Integer> found = new ArrayList<>();
        for (Map.Entry<ItemKey, Integer> entry : chest(helper).entrySet()) {
            ItemKey key = entry.getKey();
            if (key.enchantedPiece() && key.withoutEnchantments().equals(plain)) {
                for (int i = 0; i < entry.getValue(); i++) {
                    found.add(key.toStack().getEnchantments().size());
                }
            }
        }
        return found;
    }

    private static int count(GameTestHelper helper, ItemKey key) {
        return chest(helper).getOrDefault(key, 0);
    }

    private static List<ItemStack> pickaxeAndBooks(ServerLevel level) {
        return List.of(new ItemStack(Items.IRON_PICKAXE), book(level, Enchantments.EFFICIENCY, 3), book(level, Enchantments.UNBREAKING, 2),
                book(level, Enchantments.FORTUNE, 2), book(level, Enchantments.SHARPNESS, 4));
    }

    private static Request post(Scene scene, UUID holder, EnchantMark mark) {
        return Requests.postReserved(scene.setup().data(), scene.setup().settlement(), PICKAXE, 1, scene.clerk(), ReservedFor.settler(holder), mark);
    }

    // ---------------------------------------------------------------- the numbers

    /** Job level / 20 at tier 4, job level / 10 at tier 5, at least 1, and the player's order anywhere between both. */
    private static void bookCount(GameTestHelper helper) {
        RandomSource random = RandomSource.create(7L);
        int[][] expected = {
                // skill, tier 4, tier 5
                {100, 5, 10}, {40, 2, 4}, {20, 1, 2}, {19, 1, 1}, {10, 1, 1}, {1, 1, 1}, {0, 1, 1}, {61, 3, 6}};
        for (int[] row : expected) {
            int tier4 = EnchantPieceNumbers.books(EnchantMark.TIER_4, row[0], random);
            int tier5 = EnchantPieceNumbers.books(EnchantMark.TIER_5, row[0], random);
            helper.assertTrue(tier4 == row[1], "Skill " + row[0] + " tier 4 gives " + row[1] + ", not " + tier4);
            helper.assertTrue(tier5 == row[2], "Skill " + row[0] + " tier 5 gives " + row[2] + ", not " + tier5);
        }
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < 400; i++) {
            int books = EnchantPieceNumbers.books(EnchantMark.FROM_PLAYER, 100, random);
            helper.assertTrue(books >= 5 && books <= 10, "The player's order at skill 100 gives 5 to 10: " + books);
            seen.add(books);
        }
        helper.assertTrue(seen.size() == 6, "Every number from 5 to 10 comes up: " + seen);
        helper.succeed();
    }

    // ---------------------------------------------------------------- the work

    /**
     * A request of need tier 4 at skill 40 takes 2 fitting books: the sharpness book that does not fit a pickaxe stays, so does
     * the third fitting one. The enchanted piece is in the store, the plain one is gone, and the result is held for the settler
     * under its enchanted key, so the request counts as fulfilled for its holder.
     */
    private static void tierFour(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Scene scene = scene(helper, pickaxeAndBooks(level), SKILL_FORTY);
        // A hold lasts while its holder is a settler of the settlement.
        Settler customer = ClerkGameTests.settler(helper, new BlockPos(6, 1, 7), scene.setup().data(), scene.setup().settlement());
        UUID holder = customer.getUUID();
        Request request = post(scene, holder, EnchantMark.TIER_4);
        CraftspersonGameTests.catchUp(level, scene.settler(), WORK_TICKS);

        helper.assertTrue(enchantedPieces(helper, PICKAXE).equals(List.of(2)), "One pickaxe with 2 enchantments: " + enchantedPieces(helper, PICKAXE));
        helper.assertTrue(count(helper, PICKAXE) == 0, "The plain pickaxe is used");
        helper.assertTrue(count(helper, ItemKey.of(book(level, Enchantments.SHARPNESS, 4))) == 1, "The book that does not fit stays");
        long booksLeft = chest(helper).entrySet().stream()
                .filter(entry -> entry.getKey().item() == Items.ENCHANTED_BOOK).mapToLong(Map.Entry::getValue).sum();
        helper.assertTrue(booksLeft == 2, "Two of four books are left: " + booksLeft);
        helper.assertTrue(Requests.get(scene.setup().settlement(), request.id()).isEmpty(), "The request is done");
        boolean held = Holds.heldFor(scene.setup().settlement(), ReservedFor.settler(holder)).getOrDefault(scene.clerk(), Map.of()).keySet().stream()
                .anyMatch(key -> request.fulfilledBy(key) && key.enchantedPiece());
        helper.assertTrue(held, "The enchanted piece is held for the settler: " + Holds.heldFor(scene.setup().settlement(), ReservedFor.settler(holder)));
        customer.discard();
        end(helper, scene);
    }

    /** A request of need tier 5 at skill 40 wants 4 books, has only 3 that fit, and takes all 3. */
    private static void tierFiveTakesAll(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Scene scene = scene(helper, pickaxeAndBooks(level), SKILL_FORTY);
        post(scene, UUID.randomUUID(), EnchantMark.TIER_5);
        CraftspersonGameTests.catchUp(level, scene.settler(), WORK_TICKS);
        helper.assertTrue(enchantedPieces(helper, PICKAXE).equals(List.of(3)), "All three fitting books: " + enchantedPieces(helper, PICKAXE));
        end(helper, scene);
    }

    /** Below skill 20 the rule gives 0 books, which is raised to 1. */
    private static void minimumOneBook(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Scene scene = scene(helper, pickaxeAndBooks(level), 10);
        post(scene, UUID.randomUUID(), EnchantMark.TIER_4);
        CraftspersonGameTests.catchUp(level, scene.settler(), WORK_TICKS);
        helper.assertTrue(enchantedPieces(helper, PICKAXE).equals(List.of(1)), "One book: " + enchantedPieces(helper, PICKAXE));
        end(helper, scene);
    }

    /** The player's one-time order at skill 40 gets 2 to 4 books (it has 4 that fit) and is fulfilled in the store. */
    private static void playerOrder(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ItemStack> stock = new ArrayList<>(pickaxeAndBooks(level));
        stock.add(book(level, Enchantments.MENDING, 1));
        Scene scene = scene(helper, stock, SKILL_FORTY);
        Request order = OneTimeOrders.place(scene.setup().data(), scene.clerk(), PICKAXE, 1, EnchantMark.FROM_PLAYER).orElseThrow();
        CraftspersonGameTests.catchUp(level, scene.settler(), WORK_TICKS);
        List<Integer> pieces = enchantedPieces(helper, PICKAXE);
        helper.assertTrue(pieces.size() == 1 && pieces.getFirst() >= 2 && pieces.getFirst() <= 4, "2 to 4 enchantments: " + pieces);
        helper.assertTrue(Requests.get(scene.setup().settlement(), order.id()).isEmpty(), "The order is done");
        end(helper, scene);
    }

    /**
     * With no book that fits the piece waits: it stays in the store, the request stays open and says an enchanted book is
     * missing, and the Enchanter shows the thought bubble for missing inputs.
     */
    private static void noFittingBook(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Scene scene = scene(helper, List.of(new ItemStack(Items.IRON_PICKAXE), book(level, Enchantments.SHARPNESS, 4)), SKILL_FORTY);
        Request request = post(scene, UUID.randomUUID(), EnchantMark.TIER_4);
        scene.settler().getWork().decideNow(level);

        helper.assertTrue(scene.settler().getWork().status(scene.craft()) == JobStatus.MISSING_INPUTS, "Status: " + scene.settler().getWork().status(scene.craft()));
        helper.assertTrue(scene.settler().getWork().recentThoughts().stream().anyMatch(show -> show.bubble() == ThoughtBubble.MISSING_INPUTS && show.on()),
                "The bubble shows: " + scene.settler().getWork().recentThoughts());
        Request open = Requests.get(scene.setup().settlement(), request.id()).orElseThrow();
        helper.assertTrue(open.amount() == 1 && open.claims().isEmpty(), "The request stays open: " + open);
        helper.assertTrue(open.missing().stream().anyMatch(missing -> missing.item().item() == Items.ENCHANTED_BOOK), "It says a book is missing: " + open.missing());
        helper.assertTrue(count(helper, PICKAXE) == 1 && enchantedPieces(helper, PICKAXE).isEmpty(), "The piece waits in the store");
        end(helper, scene);
    }

    /**
     * Without the plain piece in the store the Enchanter posts a Sub-Request for it under the marked request; a Craftsperson
     * with a pattern for it makes the piece, it waits for the parent, and the Enchanter enchants it.
     */
    private static void plainPieceSubRequest(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Scene scene = scene(helper, List.of(new ItemStack(Items.COBBLESTONE, 3), new ItemStack(Items.STICK, 2), book(level, Enchantments.EFFICIENCY, 3),
                book(level, Enchantments.UNBREAKING, 2)), SKILL_FORTY);
        BlockPos crafterBlock = CraftspersonGameTests.craftsperson(helper, new BlockPos(1, 1, 9));
        CraftspersonGameTests.placeTable(helper, new BlockPos(3, 1, 9));
        CraftspersonGameTests.define(helper, crafterBlock, 0, Items.STONE_PICKAXE);
        Settler crafter = EnchanterGameTests.worker(helper, scene.setup(), crafterBlock, new BlockPos(2, 1, 11), "Carl", CraftspersonGameTests.craftJob());
        ItemKey stonePickaxe = ItemKey.of(Items.STONE_PICKAXE);
        Request request = Requests.postReserved(scene.setup().data(), scene.setup().settlement(), stonePickaxe, 1, scene.clerk(),
                ReservedFor.settler(UUID.randomUUID()), EnchantMark.TIER_4);

        CraftspersonGameTests.catchUp(level, scene.settler(), WORK_TICKS);
        helper.assertTrue(Requests.children(scene.setup().settlement(), request.id()).stream().anyMatch(child -> child.item().equals(stonePickaxe) && !child.marked()),
                "A request for the plain piece under the marked one: " + Requests.byPriority(scene.setup().settlement()));
        helper.assertTrue(enchantedPieces(helper, stonePickaxe).isEmpty(), "Nothing enchanted yet");

        CraftspersonGameTests.catchUp(level, crafter, WORK_TICKS);
        CraftspersonGameTests.catchUp(level, scene.settler(), WORK_TICKS);
        helper.assertTrue(enchantedPieces(helper, stonePickaxe).equals(List.of(2)),
                "The Smith's piece is enchanted with 2 books: " + enchantedPieces(helper, stonePickaxe) + ", status " + scene.settler().getWork().status(scene.craft()));
        helper.assertTrue(Requests.get(scene.setup().settlement(), request.id()).isEmpty(), "The request is done");
        TestAssignments.unassign(scene.setup().data(), crafterBlock);
        crafter.discard();
        end(helper, scene);
    }

    /** Pieces and fitting books in the store, but no marked request: the Enchanter enchants nothing. */
    private static void notOnItsOwn(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Scene scene = scene(helper, pickaxeAndBooks(level), SKILL_FORTY);
        CraftspersonGameTests.catchUp(level, scene.settler(), WORK_TICKS);
        helper.assertTrue(count(helper, PICKAXE) == 1 && enchantedPieces(helper, PICKAXE).isEmpty(), "The pickaxe stays plain");
        helper.assertTrue(count(helper, ItemKey.of(book(level, Enchantments.EFFICIENCY, 3))) == 1, "The books stay");
        end(helper, scene);
    }

    /**
     * No book is in the store when the request comes, but plain book and XP items are: the Enchanter makes a book for it while the
     * piece waits, and enchants the piece with that book once it is there.
     */
    private static void waitsForMadeBook(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        OfferProvider efficiencyOffer = (offered, table, seed) -> List.of(new TableOffer(0, List.of()), new TableOffer(0, List.of()),
                new TableOffer(8, List.of(new EnchantmentInstance(holder(offered, Enchantments.EFFICIENCY), 2))));
        TableOffers.use(efficiencyOffer);
        Scene scene = scene(helper, List.of(new ItemStack(Items.IRON_PICKAXE), new ItemStack(Items.BOOK, 1), new ItemStack(ModItems.EXPERIENCE_NUGGET.get(), 3)),
                SKILL_FORTY);
        post(scene, UUID.randomUUID(), EnchantMark.TIER_4);
        CraftspersonGameTests.catchUp(level, scene.settler(), WORK_TICKS);
        helper.assertTrue(enchantedPieces(helper, PICKAXE).equals(List.of(1)),
                "The made book enchants the piece: " + enchantedPieces(helper, PICKAXE) + ", status " + scene.settler().getWork().status(scene.craft()));
        end(helper, scene);
    }

    // ---------------------------------------------------------------- a request of another Clerk

    /** A second Clerk with its own linked chest, farther from the Enchanter's JobBlock than the Home Clerk. */
    private static BlockPos otherClerk(GameTestHelper helper, BlockPos relative) {
        TestSettlements.setBlock(helper, relative, ModBlocks.CLERK_BLOCK.get());
        ClerkGameTests.linkChest(helper, relative, relative.south());
        return helper.absolutePos(relative);
    }

    private static Request postFor(Scene scene, BlockPos clerk, UUID holder, ItemKey item) {
        return Requests.postReserved(scene.setup().data(), scene.setup().settlement(), item, 1, clerk, ReservedFor.settler(holder), EnchantMark.TIER_4);
    }

    /** How many enchanted pieces of a plain item a Clerk's linked storage holds. */
    private static long enchantedIn(ServerLevel level, BlockPos clerk, ItemKey plain) {
        Container store = ClerkGameTests.store(level, clerk);
        long found = 0;
        for (int slot = 0; slot < store.getContainerSize(); slot++) {
            ItemKey key = ItemKey.of(store.getItem(slot));
            found += key.enchantedPiece() && key.withoutEnchantments().equals(plain) ? store.getItem(slot).getCount() : 0;
        }
        return found;
    }

    /**
     * A settler of another Clerk asks for an enchanted pickaxe: the Enchanter takes the plain piece and the books from its Home Clerk
     * store only (spec #503), and the finished piece goes to the Clerk of the request, where it is held for the settler.
     */
    private static void otherClerk(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Scene scene = scene(helper, pickaxeAndBooks(level), SKILL_FORTY);
        BlockPos other = otherClerk(helper, new BlockPos(9, 1, 1));
        Settler customer = ClerkGameTests.settler(helper, new BlockPos(6, 1, 7), scene.setup().data(), scene.setup().settlement());
        Request request = postFor(scene, other, customer.getUUID(), PICKAXE);
        CraftspersonGameTests.catchUp(level, scene.settler(), WORK_TICKS);

        helper.assertTrue(enchantedIn(level, other, PICKAXE) == 1,
                "The enchanted pickaxe is in the Clerk of the request (status " + scene.settler().getWork().status(scene.craft()) + ")");
        helper.assertTrue(count(helper, PICKAXE) == 0, "The plain pickaxe came from the Home Clerk");
        helper.assertTrue(Requests.get(scene.setup().settlement(), request.id()).isEmpty(), "The request is done");
        boolean held = Holds.heldFor(scene.setup().settlement(), ReservedFor.settler(customer.getUUID())).getOrDefault(other, Map.of()).keySet().stream()
                .anyMatch(key -> request.fulfilledBy(key) && key.enchantedPiece());
        helper.assertTrue(held, "Held for the settler at the Clerk of the request");
        customer.discard();
        end(helper, scene);
    }

    /**
     * The plain piece of a marked request of another Clerk is asked for at the Enchanter's Home Clerk, where the Enchanter reads it:
     * the Smith's piece arrives there, is held for the request, and the finished piece goes to the Clerk of the request.
     */
    private static void otherClerkSubRequest(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Scene scene = scene(helper, List.of(new ItemStack(Items.COBBLESTONE, 3), new ItemStack(Items.STICK, 2), book(level, Enchantments.EFFICIENCY, 3),
                book(level, Enchantments.UNBREAKING, 2)), SKILL_FORTY);
        BlockPos other = otherClerk(helper, new BlockPos(9, 1, 1));
        BlockPos crafterBlock = CraftspersonGameTests.craftsperson(helper, new BlockPos(1, 1, 9));
        CraftspersonGameTests.placeTable(helper, new BlockPos(3, 1, 9));
        CraftspersonGameTests.define(helper, crafterBlock, 0, Items.STONE_PICKAXE);
        Settler crafter = EnchanterGameTests.worker(helper, scene.setup(), crafterBlock, new BlockPos(2, 1, 11), "Carl", CraftspersonGameTests.craftJob());
        ItemKey stonePickaxe = ItemKey.of(Items.STONE_PICKAXE);
        Request request = postFor(scene, other, UUID.randomUUID(), stonePickaxe);

        CraftspersonGameTests.catchUp(level, scene.settler(), WORK_TICKS);
        List<Request> children = Requests.children(scene.setup().settlement(), request.id());
        helper.assertTrue(children.size() == 1 && children.getFirst().item().equals(stonePickaxe) && children.getFirst().target().equals(Optional.of(scene.clerk())),
                "The plain piece is asked for at the Home Clerk: " + children);

        CraftspersonGameTests.catchUp(level, crafter, WORK_TICKS);
        CraftspersonGameTests.catchUp(level, scene.settler(), WORK_TICKS);
        helper.assertTrue(enchantedIn(level, other, stonePickaxe) == 1,
                "The enchanted piece is in the Clerk of the request (status " + scene.settler().getWork().status(scene.craft()) + ")");
        helper.assertTrue(Requests.get(scene.setup().settlement(), request.id()).isEmpty(), "The request is done");
        TestAssignments.unassign(scene.setup().data(), crafterBlock);
        crafter.discard();
        end(helper, scene);
    }
}
