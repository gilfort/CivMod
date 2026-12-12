package com.gilfort.civmod.menu;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.ownership.Ownership;
import com.gilfort.civmod.ownership.WindowAccess;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.registry.ModMenuTypes;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementColors;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementNaming;
import com.gilfort.civmod.settlement.SettlementRetry;
import com.gilfort.civmod.settlement.SettlementRoster;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * The window of a settlement's Administrator (vault {@code Jobs/Administrator.md}): the tabs Chronicle, Settlement and Roster, no
 * slots. It is opened at the settler that holds the Administrator job and closes when that settler loses the job or dies. A server
 * action of a tab goes through {@link #settlement}, which is empty once the window is no longer valid.
 * <p>
 * Every player may open it and read the three tabs. Renaming, recolouring and "Try again" are for the members of the settlement
 * (spec #490, ticket #495; {@link Ownership}): a stranger gets a read-only window that names the founder, and the server refuses
 * the three payloads from a stranger and tells them so.
 */
public class AdministratorMenu extends CivMenu {

    /** Chronicle tab: the Settlement Chronicle. */
    public static final int TAB_CHRONICLE = 0;
    /** Settlement tab. */
    public static final int TAB_SETTLEMENT = 1;
    /** Roster tab. */
    public static final int TAB_ROSTER = 2;
    private static final int TABS = 3;

    private final @Nullable Settler administrator;
    /** The JobBlock the settler window was opened from, as in {@link SettlerMenu}. */
    private final Optional<BlockPos> anchor;
    private final ChronicleTabData chronicle = new ChronicleTabData();
    private final SettlementTabData settlementTab = new SettlementTabData();
    private final RosterTabData roster = new RosterTabData();

    /**
     * Client constructor.
     *
     * @param containerId the container id
     * @param inventory   the player inventory
     * @param buffer      extra data written by the server: what the viewer may do ({@link WindowAccess})
     */
    public AdministratorMenu(int containerId, Inventory inventory, RegistryFriendlyByteBuf buffer) {
        this(containerId, (Settler) null, Optional.empty(), WindowAccess.STREAM_CODEC.decode(buffer));
    }

    private AdministratorMenu(int containerId, @Nullable Settler administrator, Optional<BlockPos> anchor, WindowAccess access) {
        super(ModMenuTypes.ADMINISTRATOR.get(), containerId, TABS);
        this.administrator = administrator;
        this.anchor = anchor;
        setAccess(access);
    }

    /**
     * @param jobs the jobs of a settler
     * @return whether it holds the Administrator job
     */
    public static boolean holdsJob(List<SettlerJob> jobs) {
        return jobs.stream().anyMatch(job -> job.jobType() == ModJobs.ADMINISTRATOR.get());
    }

    /**
     * Opens the window for a player, if the settler is an Administrator of a settlement. The caller checks that the player is in
     * reach.
     *
     * @param player        the player
     * @param administrator the settler
     * @param anchor        the JobBlock the settler window was opened from: the window then also stays open while the player
     *                      stays at that block; empty when opened at the settler
     * @return whether the window was opened
     */
    public static boolean open(ServerPlayer player, Settler administrator, Optional<BlockPos> anchor) {
        Optional<Settlement> settlement = officeOf(administrator);
        settlement.ifPresent(office -> {
            Component title = office.name().<Component>map(Component::literal)
                    .orElseGet(() -> Component.translatable("civmod.settlement.unnamed"));
            WindowAccess access = WindowAccess.of(player.level(), office, player);
            player.openMenu(new SimpleMenuProvider((id, inventory, p) -> new AdministratorMenu(id, administrator, anchor, access), title),
                    buffer -> WindowAccess.STREAM_CODEC.encode(buffer, access));
        });
        return settlement.isPresent();
    }

    /** The settlement the settler administers: its own, while it holds the job. */
    private static Optional<Settlement> officeOf(Settler settler) {
        return settler.level() instanceof ServerLevel level && holdsJob(settler.getJobs())
                ? SettlementData.get(level).settlement(settler.getSettlementId()) : Optional.empty();
    }

    /**
     * Server: the settlement this window shows and changes.
     *
     * @param player the player using the window
     * @return the settlement, empty once the window is no longer valid
     */
    Optional<Settlement> settlement(Player player) {
        return administrator != null && stillValid(player) ? officeOf(administrator) : Optional.empty();
    }

    /**
     * Server: finds the open Administrator window a payload names and sends the player what the action returns. Nothing is sent
     * when the player has another window open or the action returns empty.
     *
     * @param player      the player the payload came from
     * @param containerId the window's container id in the payload
     * @param action      reads the answer from the window
     * @param <T>         the answer's payload type
     */
    static <T extends CustomPacketPayload> void answer(ServerPlayer player, int containerId,
            Function<AdministratorMenu, Optional<T>> action) {
        if (player.containerMenu instanceof AdministratorMenu menu && menu.containerId == containerId) {
            action.apply(menu).ifPresent(answer -> PacketDistributor.sendToPlayer(player, answer));
        }
    }

    /**
     * @return what the Chronicle tab shows
     */
    public ChronicleTabData chronicle() {
        return chronicle;
    }

    /**
     * Server: a page of the Settlement Chronicle ({@link ChronicleTabData}).
     *
     * @param player the player using the window
     * @param before {@link ChronicleTabData#NEWEST}, or {@link ChronicleTabData.Page#older()} of the page before
     * @return the page, empty once the window is no longer valid
     */
    public Optional<ChronicleTabData.Page> chroniclePage(Player player, int before) {
        return settlement(player).map(office -> chronicle.page(containerId, office.chronicle(), before));
    }

    /**
     * @return what the Settlement tab shows
     */
    public SettlementTabData settlementTab() {
        return settlementTab;
    }

    /**
     * Server: the numbers, name and colour of the settlement ({@link SettlementTabData}).
     *
     * @param player the player using the window
     * @return the report, empty once the window is no longer valid
     */
    public Optional<SettlementTabData.Report> settlementReport(Player player) {
        return settlement(player).map(office -> report(player, office, SettlementTabData.NOT_ASKED));
    }

    /**
     * Server: renames the settlement. Only a member may (a stranger is told so); the old chronicle and diary lines keep the old name,
     * as they store their text.
     *
     * @param player the player using the window
     * @param typed  the name as typed; see {@link SettlementNaming#clean}
     * @return the report with the name the settlement now has (the old one if the typed name or the player was refused), empty once
     *         the window is no longer valid
     */
    public Optional<SettlementTabData.Report> rename(Player player, String typed) {
        return settlement(player).map(office -> {
            if (mayChange(player, office)) {
                SettlementNaming.clean(typed).ifPresent(name -> data(player).setName(office, name));
            }
            return report(player, office, SettlementTabData.NOT_ASKED);
        });
    }

    /**
     * Server: recolours the settlement. Only a member may (a stranger is told so).
     *
     * @param player the player using the window
     * @param color  the colour as RGB, one of {@link SettlementColors#selectable()}
     * @return the report with the colour the settlement now has (the old one if the colour or the player was refused), empty once the
     *         window is no longer valid
     */
    public Optional<SettlementTabData.Report> recolor(Player player, int color) {
        return settlement(player).map(office -> {
            if (mayChange(player, office) && SettlementColors.isSelectable(color)) {
                data(player).setColor(office, color);
            }
            return report(player, office, SettlementTabData.NOT_ASKED);
        });
    }

    /**
     * Server: every loaded settler of the settlement checks again what its jobs wait on. Only a member may (a stranger is told so).
     *
     * @param player the player using the window
     * @return the report with the number of settlers that waited ({@link SettlementTabData#NOT_ASKED} when the player was refused),
     *         empty once the window is no longer valid
     */
    public Optional<SettlementTabData.Report> tryAgainAll(Player player) {
        return settlement(player).map(office -> report(player, office,
                mayChange(player, office) ? SettlementRetry.all((ServerLevel) player.level(), office) : SettlementTabData.NOT_ASKED));
    }

    /** Server: asks whether the player may change the settlement and tells a stranger no. */
    private static boolean mayChange(Player player, Settlement office) {
        ServerLevel level = (ServerLevel) player.level();
        return player instanceof ServerPlayer serverPlayer ? Ownership.mayManageOrTell(level, office, serverPlayer)
                : Ownership.mayManage(level, office, player);
    }

    private static SettlementData data(Player player) {
        return SettlementData.get((ServerLevel) player.level());
    }

    private SettlementTabData.Report report(Player player, Settlement office, int retried) {
        return SettlementTabData.report(containerId, data(player), office, retried);
    }

    /**
     * @return what the Roster tab shows
     */
    public RosterTabData roster() {
        return roster;
    }

    /**
     * Server: the Roster of the settlement ({@link RosterTabData}).
     *
     * @param player the player using the window
     * @return the settlers and the Jobs, empty once the window is no longer valid
     */
    public Optional<RosterTabData.Report> rosterReport(Player player) {
        return settlement(player).map(office -> new RosterTabData.Report(containerId,
                SettlementRoster.settlers((ServerLevel) player.level(), office), SettlementRoster.jobs(office)));
    }

    @Override
    public boolean stillValid(Player player) {
        return administrator == null || SettlerMenu.inReach(player, administrator, anchor) && officeOf(administrator).isPresent();
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slotIndex) {
        return ItemStack.EMPTY;
    }
}
