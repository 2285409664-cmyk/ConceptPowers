package dev.conceptpowers;

import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

/** Ten lifetime explosions per physical arrow, including pickup and re-firing. */
public final class NetheriteArrowItem extends ArrowItem {
    static final String BLASTS = "netherite_blasts";
    public static final int MAX_BLASTS = 10;

    public NetheriteArrowItem(Properties properties) {
        super(properties.fireResistant());
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity holder, int slot, boolean selected) {
        super.inventoryTick(stack, level, holder, slot, selected);
        // Migrate old explicit ten-charge pickups when carried, leaving stored containers alone.
        if (level.isClientSide || holder.tickCount % 20 != 0) return;
        CompoundTag tag = stack.getTagElement(ConceptPowers.MODID);
        if (tag == null || tag.getInt(BLASTS) != MAX_BLASTS) return;
        tag.remove(BLASTS);
        if (tag.isEmpty()) stack.removeTagKey(ConceptPowers.MODID);
    }

    public static int remaining(ItemStack stack) {
        CompoundTag tag = ItemData.get(stack);
        return tag.contains(BLASTS) ? Mth.clamp(tag.getInt(BLASTS), 0, MAX_BLASTS) : MAX_BLASTS;
    }

    public static int remaining(AbstractArrow arrow) {
        if (!(arrow instanceof NetheriteArrowEntity)) return 0;
        CompoundTag tag = arrow.getPersistentData();
        return tag.contains(BLASTS) ? Mth.clamp(tag.getInt(BLASTS), 0, MAX_BLASTS) : MAX_BLASTS;
    }

    public static boolean consumeBlast(AbstractArrow arrow) {
        int count = remaining(arrow);
        if (count <= 0 || arrow.isRemoved()) return false;
        arrow.getPersistentData().putInt(BLASTS, count - 1);
        if (count == 1) arrow.discard();
        return true;
    }

    @Override
    public AbstractArrow createArrow(Level level, ItemStack ammo, LivingEntity shooter) {
        return new NetheriteArrowEntity(level, shooter, ammo.copyWithCount(1));
    }

    @Override
    public void appendHoverText(ItemStack stack, @org.jetbrains.annotations.Nullable Level context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.conceptpowers.arrow.charges", remaining(stack), MAX_BLASTS));
        tooltip.add(Component.translatable("tooltip.conceptpowers.arrow.reuse"));
        tooltip.add(Component.translatable("tooltip.conceptpowers.arrow.hold", Component.keybind("key.conceptpowers.cast")));
        tooltip.add(Component.translatable("tooltip.conceptpowers.arrow.contact"));
        tooltip.add(Component.translatable("tooltip.conceptpowers.arrow.speed", Math.round((Balance.NETHERITE_ARROW_SPEED - 1) * 100)));
    }

    @Override
    public boolean isBarVisible(ItemStack stack) {
        return remaining(stack) < MAX_BLASTS;
    }

    @Override
    public int getBarWidth(ItemStack stack) {
        return Math.round(13.0F * remaining(stack) / MAX_BLASTS);
    }

    @Override
    public int getBarColor(ItemStack stack) {
        return 0xD1A46D;
    }
}
