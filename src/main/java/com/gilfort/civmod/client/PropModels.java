package com.gilfort.civmod.client;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.JobProps;
import com.mojang.math.OctahedralGroup;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.dispatch.BlockModelRotation;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.standalone.SimpleUnbakedStandaloneModel;
import net.neoforged.neoforge.client.model.standalone.StandaloneModelKey;

/**
 * The prop models of the JobBlocks (vault {@code Systems/Look.md}). Every file {@code models/prop/<id>.json} in the assets of
 * the mod or of an add-on is baked once per facing when the resources load; a prop is found by its id, without any list in the
 * code, so an add-on adds a prop by shipping the file.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID, value = Dist.CLIENT)
public final class PropModels {

    private static final String FOLDER = "models/prop";
    private static final String EXTENSION = ".json";
    private static final Map<Direction, OctahedralGroup> TURNS = Map.of(
            Direction.NORTH, OctahedralGroup.IDENTITY,
            Direction.EAST, OctahedralGroup.BLOCK_ROT_Y_90,
            Direction.SOUTH, OctahedralGroup.BLOCK_ROT_Y_180,
            Direction.WEST, OctahedralGroup.BLOCK_ROT_Y_270);

    /** The keys of the baked models, per prop id and facing. Replaced as a whole on every resource reload. */
    private static volatile Map<Identifier, Map<Direction, StandaloneModelKey<BlockStateModelPart>>> keys = Map.of();
    /** The prop ids that were reported as missing since the last reload, so a typo is logged once. */
    private static final Set<Identifier> REPORTED_MISSING = ConcurrentHashMap.newKeySet();

    private PropModels() {
    }

    /**
     * Registers a model per prop file and facing. The block north is the model as it is exported; the other facings are the
     * same turns a blockstate variant makes.
     */
    @SubscribeEvent
    static void onRegisterStandalone(ModelEvent.RegisterStandalone event) {
        ResourceManager resources = Minecraft.getInstance().getResourceManager();
        Map<Identifier, Map<Direction, StandaloneModelKey<BlockStateModelPart>>> found = new HashMap<>();
        for (Identifier file : resources.listResources(FOLDER, id -> id.getPath().endsWith(EXTENSION)).keySet()) {
            String path = file.getPath();
            Identifier prop = file.withPath(path.substring(FOLDER.length() + 1, path.length() - EXTENSION.length()));
            Identifier model = JobProps.modelOf(prop);
            Map<Direction, StandaloneModelKey<BlockStateModelPart>> perFacing = new EnumMap<>(Direction.class);
            TURNS.forEach((facing, turn) -> {
                StandaloneModelKey<BlockStateModelPart> key = new StandaloneModelKey<>(() -> model + " facing " + facing);
                event.register(key, SimpleUnbakedStandaloneModel.simpleModelWrapper(model, BlockModelRotation.get(turn)));
                perFacing.put(facing, key);
            });
            found.put(prop, perFacing);
        }
        keys = Map.copyOf(found);
        REPORTED_MISSING.clear();
    }

    /**
     * @param prop   a prop id
     * @param facing the way the JobBlock faces
     * @return the baked model, or {@code null} when no file {@code models/prop/<id>.json} exists
     */
    static @Nullable BlockStateModelPart get(Identifier prop, Direction facing) {
        Map<Direction, StandaloneModelKey<BlockStateModelPart>> perFacing = keys.get(prop);
        return perFacing == null ? null : Minecraft.getInstance().getModelManager().getStandaloneModel(perFacing.get(facing));
    }

    /**
     * @param prop a prop id
     * @return whether a file {@code models/prop/<id>.json} exists (a model that is still baking is not missing)
     */
    static boolean hasModel(Identifier prop) {
        return keys.containsKey(prop);
    }

    /**
     * Writes one warning per prop id that has no model file, until the resources are reloaded.
     *
     * @param prop the id a JobBlock shows without a file
     */
    static void reportMissing(Identifier prop) {
        if (REPORTED_MISSING.add(prop)) {
            CivMod.LOGGER.warn("A JobBlock shows the prop {} but there is no model file {}:{}/{}{}; it shows the standard prop of its job",
                    prop, prop.getNamespace(), FOLDER, prop.getPath(), EXTENSION);
        }
    }
}
