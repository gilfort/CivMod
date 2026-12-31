package com.gilfort.civmod.client.gui;

import java.util.List;
import java.util.function.Predicate;

import com.gilfort.civmod.menu.AdministratorMenu;
import com.gilfort.civmod.menu.ChronicleTabData;
import com.gilfort.civmod.menu.RosterTabData;
import com.gilfort.civmod.menu.SettlementTabData;
import com.gilfort.civmod.menu.SettlerMenu;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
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
    private final SettlementTabView settlement;
    private final RosterTabView roster;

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
        this.settlement = new SettlementTabView(this, menu);
        this.roster = new RosterTabView(this, menu);
    }

    /**
     * Client handler of {@link ChronicleTabData.Page}: adds the lines to the open Administrator window.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handleChronicle(ChronicleTabData.Page payload, IPayloadContext context) {
        show(payload::applyTo);
    }

    /**
     * Client handler of {@link SettlementTabData.Report}: shows the numbers, the name and the colour in the open Administrator window.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handleSettlement(SettlementTabData.Report payload, IPayloadContext context) {
        show(payload::applyTo);
    }

    /**
     * Client handler of {@link RosterTabData.Report}: shows the Roster in the open Administrator window.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handleRoster(RosterTabData.Report payload, IPayloadContext context) {
        show(payload::applyTo);
    }

    /** Hands the open Administrator window to a payload and redraws the window when the payload took it. */
    private static void show(Predicate<AdministratorMenu> applyTo) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null && minecraft.player.containerMenu instanceof AdministratorMenu open && applyTo.test(open)
                && minecraft.gui.screen() instanceof AdministratorScreen screen && screen.menu == open) {
            screen.rebuildWidgets();
        }
    }

    @Override
    protected void initContent() {
        chronicle.init(imageWidth, imageHeight);
        settlement.init(imageWidth, imageHeight);
        roster.init(imageWidth, imageHeight);
    }

    @Override
    protected void extractTabLabels(GuiGraphicsExtractor graphics, int tab, int mouseX, int mouseY) {
        if (tab == AdministratorMenu.TAB_CHRONICLE) {
            chronicle.extractLabels(graphics);
        } else if (tab == AdministratorMenu.TAB_SETTLEMENT) {
            settlement.extractLabels(graphics, mouseX, mouseY);
        } else if (tab == AdministratorMenu.TAB_ROSTER) {
            roster.extractLabels(graphics);
        }
    }

    @Override
    protected void onTabChanged(int tab) {
        chronicle.reset();
        if (tab == AdministratorMenu.TAB_SETTLEMENT) {
            settlement.open();
        } else if (tab == AdministratorMenu.TAB_ROSTER) {
            roster.open();
        }
    }

    /** A stranger reads all three tabs: only the widgets of the Settlement tab that change something are greyed out. */
    @Override
    protected boolean greyedWhenReadOnly(AbstractWidget widget) {
        return settlement.changes(widget);
    }

    @Override
    protected List<Rect2i> readOnlyAreas() {
        return menu.getActiveTab() == AdministratorMenu.TAB_SETTLEMENT ? settlement.swatchArea() : List.of();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return chronicle.mouseClicked(event) || settlement.mouseClicked(event) || roster.mouseClicked(event) || super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        return chronicle.mouseScrolled(scrollY) || settlement.mouseScrolled(scrollY) || roster.mouseScrolled(scrollY) || super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return chronicle.mouseDragged(event) || settlement.mouseDragged(event) || roster.mouseDragged(event) || super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        return chronicle.mouseReleased() || settlement.mouseReleased() || roster.mouseReleased() || super.mouseReleased(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        return settlement.keyPressed(event) || super.keyPressed(event);
    }

    /** The header names the settlement as the server last told, so a rename shows at once; before that, as it was when the window opened. */
    @Override
    protected void extractTitle(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        Component name = menu.settlementTab().shown().map(SettlementTabData.Report::name)
                .<Component>map(shown -> shown.isEmpty() ? Component.translatable("civmod.settlement.unnamed") : Component.literal(shown))
                .orElse(title);
        graphics.text(font, CivGui.fit(font, name, imageWidth - 2 * CivGui.PADDING), titleLabelX, titleLabelY, CivGui.LABEL_COLOR, false);
    }

    @Override
    protected List<Component> helpLines(int tab) {
        return switch (tab) {
            case AdministratorMenu.TAB_CHRONICLE -> List.of(Component.translatable("civmod.gui.administrator.help.chronicle"));
            case AdministratorMenu.TAB_SETTLEMENT -> List.of(Component.translatable("civmod.gui.administrator.help.settlement"),
                    Component.translatable("civmod.gui.administrator.help.try_again"));
            case AdministratorMenu.TAB_ROSTER -> List.of(Component.translatable("civmod.gui.administrator.help.roster"),
                    Component.translatable("civmod.gui.administrator.help.roster_places"));
            default -> List.of();
        };
    }
}
