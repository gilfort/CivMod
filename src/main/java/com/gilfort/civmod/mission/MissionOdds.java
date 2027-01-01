package com.gilfort.civmod.mission;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * What a settler takes with it changes about the chances of a mission (vault {@code Systems/Mission Jobs.md}). The server
 * works it out from the settler's inventory ({@code job.MissionEquipment}); the server's roll and the board window apply it
 * after the job's own hooks.
 *
 * @param deathCut   the share of the death chance the equipment takes away, {@code 0..1}
 * @param deathFloor a death chance the equipment pushed below this counts as 0
 */
public record MissionOdds(double deathCut, double deathFloor) {

    /** A settler with nothing that counts. */
    public static final MissionOdds NONE = new MissionOdds(0.0, 0.0);

    /** Network codec. */
    public static final StreamCodec<ByteBuf, MissionOdds> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.DOUBLE, MissionOdds::deathCut,
            ByteBufCodecs.DOUBLE, MissionOdds::deathFloor,
            MissionOdds::new);

    /**
     * @param chances the chances without equipment
     * @return the chances with it; the success chance stays
     */
    public MissionRules.Chances apply(MissionRules.Chances chances) {
        if (deathCut <= 0.0) {
            return chances;
        }
        double death = chances.death() * (1.0 - Math.min(deathCut, 1.0));
        return new MissionRules.Chances(chances.success(), death < deathFloor ? 0.0 : death);
    }
}
