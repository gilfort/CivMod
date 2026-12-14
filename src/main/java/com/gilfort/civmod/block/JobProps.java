package com.gilfort.civmod.block;

import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;

import net.minecraft.resources.Identifier;

/**
 * The props of a JobBlock (vault {@code Systems/Look.md}): a prop is the contents of the container, a model file
 * {@code models/prop/<id>.json} in the assets of the mod or of an add-on. A prop id is an {@link Identifier}; the file
 * of {@code civmod:smith} is {@code assets/civmod/models/prop/smith.json}.
 */
public final class JobProps {

    private static final String MODEL_FOLDER = "prop/";

    private JobProps() {
    }

    /**
     * Reads a prop id the way a Job id is written: without a namespace it belongs to CivMod.
     *
     * @param text the id as typed
     * @return the id, empty for text that is no valid id
     */
    public static Optional<Identifier> parse(String text) {
        return Optional.ofNullable(text.indexOf(':') < 0 ? Identifier.tryBuild(CivMod.MOD_ID, text) : Identifier.tryParse(text));
    }

    /**
     * @param prop a prop id
     * @return the id of its model, which the client loads from {@code models/prop/<path>.json}
     */
    public static Identifier modelOf(Identifier prop) {
        return prop.withPath(MODEL_FOLDER + prop.getPath());
    }

    /**
     * @param baseJob the Base Job of a JobBlock
     * @return the standard prop of the block, shown when no other prop is chosen (named after the Base Job)
     */
    public static Identifier standardOf(Job baseJob) {
        return baseJob.id();
    }
}
