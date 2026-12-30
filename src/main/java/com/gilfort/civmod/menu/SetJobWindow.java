package com.gilfort.civmod.menu;

import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.settlement.TimeWindow;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

/**
 * Client → server: the hours chosen for a job in the Jobs tab of the settler window.
 *
 * @param containerId the settler window's container id
 * @param index       the index of the job in the priority list
 * @param window      the hours, empty for none; checked on the server ({@link SettlerMenu#setJobWindow})
 */
public record SetJobWindow(int containerId, int index, Optional<TimeWindow> window) implements CustomPacketPayload {

    /** Payload type. */
    public static final Type<SetJobWindow> TYPE = new Type<>(CivMod.id("settler_set_job_window"));

    /** Network codec. */
    public static final StreamCodec<RegistryFriendlyByteBuf, SetJobWindow> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, SetJobWindow::containerId,
            ByteBufCodecs.VAR_INT, SetJobWindow::index,
            ByteBufCodecs.optional(TimeWindow.STREAM_CODEC), SetJobWindow::window,
            SetJobWindow::new);

    @Override
    public Type<SetJobWindow> type() {
        return TYPE;
    }

    /**
     * Applies the choice to the player's open settler window.
     *
     * @param player the player
     */
    public void handle(ServerPlayer player) {
        if (player.containerMenu instanceof SettlerMenu menu && menu.containerId == containerId) {
            menu.setJobWindow(player, index, window);
        }
    }
}
