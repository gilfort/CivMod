package com.gilfort.civmod.client;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.settlement.SettlementOutline;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.world.InteractionHand;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Draws the combined join-radius outline of nearby settlements as a particle line at foot height, in the
 * settlement colour.
 * <p>
 * Only arcs of a JobBlock's circle that are not covered by another circle of the same settlement are drawn, so each
 * settlement shows one outer outline. The uncovered points are worked out once per payload. Each time they are drawn,
 * those farther than {@value #DRAW_DISTANCE} blocks from the player are skipped.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID, value = Dist.CLIENT)
public final class SettlementOutlineRenderer {

    private static final int INTERVAL = 10;
    private static final double DRAW_DISTANCE = 64.0;
    private static List<SettlementOutline.OutlineSettlement> settlements = List.of();
    private static boolean alwaysShow;
    /** The outlines of the last payload; {@code null} until they are drawn again. */
    private static @Nullable List<Outline> outlines;

    /** The uncovered arc points of one settlement. */
    private record Outline(DustParticleOptions particle, List<Point> points) {
    }

    private record Point(double x, double z) {
    }

    private SettlementOutlineRenderer() {
    }

    /**
     * Handles the outline payload from the server.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handle(SettlementOutline.Sync payload, IPayloadContext context) {
        settlements = payload.settlements();
        alwaysShow = payload.alwaysShow();
        outlines = null;
    }

    static void clearCache() {
        outlines = null;
    }

    @SubscribeEvent
    static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        ClientLevel level = minecraft.level;
        if (player == null || level == null || minecraft.isPaused() || player.tickCount % INTERVAL != 0) {
            return;
        }
        boolean holding = SettlementOutline.showsOutline(player.getItemInHand(InteractionHand.MAIN_HAND))
                || SettlementOutline.showsOutline(player.getItemInHand(InteractionHand.OFF_HAND));
        if (!holding && !alwaysShow) {
            return;
        }
        if (outlines == null) {
            outlines = settlements.stream().map(SettlementOutlineRenderer::outline).toList();
        }
        double y = player.getY() + 0.1;
        for (Outline outline : outlines) {
            for (Point point : outline.points()) {
                double dx = point.x() - player.getX();
                double dz = point.z() - player.getZ();
                if (dx * dx + dz * dz <= DRAW_DISTANCE * DRAW_DISTANCE) {
                    level.addParticle(outline.particle(), point.x(), y, point.z(), 0.0, 0.0, 0.0);
                }
            }
        }
    }

    private static Outline outline(SettlementOutline.OutlineSettlement settlement) {
        List<Point> uncovered = new ArrayList<>();
        for (SettlementOutline.OutlineBlock block : settlement.blocks()) {
            addUncoveredArcs(uncovered, block, settlement.blocks());
        }
        return new Outline(new DustParticleOptions(settlement.color(), 1.0F), uncovered);
    }

    private static void addUncoveredArcs(List<Point> uncovered, SettlementOutline.OutlineBlock block,
            List<SettlementOutline.OutlineBlock> others) {
        double centerX = block.pos().getX() + 0.5;
        double centerZ = block.pos().getZ() + 0.5;
        int radius = block.radius();
        int points = (int) Math.ceil(2 * Math.PI * radius);
        for (int i = 0; i < points; i++) {
            double angle = 2 * Math.PI * i / points;
            double x = centerX + radius * Math.cos(angle);
            double z = centerZ + radius * Math.sin(angle);
            if (!isCovered(block, others, x, z)) {
                uncovered.add(new Point(x, z));
            }
        }
    }

    private static boolean isCovered(SettlementOutline.OutlineBlock self, List<SettlementOutline.OutlineBlock> others, double x, double z) {
        for (SettlementOutline.OutlineBlock other : others) {
            if (other == self) {
                continue;
            }
            double dx = x - (other.pos().getX() + 0.5);
            double dz = z - (other.pos().getZ() + 0.5);
            double radius = other.radius();
            if (dx * dx + dz * dz < radius * radius) {
                return true;
            }
        }
        return false;
    }
}
