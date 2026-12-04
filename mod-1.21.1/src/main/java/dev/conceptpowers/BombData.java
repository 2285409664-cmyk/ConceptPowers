package dev.conceptpowers;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;

/** Only active paid bombs are persisted; no chunk tickets or off-line player scans. */
public final class BombData extends SavedData {
    public final ListTag bombs=new ListTag();
    private static final Factory<BombData> FACTORY=new Factory<>(BombData::new,BombData::load,DataFixTypes.LEVEL);
    private static BombData load(CompoundTag n,HolderLookup.Provider lookup){var d=new BombData();d.bombs.addAll(n.getList("bombs",Tag.TAG_COMPOUND));return d;}
    public static BombData get(ServerLevel l){return l.getDataStorage().computeIfAbsent(FACTORY,"conceptpowers_bombs");}
    @Override public CompoundTag save(CompoundTag n,HolderLookup.Provider lookup){n.put("bombs",bombs);return n;}
}
