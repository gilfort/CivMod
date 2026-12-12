package com.gilfort.civmod.ownership;

import java.util.Optional;

import com.gilfort.civmod.settlement.Settlement;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;

/**
 * What a window knows about its viewer's right to change what it shows (spec #490; vault {@code Systems/Settlement.md}): a
 * stranger gets a <b>read-only</b> window that names the founder, a member (or anyone, for a settlement without a founder) a
 * window with every function. The server builds it when the window opens and sends it with the window's other opening data;
 * the client draws the greyed look from it ({@code CivContainerScreen}) and the menu refuses the matching clicks
 * ({@code CivMenu}). The client's copy is for the look only: the server decides again on every action
 * ({@link Ownership#mayManageOrTell}).
 *
 * @param managedBy the founder's name when the viewer is a stranger, empty when the viewer may change the window
 */
public record WindowAccess(Optional<String> managedBy) {

    /** The window of a viewer who may change everything. */
    public static final WindowAccess FULL = new WindowAccess(Optional.empty());

    /** Network codec. */
    public static final StreamCodec<RegistryFriendlyByteBuf, WindowAccess> STREAM_CODEC = ByteBufCodecs.optional(ByteBufCodecs.STRING_UTF8)
            .map(WindowAccess::new, WindowAccess::managedBy).cast();

    /**
     * Server: the access of a viewer to the windows of a settlement.
     *
     * @param level      the dimension of the settlement
     * @param settlement the settlement
     * @param viewer     the player who has the window open
     * @return {@link #FULL} for a member, else read only with the founder's name
     */
    public static WindowAccess of(ServerLevel level, Settlement settlement, Player viewer) {
        if (Ownership.mayManage(level, settlement, viewer)) {
            return FULL;
        }
        return new WindowAccess(Optional.of(Ownership.founderName(level, settlement).orElse("?")));
    }

    /**
     * Server: the access of a viewer to the windows of something that may belong to no settlement.
     *
     * @param level      the dimension
     * @param settlement the settlement the window's subject belongs to, empty for a subject that belongs to none
     * @param viewer     the player who has the window open
     * @return {@link #FULL} without a settlement (it is open to everyone), else as {@link #of(ServerLevel, Settlement, Player)}
     */
    public static WindowAccess of(ServerLevel level, Optional<Settlement> settlement, Player viewer) {
        return settlement.map(found -> of(level, found, viewer)).orElse(FULL);
    }

    /**
     * @return whether the viewer may only look
     */
    public boolean readOnly() {
        return managedBy.isPresent();
    }

    /**
     * @return the line at the top of a read-only window ("Managed by Steve"), empty for a window with every function
     */
    public Optional<Component> header() {
        return managedBy.map(name -> Component.translatable("civmod.ownership.managed_by", name));
    }
}
