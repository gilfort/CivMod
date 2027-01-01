package com.gilfort.civmod.command;

import java.util.Collection;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.menu.DebugMenu;
import com.gilfort.civmod.ownership.Ownership;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementOutline;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.SimpleMenuProvider;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * The {@code /civmod} command tree.
 * <p>
 * The {@code debug} branch is only registered in development environments.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class CivModCommand {

    /** Root literal of the command tree. */
    public static final String ROOT = "civmod";

    private static final SimpleCommandExceptionType NO_SETTLEMENT_HERE = new SimpleCommandExceptionType(
            Component.translatable("civmod.command.founder.outside"));
    private static final SimpleCommandExceptionType TOO_MANY_PLAYERS = new SimpleCommandExceptionType(
            Component.translatable("civmod.command.founder.one_player"));

    private CivModCommand() {
    }

    /**
     * Registers the command tree.
     *
     * @param event the command registration event
     */
    @SubscribeEvent
    static void onRegisterCommands(RegisterCommandsEvent event) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal(ROOT)
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS));
        if (isDebugEnabled()) {
            root.then(Commands.literal("debug")
                    .then(Commands.literal("gui")
                            .executes(context -> {
                                openDebugMenu(context.getSource().getPlayerOrException());
                                return 1;
                            }))
                    .then(Commands.literal("benchmark")
                            .executes(context -> {
                                int spawned = com.gilfort.civmod.debug.Benchmark.build(context.getSource().getPlayerOrException());
                                context.getSource().sendSuccess(() -> Component.translatable("civmod.command.benchmark.built", spawned), false);
                                return spawned;
                            })
                            .then(Commands.literal("report").executes(context -> {
                                com.gilfort.civmod.debug.CivProfiler.report().forEach(line ->
                                        context.getSource().sendSuccess(() -> Component.literal(line), false));
                                return 1;
                            })))
                    .then(Commands.literal("settlement")
                            .then(Commands.literal("list").executes(context -> listSettlements(context.getSource())))
                            .then(Commands.literal("outline").executes(context -> {
                                boolean enabled = SettlementOutline.toggleAlwaysShow(context.getSource().getPlayerOrException());
                                context.getSource().sendSuccess(() -> Component.translatable(
                                        enabled ? "civmod.command.outline.on" : "civmod.command.outline.off"), false);
                                return 1;
                            }))));
        }
        root.then(PropCommand.node());
        root.then(WeightsCommand.node());
        root.then(Commands.literal("settlement")
                .then(Commands.literal("founder")
                        .then(Commands.argument("player", GameProfileArgument.gameProfile())
                                .executes(context -> setFounder(context.getSource(), GameProfileArgument.getGameProfiles(context, "player"))))));
        event.getDispatcher().register(root);
    }

    /**
     * @return whether debug features are available (development environment only)
     */
    public static boolean isDebugEnabled() {
        return !FMLEnvironment.isProduction();
    }

    /**
     * Opens the debug GUI for a player.
     *
     * @param player the player
     */
    public static void openDebugMenu(ServerPlayer player) {
        player.openMenu(new SimpleMenuProvider((containerId, inventory, p) -> new DebugMenu(containerId, inventory),
                Component.translatable("civmod.gui.debug.title")));
    }

    /**
     * Makes a player the founder of the settlement whose zone the sender stands in: the settlement then follows that player's team
     * (vault {@code Systems/Settlement.md}, "Ownership follows existing teams"). The player may be offline.
     */
    private static int setFounder(CommandSourceStack source, Collection<NameAndId> players) throws CommandSyntaxException {
        if (players.size() != 1) {
            throw TOO_MANY_PLAYERS.create();
        }
        NameAndId founder = players.iterator().next();
        ServerLevel level = source.getLevel();
        Settlement settlement = SettlementManager.settlementZoneAt(SettlementData.get(level), BlockPos.containing(source.getPosition()))
                .orElseThrow(() -> NO_SETTLEMENT_HERE.create());
        Ownership.appoint(level, settlement, founder.id(), founder.name());
        source.sendSuccess(() -> Component.translatable("civmod.command.founder.set", founder.name(), settlement.displayName()), true);
        return 1;
    }

    private static int listSettlements(CommandSourceStack source) {
        SettlementData data = SettlementData.get(source.getLevel());
        if (data.settlements().isEmpty()) {
            source.sendSuccess(() -> Component.translatable("civmod.command.settlement.none"), false);
            return 0;
        }
        for (Settlement settlement : data.settlements()) {
            source.sendSuccess(() -> Component.translatable("civmod.command.settlement.entry", settlement.id(), settlement.displayName(),
                    settlement.blocks().size(), settlement.connectedCount()), false);
            for (SettlementBlock block : settlement.blocks()) {
                source.sendSuccess(() -> Component.translatable("civmod.command.settlement.block", block.pos().toShortString(),
                        block.jobType().displayName(), block.level(),
                        Component.translatable(block.connected() ? "civmod.command.settlement.connected" : "civmod.command.settlement.unconnected")),
                        false);
            }
        }
        return data.settlements().size();
    }
}
