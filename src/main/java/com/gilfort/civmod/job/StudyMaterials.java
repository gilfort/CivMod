package com.gilfort.civmod.job;

import java.io.Reader;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.gilfort.civmod.CivMod;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;

/**
 * The study materials of all data packs, one file each; of several files with the same id the one of the highest pack
 * counts.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class StudyMaterials {

    /** Working time studying one item takes, at every skill: 20 s. */
    public static final int STUDY_TICKS = 400;

    private static final FileToIdConverter FILES = FileToIdConverter.json("civmod_study_materials");
    private static List<StudyMaterial> current = List.of();

    private StudyMaterials() {
    }

    /** @return the materials in the order they are studied: by their order number, then by file id */
    public static List<StudyMaterial> all() {
        return current;
    }

    /** @return the items that can be studied, each once, in the order they are studied */
    public static List<Item> items() {
        return current.stream().map(StudyMaterial::item).distinct().toList();
    }

    @SubscribeEvent
    static void onAddReloadListeners(AddServerReloadListenersEvent event) {
        event.addListener(CivMod.id("study_materials"), new Loader());
    }

    private static final class Loader extends SimplePreparableReloadListener<List<StudyMaterial>> {

        @Override
        protected List<StudyMaterial> prepare(ResourceManager manager, ProfilerFiller profiler) {
            Map<Identifier, StudyMaterial> found = new TreeMap<>();
            FILES.listMatchingResources(manager).forEach((file, resource) -> {
                try (Reader reader = resource.openAsReader()) {
                    found.put(FILES.fileToId(file), StudyMaterial.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseReader(reader)).getOrThrow());
                } catch (Exception e) {
                    CivMod.LOGGER.error("Invalid study material {} from pack {}, leaving it out", file, resource.sourcePackId(), e);
                }
            });
            return found.values().stream().sorted(Comparator.comparingInt(StudyMaterial::order)).toList();
        }

        @Override
        protected void apply(List<StudyMaterial> prepared, ResourceManager manager, ProfilerFiller profiler) {
            current = prepared;
        }
    }
}
