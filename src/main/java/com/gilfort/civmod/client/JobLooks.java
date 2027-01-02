package com.gilfort.civmod.client;

import java.util.Map;
import java.util.Optional;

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

/** The {@link JobLook} of every Job that has a file, loaded with the resource packs. */
@EventBusSubscriber(modid = CivMod.MOD_ID, value = Dist.CLIENT)
final class JobLooks extends SimpleJsonResourceReloadListener<JobLook> {

    private static Map<Identifier, JobLook> looks = Map.of();

    private JobLooks() {
        super(JobLook.CODEC, FileToIdConverter.json(JobLook.FOLDER));
    }

    @SubscribeEvent
    static void onAddReloadListeners(AddClientReloadListenersEvent event) {
        event.addListener(CivMod.id("job_looks"), new JobLooks());
    }

    @Override
    protected void apply(Map<Identifier, JobLook> prepared, ResourceManager manager, ProfilerFiller profiler) {
        looks = Map.copyOf(prepared);
    }

    /**
     * @param job a Job id
     * @return its look, empty if no pack has a file for it: such a Job wears no clothing
     */
    static Optional<JobLook> get(Identifier job) {
        return Optional.ofNullable(looks.get(job));
    }
}
