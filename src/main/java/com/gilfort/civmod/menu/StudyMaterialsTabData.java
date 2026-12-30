package com.gilfort.civmod.menu;

import java.util.List;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.StudyMaterialSwitch;
import com.gilfort.civmod.job.StudyMaterials;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;

/**
 * What the "Materials" tab of a Researcher's desk shows (vault {@code Jobs/Researcher.md}): the study materials in the order
 * they are studied, each with its switch. The server sends it while the window is open whenever it changed ({@link Sync}).
 *
 * @param rows one row per material
 */
public record StudyMaterialsTabData(List<Row> rows) {

    /**
     * One material.
     *
     * @param item the material
     * @param on   whether it is studied and ordered at this desk
     */
    public record Row(Item item, boolean on) {

        private static final StreamCodec<RegistryFriendlyByteBuf, Row> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.registry(Registries.ITEM), Row::item,
                ByteBufCodecs.BOOL, Row::on,
                Row::new);
    }

    /** Before the first sync. */
    public static final StudyMaterialsTabData EMPTY = new StudyMaterialsTabData(List.of());

    /** Network codec. */
    public static final StreamCodec<RegistryFriendlyByteBuf, StudyMaterialsTabData> STREAM_CODEC = Row.STREAM_CODEC
            .apply(ByteBufCodecs.list()).map(StudyMaterialsTabData::new, StudyMaterialsTabData::rows);

    /**
     * @param level the level
     * @param pos   the JobBlock position
     * @return the current tab of that JobBlock
     */
    public static StudyMaterialsTabData of(ServerLevel level, BlockPos pos) {
        return new StudyMaterialsTabData(StudyMaterials.items().stream().limit(StudyMaterialsTab.MAX_SWITCHES)
                .map(item -> new Row(item, StudyMaterialSwitch.isOn(level, pos, item))).toList());
    }

    /**
     * Server → client: the Materials tab of the open menu changed.
     *
     * @param containerId the menu's container id
     * @param tab         the tab
     */
    public record Sync(int containerId, StudyMaterialsTabData tab) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<Sync> TYPE = new Type<>(CivMod.id("study_materials_tab"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Sync> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Sync::containerId,
                StudyMaterialsTabData.STREAM_CODEC, Sync::tab,
                Sync::new);

        @Override
        public Type<Sync> type() {
            return TYPE;
        }
    }
}
