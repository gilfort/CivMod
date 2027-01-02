package com.gilfort.civmod.client;

import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;

/**
 * How a settler of one Job is clothed: the client asset {@code assets/<namespace>/civmod_job_looks/<job id>.json}, so a
 * resource pack or an add-on changes it without the server (vault {@code Systems/Look.md}).
 *
 * @param profession the villager profession whose layer the settler wears: a vanilla one, or a name in the namespace of a
 *                   mod that ships the layer as its own texture, for a Job that no vanilla profession fits
 * @param hat        whether the layer is drawn with its hat
 * @param tint       the colour the profession layer is multiplied with, opaque ARGB, for the Jobs that only differ in colour
 */
public record JobLook(Identifier profession, boolean hat, Optional<Integer> tint) {

    /** The asset folder of the files; the file of a Job has the namespace and path of the Job id. */
    public static final String FOLDER = "civmod_job_looks";

    /** The codec of one file. */
    public static final Codec<JobLook> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Identifier.CODEC.fieldOf("profession").forGetter(JobLook::profession),
            Codec.BOOL.optionalFieldOf("hat", true).forGetter(JobLook::hat),
            ExtraCodecs.STRING_RGB_COLOR.optionalFieldOf("tint").forGetter(JobLook::tint)
    ).apply(instance, JobLook::new));

    /**
     * @param job a Job id
     * @return where the texture drawn over the profession layer of that Job is, in the namespace of the Job; a Job needs none
     */
    public static Identifier overlayTexture(Identifier job) {
        return job.withPath(path -> "textures/entity/settler/profession/" + path + ".png");
    }

    /**
     * @return the profession layer in the layout of the zombie villager, whose arms the settler model has
     */
    public Identifier professionTexture() {
        return profession.withPath(path -> "textures/entity/zombie_villager/profession/" + path + ".png");
    }
}
