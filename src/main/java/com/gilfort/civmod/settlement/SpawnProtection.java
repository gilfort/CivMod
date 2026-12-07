package com.gilfort.civmod.settlement;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.config.CivModConfig;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ServerLevelAccessor;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent;

/**
 * Connected Settlement Lanterns stop monsters from spawning by themselves (vault {@code Systems/Settlement.md}): natural
 * spawns, phantoms and patrols, within the configured radius over the full height. Spawners, raids, spawn eggs and commands
 * have other spawn reasons and work as before.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class SpawnProtection {

    private SpawnProtection() {
    }

    /** The natural spawn of vanilla and most mods asks here first, before the mob exists. */
    @SubscribeEvent
    static void onPlacementCheck(MobSpawnEvent.SpawnPlacementCheck event) {
        if (stops(event.getEntityType(), event.getSpawnType(), event.getLevel(), event.getPos())) {
            event.setResult(MobSpawnEvent.SpawnPlacementCheck.Result.FAIL);
        }
    }

    /** Phantoms and patrols skip the placement check; a cancelled spawn here never joins the world. */
    @SubscribeEvent
    static void onFinalizeSpawn(FinalizeSpawnEvent event) {
        if (stops(event.getEntity().getType(), event.getSpawnType(), event.getLevel(), event.getEntity().blockPosition())) {
            event.setSpawnCancelled(true);
        }
    }

    private static boolean stops(EntityType<?> type, EntitySpawnReason reason, ServerLevelAccessor accessor, BlockPos pos) {
        if (type.getCategory() != MobCategory.MONSTER || reason != EntitySpawnReason.NATURAL && reason != EntitySpawnReason.PATROL) {
            return false;
        }
        int radius = CivModConfig.LANTERN_SPAWN_PROTECTION_RADIUS.get();
        // World generation spawns off the server thread and with other reasons; only a running level is asked.
        return radius > 0 && accessor instanceof ServerLevel level && SettlementData.get(level).connectedExtensionWithin(pos, radius);
    }
}
