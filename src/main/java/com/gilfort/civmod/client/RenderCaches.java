package com.gilfort.civmod.client;

import com.gilfort.civmod.CivMod;

import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.AddClientReloadListenersEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

/**
 * Drops what the client renderers keep between frames after a resource reload, which replaces the baked models, and when
 * the client leaves a level. Each cache is built again the next time it is needed.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID, value = Dist.CLIENT)
public final class RenderCaches {

    private RenderCaches() {
    }

    /** A mod's reload listener runs after all vanilla ones, so the new models are in place when the caches go. */
    @SubscribeEvent
    static void onAddReloadListeners(AddClientReloadListenersEvent event) {
        event.addListener(CivMod.id("render_caches"), (ResourceManagerReloadListener) resourceManager -> clear());
    }

    @SubscribeEvent
    static void onLevelUnload(LevelEvent.Unload event) {
        // The server levels of a single player world unload on the server thread.
        if (event.getLevel().isClientSide()) {
            clear();
        }
    }

    private static void clear() {
        JobPointsRenderer.clearCache();
        StrawBedRenderer.clearCache();
        VisitorMarkerRenderer.clearCache();
        ThoughtBubbleRenderer.clearCache();
        SettlementOutlineRenderer.clearCache();
    }
}
