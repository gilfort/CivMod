package com.gilfort.civmod.gametest;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.job.JobBalancing;
import com.gilfort.civmod.job.UndertakerNumbers;
import com.gilfort.civmod.registry.ModJobs;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * A test environment that sets the {@code undertaker} numbers of the job file for a batch (type {@code civmod:undertaker_numbers})
 * and puts the loaded numbers back after it. Tests of one batch run side by side, so a test cannot swap the numbers for itself while
 * it waits for the ceremony: the tests that need a short ceremony or a sure chance to keep the Totem get an environment of their
 * own, which also includes the clock and {@code civmod:fresh_settlements}.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class UndertakerNumbersEnvironment implements TestEnvironmentDefinition<Map<Job, JobBalancing>> {

    private static final MapCodec<UndertakerNumbersEnvironment> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            UndertakerNumbers.CODEC.fieldOf("undertaker").forGetter(UndertakerNumbersEnvironment::numbers)
    ).apply(instance, UndertakerNumbersEnvironment::new));

    private final UndertakerNumbers numbers;

    private UndertakerNumbersEnvironment(UndertakerNumbers numbers) {
        this.numbers = numbers;
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_ENVIRONMENT_DEFINITION_TYPE, CivMod.id("undertaker_numbers"), () -> CODEC);
    }

    UndertakerNumbers numbers() {
        return numbers;
    }

    @Override
    public Map<Job, JobBalancing> setup(ServerLevel level) {
        Map<Job, JobBalancing> before = new HashMap<>();
        ModJobs.REGISTRY.stream().forEach(job -> before.put(job, JobBalancing.of(job)));
        JsonObject file = new JsonObject();
        file.add("undertaker", UndertakerNumbers.CODEC.encodeStart(JsonOps.INSTANCE, numbers).getOrThrow());
        Map<Job, JobBalancing> loaded = new HashMap<>(before);
        loaded.put(ModJobs.UNDERTAKER.get(), JobBalancing.merge(List.<JsonElement>of(file)));
        JobBalancing.install(loaded);
        return before;
    }

    @Override
    public void teardown(ServerLevel level, Map<Job, JobBalancing> before) {
        JobBalancing.install(before);
    }

    @Override
    public MapCodec<UndertakerNumbersEnvironment> codec() {
        return CODEC;
    }
}
