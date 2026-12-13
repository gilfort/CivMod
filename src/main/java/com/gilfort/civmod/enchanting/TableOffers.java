package com.gilfort.civmod.enchanting;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.slf4j.Logger;

import com.gilfort.civmod.api.OfferProvider;
import com.gilfort.civmod.api.TableOffer;
import com.gilfort.civmod.api.TableOfferProvider;
import com.mojang.logging.LogUtils;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Where the Enchanter asks for the offers of its enchanting table (vault {@code Jobs/Enchanter.md}). A table gets its offers from
 * the first registered add-on provider that declares it ({@link TableOfferProvider}); every other table from the default, the
 * {@link OfferProvider} in force ({@link VanillaOffers} until a test replaces it). The Enchanter takes the topmost offer the
 * table makes.
 */
public final class TableOffers {

    private static final Logger LOGGER = LogUtils.getLogger();

    private static final CopyOnWriteArrayList<TableOfferProvider> ADDONS = new CopyOnWriteArrayList<>();
    private static OfferProvider provider = new VanillaOffers();

    private TableOffers() {
    }

    /**
     * Replaces the default provider until {@link #useVanilla} (GameTests fix the offers this way).
     *
     * @param replacement the provider to ask for tables no add-on declares
     */
    public static void use(OfferProvider replacement) {
        provider = replacement;
    }

    /** Puts the base mod's calculation back as the default. */
    public static void useVanilla() {
        provider = new VanillaOffers();
    }

    /**
     * Adds an add-on's provider after those registered before; one that is registered already stays where it is.
     *
     * @param addon the provider of the add-on's tables
     */
    public static void register(TableOfferProvider addon) {
        ADDONS.addIfAbsent(addon);
    }

    /**
     * @param addon a provider registered with {@link #register}; one that is not registered is ignored
     */
    public static void unregister(TableOfferProvider addon) {
        ADDONS.remove(addon);
    }

    /**
     * @param level the level
     * @param table the position of the enchanting table
     * @param seed  the seed to roll the table's offers with
     * @return the topmost offer that enchants something; empty if the table offers nothing
     */
    public static Optional<TableOffer> topmost(ServerLevel level, BlockPos table, long seed) {
        List<TableOffer> offers = offers(level, table, seed);
        for (int slot = offers.size() - 1; slot >= 0; slot--) {
            if (offers.get(slot).usable()) {
                return Optional.of(offers.get(slot));
            }
        }
        return Optional.empty();
    }

    /** The offers of the first add-on that declares the table and answers, else those of the default. */
    private static List<TableOffer> offers(ServerLevel level, BlockPos table, long seed) {
        for (TableOfferProvider addon : ADDONS) {
            try {
                if (addon.declares(level, table)) {
                    return addon.offers(level, table, seed);
                }
            } catch (RuntimeException failure) {
                LOGGER.warn("The offer provider {} failed for the enchanting table at {}; the next provider answers", addon.getClass().getName(), table, failure);
            }
        }
        return provider.offers(level, table, seed);
    }
}
