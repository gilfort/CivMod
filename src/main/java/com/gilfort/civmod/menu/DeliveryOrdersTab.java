package com.gilfort.civmod.menu;

import java.util.ArrayList;
import java.util.List;

import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.DeliveryOrders;
import com.gilfort.civmod.settlement.SettlementBlock;

import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * The Clerk's "Delivery Orders" tab (vault {@code Jobs/Deliveryman.md}): slots for filled Delivery Slips, {@code (level +
 * Ledgers) x 9} of them in use, with the player inventory to take slips from. The slips are standing orders and are not
 * consumed; the slot order, top left to bottom right, is their priority. The slot count reaches the client as menu data;
 * the slips themselves are slot items.
 */
public final class DeliveryOrdersTab extends JobBlockTab {

    /** Panel x of the first slot. */
    static final int SLOTS_X = 8;
    /** Panel y of the first slot. */
    static final int SLOTS_Y = 36;
    /** Slots per row. */
    static final int COLUMNS = 9;

    private static final int DATA_SLOTS = 0;
    private static final int DATA_COUNT = 1;

    private final ContainerData data = new SimpleContainerData(DATA_COUNT);
    private List<Slot> orderSlots = List.of();

    DeliveryOrdersTab() {
    }

    /** A slot of the tab: only the slots in use are shown, and only a filled slip goes in. */
    private final class OrderSlot extends CivSlot {

        OrderSlot(Container container, int index, int x, int y, int tab) {
            super(menu(), container, index, x, y, tab);
        }

        @Override
        public boolean isActive() {
            return super.isActive() && getContainerSlot() < slots();
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            return !menu().isLocked(this) && getContainerSlot() < slots() && DeliveryOrders.slip(stack).isPresent();
        }

        @Override
        public int getMaxStackSize() {
            return 1;
        }
    }

    /**
     * @param container the slips: the Clerk's orders on the server, a plain container on the client
     * @return the slots of the tab, in priority order
     */
    List<Slot> createSlots(Container container) {
        List<Slot> slots = new ArrayList<>();
        for (int slot = 0; slot < DeliveryOrders.MAX_SLOTS; slot++) {
            slots.add(new OrderSlot(container, slot, SLOTS_X + slot % COLUMNS * 18, SLOTS_Y + slot / COLUMNS * 18, index()));
        }
        orderSlots = List.copyOf(slots);
        return slots;
    }

    /**
     * Puts the clicked slip into the first free slot in use. Anything that is not a filled slip stays, and so does a slip
     * when every slot in use is taken.
     */
    @Override
    void quickMove(ItemStack stack) {
        for (Slot slot : orderSlots) {
            if (!slot.hasItem() && slot.mayPlace(stack)) {
                slot.setByPlayer(stack.split(1));
                return;
            }
        }
    }

    /**
     * @return a container for the client, which only mirrors what the server sends
     */
    static Container clientContainer() {
        return new SimpleContainer(DeliveryOrders.MAX_SLOTS) {
            @Override
            public int getMaxStackSize() {
                return 1;
            }
        };
    }

    @Override
    public Component label() {
        return Component.translatable("civmod.gui.clerk.tab.orders");
    }

    @Override
    public ItemStack icon() {
        return new ItemStack(ModItems.DELIVERY_SLIP.get());
    }

    @Override
    boolean tall() {
        return true;
    }

    @Override
    boolean showsInventory() {
        return true;
    }

    /**
     * Server: reads the slot count of the Clerk into the menu data.
     *
     * @param block the Clerk JobBlock of the window
     */
    void refresh(SettlementBlock block) {
        data.set(DATA_SLOTS, block.stockSlots());
    }

    /**
     * @return the menu data to register with the menu
     */
    ContainerData data() {
        return data;
    }

    /**
     * @return how many slots are in use: (level + Ledgers) × 9
     */
    public int slots() {
        return data.get(DATA_SLOTS);
    }
}
