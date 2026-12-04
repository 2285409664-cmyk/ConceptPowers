package dev.conceptpowers;

import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;

/** Ordinary hand-selected consumable: drink one's own record, throw a record for its bound target. */
public final class MemoryBottleItem extends Item {
    public MemoryBottleItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack held = player.getItemInHand(hand);
        CompoundTag data = ItemData.get(held);
        if (!data.contains(RestorationService.BOTTLE_RECORD, Tag.TAG_COMPOUND)) {
            if (player instanceof ServerPlayer server) RootServices.msg(server, "message.conceptpowers.bottle.empty",
                Component.keybind("key.conceptpowers.prepare"));
            return InteractionResultHolder.fail(held);
        }
        CompoundTag memory = data.getCompound(RestorationService.BOTTLE_RECORD);
        if (!memory.hasUUID("target")) return InteractionResultHolder.fail(held);
        if (player instanceof ServerPlayer server && State.of(server).power() != Power.RESTORATION) {
            RootServices.msg(server, "message.conceptpowers.bottle.restoration_required");
            return InteractionResultHolder.fail(held);
        }
        if (memory.getUUID("target").equals(player.getUUID())) {
            player.startUsingItem(hand);
            return InteractionResultHolder.consume(held);
        }
        if (!level.isClientSide) {
            Snowball thrown = new Snowball(level, player);
            thrown.setItem(held); // Snowball stores its own single-item copy, including all components.
            thrown.getPersistentData().putUUID(MemoryBottleReturns.THROWER, player.getUUID());
            thrown.getPersistentData().put(RestorationService.THROWN_RECORD, data.copy());
            thrown.shootFromRotation(player, player.getXRot(), player.getYRot(), 0, 1.5F, 1);
            if (!level.addFreshEntity(thrown)) return InteractionResultHolder.fail(held);
            held.shrink(1);
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.SPLASH_POTION_THROW, SoundSource.PLAYERS, 0.5F,
                0.4F / (level.getRandom().nextFloat() * 0.4F + 0.8F));
        }
        return InteractionResultHolder.sidedSuccess(held, level.isClientSide);
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return 16;
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return UseAnim.DRINK;
    }

    @Override
    public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
        if (entity instanceof ServerPlayer player
            && RestorationService.restoreBottle(player, player, ItemData.get(stack))) stack.shrink(1);
        return stack;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flags) {
        CompoundTag data = ItemData.get(stack);
        if (!data.contains(RestorationService.BOTTLE_RECORD, Tag.TAG_COMPOUND)) {
            tooltip.add(Component.translatable("tooltip.conceptpowers.bottle.empty",
                Component.keybind("key.conceptpowers.prepare")));
            return;
        }
        CompoundTag memory = data.getCompound(RestorationService.BOTTLE_RECORD);
        String categoryKey = switch (memory.getInt("category")) {
            case 0 -> "conceptpowers.record.health";
            case 1 -> "conceptpowers.record.hunger";
            default -> "conceptpowers.record.position";
        };
        tooltip.add(Component.translatable("tooltip.conceptpowers.bottle.record",
            Component.translatable(categoryKey), RecordNames.read(memory)));
        if (memory.getInt("category") < 2)
            tooltip.add(Component.translatable("tooltip.conceptpowers.bottle.value", memory.getFloat("value")));
        tooltip.add(Component.translatable("tooltip.conceptpowers.bottle.expiry"));
        tooltip.add(Component.translatable("tooltip.conceptpowers.bottle.use"));
    }
}
