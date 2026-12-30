package com.gilfort.civmod.menu;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

import com.gilfort.civmod.job.JobNeeds;
import com.gilfort.civmod.settlement.StationTypes;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The "Station Types" tab of a Producing JobBlock or the Mission Board (vault {@code Systems/JobBlock.md}): its 5 slots for unlock items,
 * with the player inventory to pick them from ({@link StationTypesTabData}, synced while the window is open). Shown when
 * the Base Job has Specializations; a menu button per slot puts the carried item into it.
 */
public final class StationTypesTab extends JobBlockTab {

    private final TabData<StationTypesTabData> data = new TabData<>(StationTypesTabData.EMPTY, (menu, level, pos) -> read(level, pos),
            this::payload);
    /** What the Jobs need, read with the first sync and kept while the window is open ({@link JobNeeds}). */
    private Optional<List<JobNeeds>> needs = Optional.empty();
    /** Whether the needs went to the client already: the first sync carries them, the later ones do not. */
    private boolean needsSent;
    private final boolean specializations;
    /** Whether the tab is only there for its data: never shown, takes nothing and changes nothing. */
    private boolean hiddenData;

    /**
     * @param specializations whether the Base Job has Specializations the tab unlocks (else the tab is hidden)
     */
    StationTypesTab(boolean specializations) {
        this.specializations = specializations;
    }

    /**
     * Keeps the tab for its synced data only, in a window that must not reach the JobBlock's unlock slots: it is hidden, has
     * no buttons and takes no item.
     */
    void asHiddenData() {
        hiddenData = true;
    }

    private StationTypesTabData read(ServerLevel level, BlockPos pos) {
        if (needs.isEmpty()) {
            needs = Optional.of(JobNeeds.of(level, pos));
        }
        return StationTypesTabData.of(level, pos, needs.get());
    }

    /** The sync payload: the needs travel with the first one only, so the client keeps them without a second read. */
    private CustomPacketPayload payload(int containerId, StationTypesTabData tab) {
        StationTypesTabData sent = needsSent ? tab.withoutNeeds() : tab;
        needsSent = true;
        return new StationTypesTabData.Sync(containerId, sent);
    }

    @Override
    public Component label() {
        return Component.translatable("civmod.gui.station_types.tab");
    }

    @Override
    public ItemStack icon() {
        return new ItemStack(Items.SMITHING_TABLE);
    }

    @Override
    public Group group() {
        // Hidden data sits behind the Patterns tabs, so the window's first tab is the Base Job's.
        return hiddenData ? Group.PATTERNS : Group.STATION_TYPES;
    }

    @Override
    public boolean shown() {
        return specializations && !hiddenData;
    }

    @Override
    boolean tall() {
        return true;
    }

    @Override
    boolean showsInventory() {
        return true;
    }

    @Override
    public Optional<TabData<?>> synced() {
        return Optional.of(data);
    }

    /** Always: the tab bar decides from this data which Patterns tabs it shows. */
    @Override
    boolean isPolled(JobBlockTab active) {
        return true;
    }

    /**
     * @return the Station Types as last synced
     */
    public TabData<StationTypesTabData> data() {
        return data;
    }

    @Override
    int buttons() {
        return hiddenData ? 0 : StationTypes.SLOTS;
    }

    /**
     * @param slot a Station Types slot
     * @return the menu button id that puts the carried item into it
     */
    public int slotButtonId(int slot) {
        return buttonId(slot);
    }

    /**
     * @return the unlock items that are not in a slot yet, while an open slot is free to take one
     */
    @Override
    public Optional<Predicate<ItemStack>> accepts() {
        return Optional.of(stack -> {
            StationTypesTabData tab = data.get();
            return !tab.jobsOf(stack.getItem()).isEmpty() && !tab.slots().contains(stack.getItem()) && tab.firstFreeSlot().isPresent();
        });
    }

    /**
     * Puts one of the clicked items into the first open, empty slot ({@link StationTypes#put}); the stack of the
     * inventory slot shrinks by one if the item unlocks something new. Without a free slot nothing happens.
     */
    @Override
    void quickMove(ItemStack stack) {
        JobBlockMenu menu = menu();
        Optional<JobBlockMenu.Site> site = menu.validSite();
        if (hiddenData || site.isEmpty()) {
            return;
        }
        StationTypesTabData tab = StationTypesTabData.of(site.get().level(), site.get().pos(), List.of());
        tab.firstFreeSlot().ifPresent(slot -> {
            StationTypes.PutResult result = StationTypes.put(site.get().level(), site.get().pos(), slot, stack);
            if (result == StationTypes.PutResult.UNLOCKED) {
                menu.resend();
            }
        });
    }

    /**
     * Puts one of the carried items into a Station Types slot ({@link StationTypes#put}) and sends the tabs at once.
     */
    @Override
    boolean clickButton(Player player, int slot) {
        JobBlockMenu menu = menu();
        Optional<JobBlockMenu.Site> site = menu.site();
        if (site.isEmpty()) {
            // Client: the server decides; the carried stack follows from it.
            return true;
        }
        if (!menu.stillValid(menu.player())) {
            return false;
        }
        StationTypes.PutResult result = StationTypes.put(site.get().level(), site.get().pos(), slot, menu.getCarried());
        if (result != StationTypes.PutResult.UNLOCKED && result != StationTypes.PutResult.REPLACED) {
            return false;
        }
        menu.resend();
        return true;
    }
}
