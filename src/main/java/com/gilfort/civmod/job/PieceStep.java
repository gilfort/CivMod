package com.gilfort.civmod.job;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import com.gilfort.civmod.api.OwnStep;
import com.gilfort.civmod.logistics.EnchantMark;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/**
 * The Enchanter's own step that enchants a requested piece (vault {@code Jobs/Enchanter.md}, spec #503). It claims a request
 * with the mark "enchanted" for a piece that can be enchanted. One execution takes the plain piece and the books chosen for it
 * out of the buffer and gives back the piece with the books' enchantments. The Clerk store holds the books; the plain piece
 * comes from the store too, or the Producing loop asks for it with a Sub-Request.
 * <p>
 * The books that fit follow the player's rules: the stack must support the enchantment ({@link ItemStack#supportsEnchantment},
 * which mods can change), it must be compatible with the enchantments chosen before ({@link Enchantment#areCompatible}, which
 * also tells that the same enchantment is not applied twice), and a book with nothing but curses is no help. The number of books
 * follows the mark ({@link EnchantPieceNumbers}); the order they are tried in comes from a seed drawn while planning, so a plan
 * can be repeated.
 */
final class PieceStep implements OwnStep {

    /** Operations one piece takes. */
    private static final double PIECE_WORK_TIME = 1.0;
    /**
     * What the plan of a piece makes: the piece that fulfils the request. It is also how {@link EnchanterStep} tells a piece plan
     * from a book plan.
     *
     * @param request the request the piece is made for
     */
    record Product(Request request) implements Predicate<ItemStack> {

        @Override
        public boolean test(ItemStack stack) {
            return request.fulfilledBy(ItemKey.of(stack));
        }
    }

    /** What the plan asks for when no book fits: an enchanted book without enchantments, which no store holds on purpose. */
    static final ItemKey NO_FITTING_BOOK = ItemKey.of(Items.ENCHANTED_BOOK);

    @Override
    public boolean claims(ServerLevel level, Request request) {
        if (!request.marked()) {
            return false;
        }
        ItemStack piece = request.item().toStack();
        return !piece.isEmpty() && !piece.is(Items.BOOK) && !piece.is(Items.ENCHANTED_BOOK) && piece.isEnchantable();
    }

    @Override
    public Plan plan(Context context, Request request, Map<ItemKey, Integer> have) {
        long seed = context.random().nextLong();
        RandomSource random = RandomSource.create(seed);
        ItemStack piece = request.item().toStack();
        List<ItemKey> books = fitting(piece, have, EnchantPieceNumbers.books(request.mark(), context.skill(), random), random);
        List<ItemKey> inputs = new ArrayList<>();
        inputs.add(request.item());
        // With no fitting book the plan asks for one that nothing holds, so the loop shows it as missing and the piece waits.
        inputs.addAll(books.isEmpty() ? List.of(NO_FITTING_BOOK) : books);
        return new Plan(new Product(request), inputs, request.amount(), PIECE_WORK_TIME, seed);
    }

    @Override
    public List<ItemStack> execute(Context context, Plan plan, BlockPos station, List<ItemStack> consumed) {
        ItemStack piece = consumed.getFirst();
        for (ItemStack book : consumed.subList(1, consumed.size())) {
            ItemEnchantments stored = book.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
            EnchantmentHelper.updateEnchantments(piece, enchantments -> stored.entrySet().forEach(entry -> enchantments.upgrade(entry.getKey(), entry.getIntValue())));
        }
        return List.of(piece);
    }

    /**
     * @param piece  the plain piece
     * @param have   what the settler can reach
     * @param wanted how many books at most
     * @param random the order the books are tried in
     * @return the books that fit the piece and each other, at most {@code wanted}, all of them if fewer fit
     */
    private static List<ItemKey> fitting(ItemStack piece, Map<ItemKey, Integer> have, int wanted, RandomSource random) {
        List<ItemKey> candidates = new ArrayList<>(have.entrySet().stream()
                .filter(entry -> entry.getValue() > 0 && entry.getKey().item() == Items.ENCHANTED_BOOK)
                .map(Map.Entry::getKey).filter(key -> !stored(key).isEmpty())
                .sorted(Comparator.comparing(ItemKey::toString)).toList());
        for (int i = candidates.size() - 1; i > 0; i--) {
            candidates.add(candidates.remove(random.nextInt(i + 1)));
        }
        List<ItemKey> chosen = new ArrayList<>();
        List<Holder<Enchantment>> applied = new ArrayList<>();
        for (ItemKey candidate : candidates) {
            if (chosen.size() >= wanted) {
                break;
            }
            ItemEnchantments stored = stored(candidate);
            if (EnchantMark.hasBlessing(stored) && stored.keySet().stream().allMatch(enchantment -> piece.supportsEnchantment(enchantment)
                    && EnchantmentHelper.isEnchantmentCompatible(applied, enchantment))) {
                chosen.add(candidate);
                applied.addAll(stored.keySet());
            }
        }
        return chosen;
    }

    private static ItemEnchantments stored(ItemKey book) {
        return book.toStack().getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
    }
}
