package com.gilfort.civmod.client;

import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import com.gilfort.civmod.CivMod;

import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.AddClientReloadListenersEvent;

/** The {@link JobLook} of every Job that has a file, and whether it has an overlay texture, loaded with the resource packs. */
@EventBusSubscriber(modid = CivMod.MOD_ID, value = Dist.CLIENT)
final class JobLooks extends SimpleJsonResourceReloadListener<JobLook> {

    /**
     * @param look    the file of a Job
     * @param overlay its overlay texture, empty if no pack has one
     */
    record Clothing(JobLook look, Optional<Identifier> overlay) {
    }

    private static Map<Identifier, Clothing> clothing = Map.of();

    private JobLooks() {
        super(JobLook.CODEC, FileToIdConverter.json(JobLook.FOLDER));
    }

    @SubscribeEvent
    static void onAddReloadListeners(AddClientReloadListenersEvent event) {
        event.addListener(CivMod.id("job_looks"), new JobLooks());
    }

    @Override
    protected void apply(Map<Identifier, JobLook> prepared, ResourceManager manager, ProfilerFiller profiler) {
        clothing = prepared.entrySet().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getKey,
                entry -> new Clothing(entry.getValue(),
                        Optional.of(JobLook.overlayTexture(entry.getKey())).filter(texture -> manager.getResource(texture).isPresent()))));
    }

    /**
     * @param job a Job id
     * @return its clothing, empty if no pack has a file for it: such a Job wears none
     */
    static Optional<Clothing> get(Identifier job) {
        return Optional.ofNullable(clothing.get(job));
    }
}
