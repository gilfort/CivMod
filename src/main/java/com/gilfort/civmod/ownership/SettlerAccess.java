package com.gilfort.civmod.ownership;

import java.util.Optional;
import java.util.UUID;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

/**
 * The ownership rule for a settler (spec #490, ticket #496): the settler window, its menu buttons and slots, the storage tab, hiring,
 * dressing, a Delivery Slip handed over and the Scroll of Assignment ask here, so each does not look up the settlement itself. A
 * settler belongs to the settlement it lives in, a visitor to the settlement of its inn. A homeless settler belongs to none and
 * is open to everyone, like a settlement without a founder. Helping (feeding, healing, talking, reviving) asks nothing. Runs when a
 * player acts, never per tick.
 */
public final class SettlerAccess {

    private SettlerAccess() {
    }

    /**
     * @param level   the dimension
     * @param settler the settler
     * @return the settlement the settler belongs to or its visitor's inn belongs to, empty for a homeless settler
     */
    public static Optional<Settlement> settlementOf(ServerLevel level, Settler settler) {
        return SettlementData.get(level).settlement(settler.socialSettlementId());
    }

    /**
     * @param level   the dimension
     * @param settler the settler
     * @param viewer  the player who has its window open
     * @return the access of the player to the settler's windows
     */
    public static WindowAccess of(ServerLevel level, Settler settler, Player viewer) {
        return WindowAccess.of(level, settlementOf(level, settler), viewer);
    }

    /**
     * Tells a stranger that the settler's settlement is managed by its founder; nothing for a homeless settler.
     *
     * @param level   the dimension
     * @param settler the settler
     * @param player  the player whose change was refused
     */
    public static void tellRefused(ServerLevel level, Settler settler, ServerPlayer player) {
        settlementOf(level, settler).ifPresent(settlement -> Ownership.tellRefused(level, settlement, player));
    }

    /**
     * Asks whether a player may change the settler (its jobs, slots, clothes, stay, hire, storage, assignment) and tells a stranger
     * why not.
     *
     * @param level   the dimension
     * @param settler the settler
     * @param player  the player who acts
     * @return whether the player may; when not, a player of a connection has been told with an action bar message
     */
    public static boolean mayChangeOrTell(ServerLevel level, Settler settler, Player player) {
        return settlementOf(level, settler).map(settlement -> Ownership.mayManageOrTell(level, settlement, player)).orElse(true);
    }

    /**
     * Like {@link #mayChangeOrTell(ServerLevel, Settler, Player)} for a settler that is known by its id only (a bound Scroll of
     * Assignment) and may be far away. A loaded settler is asked as usual; for an unloaded one the settlement that lists it as a
     * member decides.
     *
     * @param level     the dimension
     * @param settlerId the settler's id
     * @param player    the player who acts
     * @return whether the player may; when not, a player of a connection has been told with an action bar message
     */
    public static boolean mayChangeOrTell(ServerLevel level, UUID settlerId, Player player) {
        if (level.getEntity(settlerId) instanceof Settler settler) {
            return mayChangeOrTell(level, settler, player);
        }
        return SettlementData.get(level).settlements().stream().filter(settlement -> settlement.members().contains(settlerId)).findFirst()
                .map(settlement -> Ownership.mayManageOrTell(level, settlement, player)).orElse(true);
    }
}
