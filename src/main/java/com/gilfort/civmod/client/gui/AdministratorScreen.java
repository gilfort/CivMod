package com.gilfort.civmod.client.gui;

import java.util.List;

import com.gilfort.civmod.menu.AdministratorMenu;
import com.gilfort.civmod.menu.ChronicleTabData;
import com.gilfort.civmod.menu.SettlerMenu;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * The window of a settlement's Administrator (vault {@code Jobs/Administrator.md}): the tabs Chronicle
 * ({@link SettlementChronicleTabView}), Settlement and Roster. It is as large as the settler window it is opened from.
 */
public final class AdministratorScreen extends CivContainerScreen<AdministratorMenu> {

    private final SettlementChronicleTabView chronicle;

    /**
     * @param menu      the menu
     * @param inventory the player inventory
     * @param title     the title
     */
    public AdministratorScreen(AdministratorMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, SettlerMenu.IMAGE_WIDTH, SettlerMenu.IMAGE_HEIGHT, List.of(
                new TabBar.Tab(Component.translatable("civmod.gui.administrator.tab.chronicle"), new ItemStack(Items.WRITABLE_BOOK)),
                new TabBar.Tab(Component.translatable("civmod.gui.administrator.tab.settlement"), new ItemStack(Items.BELL)),
                new TabBar.Tab(Component.translatable("civmod.gui.administrator.tab.roster"), new ItemStack(Items.PLAYER_HEAD))));
        this.chronicle = new SettlementChronicleTabView(this, menu);
    }

    /**
     * Client handler of {@link ChronicleTabData.Page}: adds the lines to the open Administrator window.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handleChronicle(ChronicleTabData.Page payload, IPayloadContext context) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null && minecraft.player.containerMenu instanceof AdministratorMenu open && payload.applyTo(open)
                && minecraft.gui.screen() instanceof AdministratorScreen screen && screen.menu == open) {
            screen.rebuildWidgets();
        }
    }

    @Override
    protected void initContent() {
        chronicle.init(imageWidth, imageHeight);
    }

    @Override
    protected void extractTabLabels(GuiGraphicsExtractor graphics, int tab, int mouseX, int mouseY) {
        if (tab == AdministratorMenu.TAB_CHRONICLE) {
            chronicle.extractLabels(graphics);
        }
    }

    @Override
    protected void onTabChanged(int tab) {
        chronicle.reset();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return chronicle.mouseClicked(event) || super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        return chronicle.mouseScrolled(scrollY) || super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return chronicle.mouseDragged(event) || super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        return chronicle.mouseReleased() || super.mouseReleased(event);
    }

    @Override
    protected List<Component> helpLines(int tab) {
        return tab == AdministratorMenu.TAB_CHRONICLE ? List.of(Component.translatable("civmod.gui.administrator.help.chronicle")) : List.of();
    }
}
