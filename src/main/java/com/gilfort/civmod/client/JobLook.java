package com.gilfort.civmod.client;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.Identifier;

/**
 * How a settler of one Job is clothed: the client asset {@code assets/<namespace>/civmod_job_looks/<job id>.json}, so a
 * resource pack or an add-on changes it without the server (vault {@code Systems/Look.md}).
 *
 * @param profession the vanilla villager profession whose layer the settler wears
 * @param hat        whether the layer is drawn with its hat
 */
public record JobLook(Identifier profession, boolean hat) {

    /** The asset folder of the files; the file of a Job has the namespace and path of the Job id. */
    public static final String FOLDER = "civmod_job_looks";

    /** The codec of one file. */
    public static final Codec<JobLook> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Identifier.CODEC.fieldOf("profession").forGetter(JobLook::profession),
            Codec.BOOL.optionalFieldOf("hat", true).forGetter(JobLook::hat)
    ).apply(instance, JobLook::new));

    /**
     * @return the profession layer as vanilla draws it on a zombie villager, whose arms the settler model has
     */
    Identifier professionTexture() {
        return profession.withPath(path -> "textures/entity/zombie_villager/profession/" + path + ".png");
    }
}
