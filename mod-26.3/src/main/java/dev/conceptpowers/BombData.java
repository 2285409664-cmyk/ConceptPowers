package dev.conceptpowers;

import com.mojang.serialization.Codec;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/** Per-dimension countdowns keep the same key and compound layout as older worlds. */
public final class BombData extends SavedData {
    public final ListTag bombs = new ListTag();

    private static final Codec<BombData> CODEC = CompoundTag.CODEC.xmap(tag -> {
        var data = new BombData();
        data.bombs.addAll(tag.getListOrEmpty("bombs"));
        return data;
    }, data -> {
        var tag = new CompoundTag();
        tag.put("bombs", data.bombs);
        return tag;
    });

    private static final SavedDataType<BombData> TYPE = new SavedDataType<>(
            Identifier.withDefaultNamespace("conceptpowers_bombs"), level -> new BombData(), level -> CODEC);

    public static BombData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(TYPE);
    }
}
