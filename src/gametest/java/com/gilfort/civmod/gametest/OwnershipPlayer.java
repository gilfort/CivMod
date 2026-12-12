package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.mojang.authlib.GameProfile;

import io.netty.channel.ChannelFutureListener;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.level.GameType;

/**
 * A server player for the ownership tests: its own name and id (so scoreboard teams can tell players apart), a game mode, an
 * operator switch, and the action bar messages and chat lines it received. Its connection goes nowhere.
 */
final class OwnershipPlayer extends ServerPlayer {

    private final GameType gameType;
    private final boolean operator;
    private final List<Component> overlays = new ArrayList<>();
    private final List<Component> chat = new ArrayList<>();

    private OwnershipPlayer(GameTestHelper helper, GameProfile profile, GameType gameType, boolean operator) {
        super(helper.getLevel().getServer(), helper.getLevel(), profile, ClientInformation.createDefault());
        this.gameType = gameType;
        this.operator = operator;
        gameType.updatePlayerAbilities(getAbilities());
        // A connection that swallows every packet: a refused break tells the client to take its block back.
        connection = new ServerGamePacketListenerImpl(helper.getLevel().getServer(), new net.minecraft.network.Connection(PacketFlow.SERVERBOUND), this,
                CommonListenerCookie.createInitial(profile, false)) {
            @Override
            public void send(Packet<?> packet, @Nullable ChannelFutureListener listener) {
            }
        };
    }

    /**
     * @param helper the test
     * @param label  the start of the player's name, made unique by a random ending
     * @return a survival player without operator rights
     */
    static OwnershipPlayer of(GameTestHelper helper, String label) {
        return of(helper, label, GameType.SURVIVAL, false);
    }

    static OwnershipPlayer of(GameTestHelper helper, String label, GameType gameType, boolean operator) {
        UUID id = UUID.randomUUID();
        return new OwnershipPlayer(helper, new GameProfile(id, label + id.toString().substring(0, 4)), gameType, operator);
    }

    /** The action bar messages the player received, oldest first. */
    List<Component> overlays() {
        return overlays;
    }

    /** The chat lines (system messages that are no action bar message) the player received, oldest first. */
    List<Component> chat() {
        return chat;
    }

    @Override
    public GameType gameMode() {
        return gameType;
    }

    @Override
    public boolean isClientAuthoritative() {
        return false;
    }

    @Override
    public PermissionSet permissions() {
        return operator ? LevelBasedPermissionSet.GAMEMASTER : PermissionSet.NO_PERMISSIONS;
    }

    @Override
    public void sendSystemMessage(Component message, boolean overlay) {
        if (overlay) {
            overlays.add(message);
        } else {
            chat.add(message);
        }
    }
}
