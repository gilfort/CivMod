package com.gilfort.civmod.job;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.api.OwnStep;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The Enchanter's one own step: a request with the mark "enchanted" goes to {@link PieceStep}, the work without a request
 * goes to {@link BookStep}. A plan is told apart by its first input: a book plan starts with a plain book (a new book) or
 * an enchanted book (a combine), and a piece plan starts with the piece, which is never a book.
 */
final class EnchanterStep implements OwnStep {

    private final BookStep books = new BookStep();
    private final PieceStep pieces = new PieceStep();

    @Override
    public boolean claims(ServerLevel level, Request request) {
        return pieces.claims(level, request);
    }

    @Override
    public Plan plan(Context context, Request request, Map<ItemKey, Integer> have) {
        return pieces.plan(context, request, have);
    }

    @Override
    public Optional<Plan> idle(Context context, Map<ItemKey, Integer> have) {
        return books.idle(context, have);
    }

    @Override
    public List<ItemStack> execute(Context context, Plan plan, BlockPos station, List<ItemStack> consumed) {
        Item first = plan.inputs().getFirst().item();
        boolean bookWork = first == Items.BOOK || first == Items.ENCHANTED_BOOK;
        return bookWork ? books.execute(context, plan, station, consumed) : pieces.execute(context, plan, station, consumed);
    }
}
