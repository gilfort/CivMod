package com.gilfort.civmod.menu;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Every client → server payload of a JobBlock window, and what the server does with it: the payload names the window by its
 * container id, and the handler applies the change to the tab of the window the player has open. The list is here in one
 * place so a new payload cannot be added without a look at who may send it ({@link JobBlockMenu#open}).
 */
public final class JobBlockPayloads {

    private JobBlockPayloads() {
    }

    /**
     * Registers the handlers of every JobBlock window payload.
     *
     * @param registrar the registrar of the mod's payloads
     */
    public static void register(PayloadRegistrar registrar) {
        registrar.playToServer(ClerkTabData.Edit.TYPE, ClerkTabData.Edit.STREAM_CODEC, (payload, context) -> editRule(payload, context.player()));
        registrar.playToServer(ClerkTabData.Order.TYPE, ClerkTabData.Order.STREAM_CODEC, (payload, context) -> order(payload, context.player()));
        registrar.playToServer(ClerkTabData.Withdraw.TYPE, ClerkTabData.Withdraw.STREAM_CODEC, (payload, context) -> withdraw(payload, context.player()));
        registrar.playToServer(PatternsTabData.Edit.TYPE, PatternsTabData.Edit.STREAM_CODEC, (payload, context) -> editPattern(payload, context.player()));
        registrar.playToServer(FuelTabData.Edit.TYPE, FuelTabData.Edit.STREAM_CODEC, (payload, context) -> editFuel(payload, context.player()));
        registrar.playToServer(FoundTabData.Toggle.TYPE, FoundTabData.Toggle.STREAM_CODEC, (payload, context) -> toggleExcluded(payload, context.player()));
        registrar.playToServer(WorkersTab.Worker.TYPE, WorkersTab.Worker.STREAM_CODEC, (payload, context) -> worker(payload, context.player()));
        registrar.playToServer(WorkersTab.WorkerAuto.TYPE, WorkersTab.WorkerAuto.STREAM_CODEC, (payload, context) -> workerAuto(payload, context.player()));
        registrar.playToServer(WorkersTabData.Auto.TYPE, WorkersTabData.Auto.STREAM_CODEC, (payload, context) -> autoAssignment(payload, context.player()));
        registrar.playToServer(MissionsTabData.Mark.TYPE, MissionsTabData.Mark.STREAM_CODEC, (payload, context) -> markMission(payload, context.player()));
        registrar.playToServer(MissionsTabData.AutoMission.TYPE, MissionsTabData.AutoMission.STREAM_CODEC,
                (payload, context) -> autoMission(payload, context.player()));
        registrar.playToServer(MissionsTabData.Assign.TYPE, MissionsTabData.Assign.STREAM_CODEC, (payload, context) -> assignMission(payload, context.player()));
    }

    /**
     * Changes a stock rule of the Clerk's Stock tab.
     *
     * @param payload the payload
     * @param player  the sender
     */
    public static void editRule(ClerkTabData.Edit payload, Player player) {
        JobBlockMenu.open(player, payload.containerId()).flatMap(menu -> menu.tab(StockTab.class)).ifPresent(tab -> tab.editRule(payload.slot(), payload.rule()));
    }

    /**
     * Places a one-time order at the Clerk.
     *
     * @param payload the payload
     * @param player  the sender
     */
    public static void order(ClerkTabData.Order payload, Player player) {
        JobBlockMenu.open(player, payload.containerId()).flatMap(menu -> menu.tab(StockTab.class)).ifPresent(tab -> tab.order(payload.item(), payload.amount(), payload.mark()));
    }

    /**
     * Withdraws an open order of the Clerk.
     *
     * @param payload the payload
     * @param player  the sender
     */
    public static void withdraw(ClerkTabData.Withdraw payload, Player player) {
        JobBlockMenu.open(player, payload.containerId()).flatMap(menu -> menu.tab(StockTab.class)).ifPresent(tab -> tab.withdrawOrder(payload.request()));
    }

    /**
     * Changes a pattern of a Patterns tab.
     *
     * @param payload the payload
     * @param player  the sender
     */
    public static void editPattern(PatternsTabData.Edit payload, Player player) {
        JobBlockMenu.open(player, payload.containerId()).flatMap(menu -> PatternsTab.of(menu, payload.job())).ifPresent(tab -> tab.edit(payload));
    }

    /**
     * Changes the fuel list of the Fuel tab.
     *
     * @param payload the payload
     * @param player  the sender
     */
    public static void editFuel(FuelTabData.Edit payload, Player player) {
        JobBlockMenu.open(player, payload.containerId()).flatMap(menu -> menu.tab(FuelTab.class)).ifPresent(tab -> tab.edit(payload.op(), payload.slot(), payload.item()));
    }

    /**
     * Excludes or includes a resource on the Found tab.
     *
     * @param payload the payload
     * @param player  the sender
     */
    public static void toggleExcluded(FoundTabData.Toggle payload, Player player) {
        JobBlockMenu.open(player, payload.containerId()).flatMap(menu -> menu.tab(FoundTab.class)).ifPresent(tab -> tab.toggleExcluded(payload.job(), payload.resource()));
    }

    /**
     * A click on a settler row of the Workers tab.
     *
     * @param payload the payload
     * @param player  the sender
     */
    public static void worker(WorkersTab.Worker payload, Player player) {
        if (player instanceof ServerPlayer serverPlayer) {
            payload.handle(serverPlayer);
        }
    }

    /**
     * Switches the "Auto" of a Deliveryman row of the Workers tab.
     *
     * @param payload the payload
     * @param player  the sender
     */
    public static void workerAuto(WorkersTab.WorkerAuto payload, Player player) {
        JobBlockMenu.open(player, payload.containerId()).flatMap(menu -> menu.tab(WorkersTab.class)).ifPresent(tab -> tab.setWorkerAuto(payload.settler(), payload.on()));
    }

    /**
     * Switches the automatic assignment of a Job line of the Workers tab.
     *
     * @param payload the payload
     * @param player  the sender
     */
    public static void autoAssignment(WorkersTabData.Auto payload, Player player) {
        JobBlockMenu.open(player, payload.containerId()).flatMap(menu -> menu.tab(WorkersTab.class)).ifPresent(tab -> tab.setAuto(payload.job(), payload.on()));
    }

    /**
     * Marks or unmarks a mission of the Mission Board.
     *
     * @param payload the payload
     * @param player  the sender
     */
    public static void markMission(MissionsTabData.Mark payload, Player player) {
        JobBlockMenu.open(player, payload.containerId()).flatMap(menu -> menu.tab(MissionsTab.class))
                .ifPresent(tab -> tab.mark(payload.index(), payload.mission(), payload.marked()));
    }

    /**
     * Switches the automatic start of a mission.
     *
     * @param payload the payload
     * @param player  the sender
     */
    public static void autoMission(MissionsTabData.AutoMission payload, Player player) {
        JobBlockMenu.open(player, payload.containerId()).flatMap(menu -> menu.tab(MissionsTab.class)).ifPresent(tab -> tab.setAuto(payload.mission(), payload.enabled()));
    }

    /**
     * Assigns a settler to a mission.
     *
     * @param payload the payload
     * @param player  the sender
     */
    public static void assignMission(MissionsTabData.Assign payload, Player player) {
        JobBlockMenu.open(player, payload.containerId()).flatMap(menu -> menu.tab(MissionsTab.class))
                .ifPresent(tab -> tab.assign(payload.index(), payload.mission(), payload.settler()));
    }
}
