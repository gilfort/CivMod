package com.gilfort.civmod.client;

import java.util.Set;
import java.util.List;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.ClerkUpgrade;
import com.gilfort.civmod.client.gui.AdministratorScreen;
import com.gilfort.civmod.client.gui.DebugScreen;
import com.gilfort.civmod.client.gui.DeliverySlipScreen;
import com.gilfort.civmod.client.gui.GraveScreen;
import com.gilfort.civmod.client.gui.JobBlockScreen;
import com.gilfort.civmod.client.gui.JobPickerScreen;
import com.gilfort.civmod.client.gui.JobReplaceScreen;
import com.gilfort.civmod.client.gui.SettlerScreen;
import com.gilfort.civmod.item.JobBlockUpgradeItem;
import com.gilfort.civmod.item.JobPicker;
import com.gilfort.civmod.item.ScrollOfAssignmentItem;
import com.gilfort.civmod.logistics.DeliverySlip;
import com.gilfort.civmod.luxury.LuxuryTooltip;
import com.gilfort.civmod.menu.ClerkTabData;
import com.gilfort.civmod.menu.StationTypesTabData;
import com.gilfort.civmod.mission.BoardUpgrades;
import com.gilfort.civmod.npc.VillagerConversion;
import com.gilfort.civmod.registry.ModBlockEntityTypes;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModMenuTypes;
import com.gilfort.civmod.settlement.JobPointsDisplay;
import com.gilfort.civmod.settlement.SettlementOutline;
import com.gilfort.civmod.settlement.SettlementRules;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.client.renderer.entity.VillagerRenderer;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.renderstate.RegisterRenderStateModifiersEvent;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

/**
 * Client-only entry point of CivMod.
 * <p>
 * This class is never loaded on a dedicated server, so referencing client classes here is safe.
 */
@Mod(value = CivMod.MOD_ID, dist = Dist.CLIENT)
@EventBusSubscriber(modid = CivMod.MOD_ID, value = Dist.CLIENT)
public final class CivModClient {

    /**
     * Creates the client-side mod instance and registers the config screen (Mods menu).
     *
     * @param modEventBus  the mod-specific event bus, injected by FML
     * @param modContainer the container describing this mod, injected by FML
     */
    public CivModClient(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(net.neoforged.fml.config.ModConfig.Type.CLIENT, com.gilfort.civmod.config.CivModClientConfig.SPEC);
        modContainer.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        NeoForge.EVENT_BUS.addListener(CivModClient::onItemTooltip);
    }

    /**
     * Runs client setup after registration has finished.
     *
     * @param event the client setup event
     */
    @SubscribeEvent
    static void onClientSetup(FMLClientSetupEvent event) {
        CivMod.LOGGER.info("CivMod client setup");
    }

    /**
     * Binds the menu types to their screens.
     *
     * @param event the menu screen registration event
     */
    @SubscribeEvent
    static void onRegisterMenuScreens(RegisterMenuScreensEvent event) {
        event.register(ModMenuTypes.DEBUG.get(), DebugScreen::new);
        event.register(ModMenuTypes.JOB_BLOCK.get(), JobBlockScreen::new);
        event.register(ModMenuTypes.SETTLER.get(), SettlerScreen::new);
        event.register(ModMenuTypes.ADMINISTRATOR.get(), AdministratorScreen::new);
        event.register(ModMenuTypes.DELIVERY_SLIP.get(), DeliverySlipScreen::new);
    }

