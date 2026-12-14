package com.gilfort.civmod.block;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.CivMod;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The shape of a JobBlock follows its model (vault {@code Systems/Look.md}): the boxes of {@code models/block/<block id>.json}
 * are the collision and outline shape, turned to the four ways the block can face. A block without that file, or with a model
 * that has no elements of its own (a cube), is a full block. The rotation of an element is ignored: it counts as its box.
 * <p>
 * The file is read from the class path (the mod and every add-on put their assets there) the first time a shape is asked for.
 */
final class JobBlockShapes {

    private static final Map<Identifier, Map<Direction, VoxelShape>> CACHE = new ConcurrentHashMap<>();
    private static final Map<Direction, VoxelShape> FULL_BLOCK = Shapes.rotateHorizontal(Shapes.block());
    private static final double BLOCK_SIZE = 16.0;

    private JobBlockShapes() {
    }

    /**
     * @param blockId the registry id of the JobBlock
     * @return its shape for each of the four ways it can face
     */
    static Map<Direction, VoxelShape> of(Identifier blockId) {
        return CACHE.computeIfAbsent(blockId, JobBlockShapes::load);
    }

    private static Map<Direction, VoxelShape> load(Identifier blockId) {
        String path = "assets/" + blockId.getNamespace() + "/models/block/" + blockId.getPath() + ".json";
        try (InputStream stream = JobBlockShapes.class.getClassLoader().getResourceAsStream(path)) {
            if (stream == null) {
                return FULL_BLOCK;
            }
            return fromModel(stream);
        } catch (IOException | RuntimeException exception) {
            CivMod.LOGGER.warn("The model {} of a JobBlock cannot be read, the block stays a full block", path, exception);
            return FULL_BLOCK;
        }
    }

    private static Map<Direction, VoxelShape> fromModel(InputStream stream) throws IOException {
        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            JsonObject model = JsonParser.parseReader(reader).getAsJsonObject();
            JsonArray elements = model.has("elements") ? model.getAsJsonArray("elements") : new JsonArray();
            @Nullable VoxelShape shape = null;
            for (JsonElement element : elements) {
                VoxelShape box = box(element.getAsJsonObject());
                if (box != null) {
                    shape = shape == null ? box : Shapes.or(shape, box);
                }
            }
            return shape == null ? FULL_BLOCK : Shapes.rotateHorizontal(shape.optimize());
        }
    }

    /** A flat element (a plane of a bush, a texture on one face) has no volume and adds nothing to the shape. */
    private static @Nullable VoxelShape box(JsonObject element) {
        double[] from = corner(element.getAsJsonArray("from"));
        double[] to = corner(element.getAsJsonArray("to"));
        for (int axis = 0; axis < 3; axis++) {
            if (to[axis] <= from[axis]) {
                return null;
            }
        }
        return Block.box(from[0], from[1], from[2], to[0], to[1], to[2]);
    }

    private static double[] corner(JsonArray values) {
        double[] corner = new double[3];
        for (int axis = 0; axis < 3; axis++) {
            corner[axis] = Math.clamp(values.get(axis).getAsDouble(), 0.0, BLOCK_SIZE);
        }
        return corner;
    }
}
