package com.gilfort.civmod.command;

import com.gilfort.civmod.job.WeightSurvey;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

/**
 * {@code /civmod weights scan <radius>}: a developer command that rewrites the mine weight table of the current dimension
 * from the blocks in the chunks around the sender (vault {@code Jobs/Miner.md}, {@link WeightSurvey}).
 */
final class WeightsCommand {

    private static final String RADIUS = "radius";
    private static final int TICKS_PER_SECOND = 20;
    private static final SimpleCommandExceptionType BUSY = new SimpleCommandExceptionType(
            Component.translatable("civmod.command.weights.busy"));

    private WeightsCommand() {
    }

    /**
     * @return the {@code weights} branch of the command tree
     */
    static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("weights")
                .then(Commands.literal("scan")
                        .then(Commands.argument(RADIUS, IntegerArgumentType.integer(0, WeightSurvey.MAX_RADIUS_CHUNKS))
                                .executes(context -> scan(context.getSource(), IntegerArgumentType.getInteger(context, RADIUS)))));
    }

    private static int scan(CommandSourceStack source, int radius) throws CommandSyntaxException {
        int chunks = WeightSurvey.start(source, radius);
        if (chunks == 0) {
            throw BUSY.create();
        }
        source.sendSuccess(() -> Component.translatable("civmod.command.weights.started", chunks,
                Math.ceilDiv(chunks, TICKS_PER_SECOND)), true);
        return chunks;
    }
}