    /**
     * Registers entity and block entity renderers.
     *
     * @param event the renderer registration event
     */
    @SubscribeEvent
    static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlockEntityTypes.JOB_BLOCK.get(), JobBlockRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntityTypes.SETTLEMENT_LANTERN.get(), SettlementLanternRenderer::new);
        event.registerEntityRenderer(ModEntityTypes.SETTLER.get(), SettlerRenderer::new);
        event.registerEntityRenderer(ModEntityTypes.CORPSE.get(), CorpseRenderer::new);
    }

    /**
     * Registers the model layers of this mod.
     *
     * @param event the layer definition registration event
     */
    @SubscribeEvent
    static void onRegisterLayerDefinitions(EntityRenderersEvent.RegisterLayerDefinitions event) {
        SettlerRenderer.registerChildLayers(event);
    }

    /**
     * A converting Villager shakes like a zombie villager being cured (vault {@code Systems/NPC Population.md}).
     *
     * @param event the render state modifier registration event
     */
    @SubscribeEvent
    static void onRegisterRenderStateModifiers(RegisterRenderStateModifiersEvent event) {
        event.<Villager, VillagerRenderState>registerEntityModifier(VillagerRenderer.class, (villager, state) -> {
            if (VillagerConversion.isConverting(villager)) {
                state.isFullyFrozen = true;
            }
        });
    }

    /**
     * Registers handlers for server → client payloads.
     *
     * @param event the client payload registration event
     */
    @SubscribeEvent
    static void onRegisterClientPayloads(RegisterClientPayloadHandlersEvent event) {
        event.register(SettlementOutline.Sync.TYPE, SettlementOutlineRenderer::handle);
        event.register(JobPointsDisplay.Sync.TYPE, JobPointsRenderer::handle);
        event.register(ClerkTabData.Sync.TYPE, JobBlockScreen::handleClerkTab);
        event.register(com.gilfort.civmod.menu.StorageTerminal.Sync.TYPE, SettlerScreen::handleTerminal);
        event.register(com.gilfort.civmod.menu.StorageTerminal.Ordered.TYPE, SettlerScreen::handleOrdered);
        event.register(com.gilfort.civmod.menu.RecipeTerminal.Sync.TYPE, com.gilfort.civmod.client.gui.RecipeTabView::handle);
        event.register(com.gilfort.civmod.menu.SettlerMenu.Refresh.TYPE, SettlerScreen::handleRefresh);
        event.register(com.gilfort.civmod.menu.ChronicleTabData.Page.TYPE, AdministratorScreen::handleChronicle);
        event.register(com.gilfort.civmod.menu.RosterTabData.Report.TYPE, AdministratorScreen::handleRoster);
        event.register(com.gilfort.civmod.menu.SettlementTabData.Report.TYPE, AdministratorScreen::handleSettlement);
        event.register(JobPicker.Open.TYPE, JobPickerScreen::handle);
        event.register(JobPicker.OpenReplace.TYPE, JobReplaceScreen::handle);
        event.register(com.gilfort.civmod.menu.PatternsTabData.Sync.TYPE, JobBlockScreen::handlePatternTab);
        event.register(StationTypesTabData.Sync.TYPE, JobBlockScreen::handleStationTypeTab);
        event.register(com.gilfort.civmod.menu.FuelTabData.Sync.TYPE, JobBlockScreen::handleFuelTab);
        event.register(com.gilfort.civmod.menu.FoundTabData.Sync.TYPE, JobBlockScreen::handleFoundTab);
        event.register(com.gilfort.civmod.menu.DeadTabData.Sync.TYPE, JobBlockScreen::handleDeadTab);
        event.register(com.gilfort.civmod.menu.BooksTabData.Sync.TYPE, JobBlockScreen::handleBooksTab);
        event.register(com.gilfort.civmod.menu.StudyMaterialsTabData.Sync.TYPE, JobBlockScreen::handleStudyMaterialsTab);
        event.register(com.gilfort.civmod.npc.GraveReading.TYPE, GraveScreen::handle);
        event.register(com.gilfort.civmod.job.JobDrops.Sync.TYPE, ClientJobDrops::handle);
        event.register(com.gilfort.civmod.job.DropPools.Sync.TYPE, ClientDropPools::handle);
        event.register(com.gilfort.civmod.menu.WorkersTabData.Sync.TYPE, JobBlockScreen::handleWorkersTab);
        event.register(com.gilfort.civmod.menu.MissionsTabData.Sync.TYPE, JobBlockScreen::handleMissionsTab);
        event.register(com.gilfort.civmod.npc.ThoughtBubble.Show.TYPE, ThoughtBubbleRenderer::handle);
    }

    private static void onItemTooltip(ItemTooltipEvent event) {
        if (JobPointsDisplay.isScroll(event.getItemStack())) {
            Component line = ScrollOfAssignmentItem.binding(event.getItemStack())
                    .map(binding -> binding.jobBlock().isPresent()
                            ? Component.translatable("civmod.tooltip.scroll.bound_job_block", binding.label())
                            : Component.translatable("civmod.tooltip.scroll.bound_settler", binding.label()))
                    .orElse(Component.translatable("civmod.tooltip.scroll.unbound"));
            event.getToolTip().add(1, line.copy().withStyle(ChatFormatting.GRAY));
            event.getToolTip().add(2, Component.translatable("civmod.tooltip.scroll.help.bind").withStyle(ChatFormatting.DARK_GRAY));
            event.getToolTip().add(3, Component.translatable("civmod.tooltip.scroll.help.clear").withStyle(ChatFormatting.DARK_GRAY));
        }
        if (event.getItemStack().getItem() instanceof JobBlockUpgradeItem upgrade) {
            event.getToolTip().add(1, Component.translatable("civmod.tooltip.job_block_upgrade", upgrade.targetLevel() - 1, upgrade.targetLevel())
                    .withStyle(ChatFormatting.GRAY));
        }
        if (SettlementOutline.isJobBlockItem(event.getItemStack())) {
            int level = event.getItemStack().getOrDefault(ModDataComponents.JOB_LEVEL.get(), SettlementRules.MIN_LEVEL);
            event.getToolTip().add(1, Component.translatable("civmod.tooltip.job_level", level, SettlementRules.MAX_LEVEL)
                    .withStyle(ChatFormatting.GRAY));
            Holder<Item> starterTool =event.getItemStack().get(ModDataComponents.STARTER_TOOL.get());
            if (starterTool != null) {
                event.getToolTip().add(2, Component.translatable("civmod.tooltip.starter_tool", new ItemStack(starterTool).getHoverName())
                        .withStyle(ChatFormatting.GRAY));
            }
            Integer ledgers = event.getItemStack().get(ModDataComponents.LEDGERS.get());
            if (ledgers != null) {
                event.getToolTip().add(2, Component.translatable("civmod.tooltip.ledgers", ledgers, SettlementRules.MAX_LEDGERS)
                        .withStyle(ChatFormatting.GRAY));
            }
            for (ClerkUpgrade upgrade : event.getItemStack().getOrDefault(ModDataComponents.CLERK_UPGRADES.get(), Set.<ClerkUpgrade>of())) {
                event.getToolTip().add(2, new ItemStack(upgrade.item()).getHoverName().copy().withStyle(ChatFormatting.GRAY));
            }
        }
        boardUpgradeTooltip(event);
        ClerkUpgrade.of(event.getItemStack()).ifPresent(upgrade -> event.getToolTip().add(1,
                Component.translatable("civmod.tooltip.clerk_upgrade." + upgrade.getSerializedName()).withStyle(ChatFormatting.GRAY)));
        if (event.getItemStack().is(ModItems.DELIVERY_SLIP.get())) {
            slipTooltip(event.getItemStack(), event.getToolTip());
        }
        if (event.getItemStack().is(ModItems.LEDGER.get())) {
            event.getToolTip().add(1, Component.translatable("civmod.tooltip.ledger").withStyle(ChatFormatting.GRAY));
        }
        LuxuryTooltip.daysLeftLine(event.getItemStack())
                .ifPresent(line -> event.getToolTip().add(1, line.copy().withStyle(ChatFormatting.GRAY)));
    }

    /** A board upgrade says what it is for; a Mission Board item names the upgrades it holds. */
    private static void boardUpgradeTooltip(ItemTooltipEvent event) {
        HolderLookup.Provider registries = event.getContext().registries();
        if (registries == null) {
            return;
        }
        if (BoardUpgrades.of(registries, event.getItemStack()).isPresent()) {
            event.getToolTip().add(1, Component.translatable("civmod.tooltip.board_upgrade").withStyle(ChatFormatting.GRAY));
        }
        for (Identifier upgrade : event.getItemStack().getOrDefault(ModDataComponents.BOARD_UPGRADES.get(), Set.<Identifier>of())) {
            BoardUpgrades.item(registries, upgrade).ifPresent(item -> event.getToolTip().add(2,
                    Component.translatable("civmod.tooltip.board_upgrade.installed", item.getHoverName()).withStyle(ChatFormatting.GRAY)));
        }
    }

    /** What a Delivery Slip says: its source, targets, filter and variant; a missing container in red on top. */
    private static void slipTooltip(ItemStack stack, List<Component> tooltip) {
        DeliverySlip slip = stack.get(ModDataComponents.DELIVERY_SLIP.get());
        if (slip == null) {
            tooltip.add(1, Component.translatable("civmod.tooltip.slip.blank").withStyle(ChatFormatting.GRAY));
            return;
        }
        tooltip.add(1, Component.translatable("civmod.tooltip.slip.source", slip.source().map(BlockPos::toShortString).orElse("-"))
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(2, Component.translatable("civmod.tooltip.slip.targets", slip.targets().size()).withStyle(ChatFormatting.GRAY));
        tooltip.add(3, Component.translatable(slip.blacklist() ? "civmod.tooltip.slip.blacklist" : "civmod.tooltip.slip.whitelist", slip.filter().size())
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(4, Component.translatable("civmod.gui.slip.variant." + slip.variant().getSerializedName()).withStyle(ChatFormatting.GRAY));
        if (slip.status() != DeliverySlip.Status.OK) {
            tooltip.add(1, Component.translatable("civmod.tooltip.slip." + slip.status().getSerializedName()).withStyle(ChatFormatting.RED));
        }
    }
}
