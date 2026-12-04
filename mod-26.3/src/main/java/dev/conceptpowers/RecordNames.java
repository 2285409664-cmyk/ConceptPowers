package dev.conceptpowers;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/** Store an entity's default name as a translation key and preserve literal names in old records. */
final class RecordNames {
    private RecordNames() {}

    static void write(CompoundTag tag, Entity entity) {
        Component name = entity.getName();
        tag.putString("name", name.getString(128));
        if (!(entity instanceof Player) && !entity.hasCustomName()
                && name.equals(entity.getType().getDescription())) {
            tag.putString("nameKey", entity.getType().getDescriptionId());
        } else {
            tag.remove("nameKey");
        }
    }

    static Component read(CompoundTag tag) {
        return tag.getString("nameKey").isPresent()
            ? Component.translatableWithFallback(tag.getStringOr("nameKey", ""), tag.getStringOr("name", ""))
            : Component.literal(tag.getStringOr("name", ""));
    }
}
