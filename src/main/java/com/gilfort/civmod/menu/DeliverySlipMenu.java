package com.gilfort.civmod.menu;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.logistics.DeliverySlip;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.registry.ModMenuTypes;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * The window of a Delivery Slip (vault {@code Jobs/Deliveryman.md}): the filter as ghost slots (an item is copied, not
 * taken), the filter mode, the delivery variant and the two optional limits "fill target up to" and "keep at the
 * source". The slip stays in the player's hand and is changed there; this menu only edits its
 * {@link ModDataComponents#DELIVERY_SLIP data component}. The numbers reach the client as menu data.
 */
public final class DeliverySlipMenu extends CivMenu {

    /** Button id: switch between whitelist and blacklist. */
    public static final int BUTTON_MODE = 0;
    /** Button id: next delivery variant. */
    public static final int BUTTON_VARIANT = 1;
    /** Steps of the limit buttons, left to right. */
    public static final int[] LIMIT_STEPS = {-64, -8, -1, 1, 8, 64};
    /** First button id of "fill target up to" (one per step). */
    public static final int BUTTON_FILL = 2;
    /** First button id of "keep at the source" (one per step). */
    public static final int BUTTON_KEEP = BUTTON_FILL + LIMIT_STEPS.length;

    private static final int DATA_MODE = 0;
    private static final int DATA_VARIANT = 1;
    private static final int DATA_FILL = 2;
    private static final int DATA_KEEP = 3;
    private static final int DATA_COUNT = 4;
    private final Player player;
    private final InteractionHand hand;
    private final Container filter = new SimpleContainer(DeliverySlip.FILTER_SLOTS);
    private final ContainerData numbers = new SimpleContainerData(DATA_COUNT);

    /**
     * Client constructor.
     *
     * @param containerId the container id
     * @param inventory   the player inventory
     * @param buffer      extra data written by the server: the hand holding the slip (main hand: true)
     */
    public DeliverySlipMenu(int containerId, Inventory inventory, RegistryFriendlyByteBuf buffer) {
        this(containerId, inventory, buffer.readBoolean() ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND);
    }

    /**
     * Server constructor.
     *
     * @param containerId the container id
     * @param inventory   the player inventory
     * @param hand        the hand holding the slip (main hand: true)
     */
    public DeliverySlipMenu(int containerId, Inventory inventory, InteractionHand hand) {
        super(ModMenuTypes.DELIVERY_SLIP.get(), containerId, 1);
        this.player = inventory.player;
        this.hand = hand;
        for (int slot = 0; slot < DeliverySlip.FILTER_SLOTS; slot++) {
            addTabSlot(filter, slot, DeliverySlipLayout.FILTER_X + slot * DeliverySlipLayout.SLOT_SIZE, DeliverySlipLayout.FILTER_Y, ALL_TABS);
        }
        addPlayerInventory(inventory, 8, DeliverySlipLayout.INVENTORY_Y, ALL_TABS);
        addDataSlots(numbers);
        readSlip();
    }

    /**
     * @return the slip in the player's hand, empty once the player holds something else
     */
    public Optional<DeliverySlip> slip() {
        return Optional.ofNullable(player.getItemInHand(hand).get(ModDataComponents.DELIVERY_SLIP.get()));
    }

    /**
     * @return whether the filter is a blacklist
     */
    public boolean blacklist() {
        return numbers.get(DATA_MODE) == 1;
    }

    /**
     * @return the delivery variant
     */
    public DeliverySlip.Variant variant() {
        return DeliverySlip.Variant.values()[Math.clamp(numbers.get(DATA_VARIANT), 0, DeliverySlip.Variant.values().length - 1)];
    }

    /**
     * @return the "fill target up to" limit, 0: none
     */
    public int fillTo() {
        return numbers.get(DATA_FILL);
    }

    /**
     * @return how many of an item stay at the source, 0: none
     */
    public int keep() {
        return numbers.get(DATA_KEEP);
    }

    /** Shows the slip's data: the filter in the ghost slots and the numbers. */
    private void readSlip() {
        DeliverySlip slip = slip().orElse(DeliverySlip.blank());
        for (int slot = 0; slot < DeliverySlip.FILTER_SLOTS; slot++) {
            filter.setItem(slot, slot < slip.filter().size() ? slip.filter().get(slot).toStack() : ItemStack.EMPTY);
        }
        numbers.set(DATA_MODE, slip.blacklist() ? 1 : 0);
        numbers.set(DATA_VARIANT, slip.variant().ordinal());
        numbers.set(DATA_FILL, slip.fillTo());
        numbers.set(DATA_KEEP, slip.keep());
    }

    private void edit(UnaryOperator<DeliverySlip> change) {
        ItemStack held = player.getItemInHand(hand);
        DeliverySlip slip = held.get(ModDataComponents.DELIVERY_SLIP.get());
        if (slip != null) {
            held.set(ModDataComponents.DELIVERY_SLIP.get(), change.apply(slip));
        }
    }

    @Override
    public boolean clickMenuButton(Player clicker, int buttonId) {
        if (buttonId == BUTTON_MODE) {
            edit(DeliverySlip::withBlacklistToggled);
        } else if (buttonId == BUTTON_VARIANT) {
            edit(slip -> slip.withVariant(slip.variant().next()));
        } else if (buttonId >= BUTTON_FILL && buttonId < BUTTON_KEEP) {
            int step = LIMIT_STEPS[buttonId - BUTTON_FILL];
            edit(slip -> slip.withFillTo(slip.fillTo() + step));
        } else if (buttonId >= BUTTON_KEEP && buttonId < BUTTON_KEEP + LIMIT_STEPS.length) {
            int step = LIMIT_STEPS[buttonId - BUTTON_KEEP];
            edit(slip -> slip.withKeep(slip.keep() + step));
        } else {
            return super.clickMenuButton(clicker, buttonId);
        }
        readSlip();
        return true;
    }

    /** A click on a filter slot copies the carried item into it (one of it, the stack is not taken) or empties it. */
    @Override
    public void clicked(int slotId, int button, ContainerInput containerInput, Player clicker) {
        if (slotId < 0 || slotId >= DeliverySlip.FILTER_SLOTS) {
            super.clicked(slotId, button, containerInput, clicker);
            return;
        }
        putFilter(slotId, ItemKey.of(getCarried()));
    }

    /**
     * Sets a filter slot to an item dragged from a recipe viewer, as a click with that item does. The item does not have
     * to be in the player's inventory.
     *
     * @param slot the filter slot
     * @param item the item
     * @return whether the slot took it: a filter slot, an item, and the slip still in the hand
     */
    public boolean setFilterSlot(int slot, ItemKey item) {
        if (slot < 0 || slot >= DeliverySlip.FILTER_SLOTS || item.isEmpty() || slip().isEmpty()) {
            return false;
        }
        putFilter(slot, item);
        return true;
    }

    /** Puts one of an item into a filter slot (nothing: empties it) and saves the filter. */
    private void putFilter(int slot, ItemKey item) {
        filter.setItem(slot, item.toStack());
        writeFilter();
    }

    /** Saves the filter slots into the slip, each item once, and shows the slip's data. */
    private void writeFilter() {
        List<ItemKey> items = new ArrayList<>();
        for (int slot = 0; slot < DeliverySlip.FILTER_SLOTS; slot++) {
            ItemKey item = ItemKey.of(filter.getItem(slot));
            if (!item.isEmpty() && !items.contains(item)) {
                items.add(item);
            }
        }
        edit(slip -> slip.withFilter(items));
        readSlip();
    }

    /**
     * Shift + left click on a player inventory item sets a copy of it in the first empty filter slot; the stack stays.
     * An item the filter has already, or a full filter, changes nothing.
     */
    @Override
    public ItemStack quickMoveStack(Player clicker, int slotIndex) {
        Slot slot = slots.get(slotIndex);
        if (slotIndex < DeliverySlip.FILTER_SLOTS || !slot.hasItem() || slip().isEmpty()) {
            return ItemStack.EMPTY;
        }
        ItemKey item = ItemKey.of(slot.getItem());
        for (int target = 0; target < DeliverySlip.FILTER_SLOTS; target++) {
            if (item.equals(ItemKey.of(filter.getItem(target)))) {
                return ItemStack.EMPTY;
            }
        }
        for (int target = 0; target < DeliverySlip.FILTER_SLOTS; target++) {
            if (filter.getItem(target).isEmpty()) {
                filter.setItem(target, slot.getItem().copyWithCount(1));
                writeFilter();
                break;
            }
        }
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player clicker) {
        return slip().isPresent();
    }

    /**
     * Client → server: an item was dragged from JEI or REI onto a filter slot of the open slip window.
     *
     * @param containerId the menu's container id
     * @param slot        the filter slot
     * @param item        the item
     */
    public record SetFilter(int containerId, int slot, ItemKey item) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<SetFilter> TYPE = new Type<>(CivMod.id("set_slip_filter"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, SetFilter> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, SetFilter::containerId,
                ByteBufCodecs.VAR_INT, SetFilter::slot,
                ItemKey.STREAM_CODEC, SetFilter::item,
                SetFilter::new);

        @Override
        public Type<SetFilter> type() {
            return TYPE;
        }

        /**
         * Sets the slot in the player's open slip window.
         *
         * @param player the player
         */
        public void handle(Player player) {
            if (player.containerMenu instanceof DeliverySlipMenu menu && menu.containerId == containerId && menu.stillValid(player)) {
                menu.setFilterSlot(slot, item);
            }
        }
    }
}
