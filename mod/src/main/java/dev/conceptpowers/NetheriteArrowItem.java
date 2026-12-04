package dev.conceptpowers;

import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.core.Position;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/** Ten lifetime explosions per physical arrow, including pickup and re-firing. */
public final class NetheriteArrowItem extends ArrowItem {
    static final String BLASTS = "netherite_blasts";
    public static final int MAX_BLASTS = 10;
    private static final CompoundTag OLD_FULL_CHARGES = new CompoundTag();
    static {
        OLD_FULL_CHARGES.putInt(BLASTS, MAX_BLASTS);
    }

    public NetheriteArrowItem(Properties properties) {
        super(properties.fireResistant());
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity holder, int slot, boolean selected) {
        super.inventoryTick(stack, level, holder, slot, selected);
        // Migrate old explicit ten-charge pickups when carried, leaving stored containers alone.
        if (level.isClientSide || holder.tickCount % 20 != 0) return;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data != null && data.matchedBy(OLD_FULL_CHARGES))
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.remove(BLASTS));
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
    public AbstractArrow createArrow(Level level, ItemStack ammo, LivingEntity shooter, @Nullable ItemStack weapon) {
        return new NetheriteArrowEntity(level, shooter, ammo.copyWithCount(1), weapon);
    }

    @Override
    public Projectile asProjectile(Level level, Position position, ItemStack stack, Direction direction) {
        NetheriteArrowEntity arrow = new NetheriteArrowEntity(level, position.x(), position.y(), position.z(), stack.copyWithCount(1));
        arrow.pickup = AbstractArrow.Pickup.ALLOWED;
        return arrow;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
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
