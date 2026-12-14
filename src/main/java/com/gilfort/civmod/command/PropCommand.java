package com.gilfort.civmod.command;

import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.block.JobProps;
import com.gilfort.civmod.registry.ModJobs;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * {@code /civmod prop set <id>} and {@code /civmod prop clear}: a developer command that sets or clears the prop of the
 * JobBlock the player looks at (vault {@code Systems/Look.md}). It takes any text as an id, because the model file of a prop
 * exists on the client only; the ids of the registered Jobs are suggested.
 */
final class PropCommand {

    private static final String ID = "id";
    private static final SimpleCommandExceptionType NO_JOB_BLOCK = new SimpleCommandExceptionType(
            Component.translatable("civmod.command.prop.no_job_block"));
    private static final DynamicCommandExceptionType BAD_ID = new DynamicCommandExceptionType(
            text -> Component.translatable("civmod.command.prop.bad_id", text));

    private PropCommand() {
    }

    /**
     * @return the {@code prop} branch of the command tree
     */
    static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("prop")
                .then(Commands.literal("set").then(Commands.argument(ID, StringArgumentType.greedyString())
                        .suggests((context, builder) -> SharedSuggestionProvider.suggestResource(ModJobs.REGISTRY.keySet(), builder))
                        .executes(context -> set(context, StringArgumentType.getString(context, ID)))))
                .then(Commands.literal("clear").executes(PropCommand::clear));
    }

    private static int set(CommandContext<CommandSourceStack> context, String text) throws CommandSyntaxException {
        Identifier prop = JobProps.parse(text).orElseThrow(() -> BAD_ID.create(text));
        lookedAt(context.getSource().getPlayerOrException()).setProp(prop);
        context.getSource().sendSuccess(() -> Component.translatable("civmod.command.prop.set", prop.toString()), true);
        return 1;
    }

    private static int clear(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        lookedAt(context.getSource().getPlayerOrException()).setProp(null);
        context.getSource().sendSuccess(() -> Component.translatable("civmod.command.prop.cleared"), true);
        return 1;
    }

    private static JobBlockEntity lookedAt(ServerPlayer player) throws CommandSyntaxException {
        HitResult hit = player.pick(player.blockInteractionRange(), 1.0F, false);
        if (hit instanceof BlockHitResult blockHit && hit.getType() == HitResult.Type.BLOCK) {
            BlockEntity found = player.level().getBlockEntity(blockHit.getBlockPos());
            if (found instanceof JobBlockEntity jobBlock) {
                return jobBlock;
            }
        }
        throw NO_JOB_BLOCK.create();
    }
}
