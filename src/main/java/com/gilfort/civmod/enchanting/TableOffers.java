package com.gilfort.civmod.enchanting;

import java.util.List;
import java.util.Optional;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Where the Enchanter asks for the offers of its enchanting table: the {@link OfferProvider} in force ({@link VanillaOffers}
 * until a test replaces it). The Enchanter takes the topmost offer the table makes (vault {@code Jobs/Enchanter.md}).
 */
public final class TableOffers {

    private static OfferProvider provider = new VanillaOffers();

    private TableOffers() {
    }

    /**
     * Replaces the provider until {@link #useVanilla} (GameTests fix the offers this way).
     *
     * @param replacement the provider to ask
     */
    public static void use(OfferProvider replacement) {
        provider = replacement;
    }

    /** Puts the base mod's calculation back. */
    public static void useVanilla() {
        provider = new VanillaOffers();
    }

    /**
     * @param level the level
     * @param table the position of the enchanting table
     * @param seed  the seed to roll the table's offers with
     * @return the topmost offer that enchants something; empty if the table offers nothing
     */
    public static Optional<TableOffer> topmost(ServerLevel level, BlockPos table, long seed) {
        List<TableOffer> offers = provider.offers(level, table, seed);
        for (int slot = offers.size() - 1; slot >= 0; slot--) {
            if (offers.get(slot).usable()) {
                return Optional.of(offers.get(slot));
            }
        }
        return Optional.empty();
    }
}
