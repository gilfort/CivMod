package com.gilfort.civmod.api;

import org.jetbrains.annotations.ApiStatus;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * An add-on's provider of the offers of the enchanting tables it owns (vault {@code Jobs/Enchanter.md}). A table block with a
 * menu of its own cannot be read by the base mod's rebuilt vanilla calculation; the add-on that adds it says which tables are
 * its own ({@link #declares}) and what they offer ({@link #offers}). Register it with {@link CivModApi#registerOfferProvider}.
 * <p>
 * The Enchanter asks the providers in the order they were registered and uses the first one that declares the table. A table
 * no provider declares gets the offers of the base mod. The base mod holds no code for any particular mod; this hook is the
 * only way a table with its own menu gets in.
 * <p>
 * Both methods run on the server thread, once per book the Enchanter makes (never per tick). A provider that throws is logged
 * and skipped; the next provider or the base mod answers for that call.
 */
@ApiStatus.Experimental
public interface TableOfferProvider extends OfferProvider {

    /**
     * @param level the level
     * @param table the position of an enchanting table (a block of the tag {@code civmod:stations/enchanter})
     * @return whether this provider answers for the table at the position
     */
    boolean declares(ServerLevel level, BlockPos table);
}
