package dev.conceptpowers;

import java.util.function.Consumer;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.level.Level;

/** Ordinary hand-selected consumable: drink one's own record, throw a record for its bound target. */
public final class MemoryBottleItem extends Item {
    public MemoryBottleItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        ItemStack held = player.getItemInHand(hand);
        CompoundTag data = ItemData.get(held);
        if (!data.getCompound(RestorationService.BOTTLE_RECORD).isPresent()) {
            if (player instanceof ServerPlayer server) RootServices.msg(server, "message.conceptpowers.bottle.empty",
                Component.keybind("key.conceptpowers.prepare"));
            return InteractionResult.FAIL;
        }
        CompoundTag memory = data.getCompoundOrEmpty(RestorationService.BOTTLE_RECORD);
        if (!memory.read("target", net.minecraft.core.UUIDUtil.CODEC).isPresent()) return InteractionResult.FAIL;
        if (player instanceof ServerPlayer server && State.of(server).power() != Power.RESTORATION) {
            RootServices.msg(server, "message.conceptpowers.bottle.restoration_required");
            return InteractionResult.FAIL;
        }
        if (memory.read("target", net.minecraft.core.UUIDUtil.CODEC).orElseThrow().equals(player.getUUID())) {
            player.startUsingItem(hand);
            return InteractionResult.CONSUME;
        }
        if (!level.isClientSide()) {
            Snowball thrown = new Snowball(level, player, held.copyWithCount(1));
            thrown.getPersistentData().put(RestorationService.THROWN_RECORD, data.copy());
            thrown.getPersistentData().store(RestorationService.BOTTLE_OWNER, net.minecraft.core.UUIDUtil.CODEC, player.getUUID());
            thrown.shootFromRotation(player, player.getXRot(), player.getYRot(), 0, 1.5F, 1);
            if (!level.addFreshEntity(thrown)) return InteractionResult.FAIL;
            held.shrink(1);
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.SPLASH_POTION_THROW, SoundSource.PLAYERS, 0.5F,
                0.4F / (level.getRandom().nextFloat() * 0.4F + 0.8F));
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return 16;
    }

    @Override
    public ItemUseAnimation getUseAnimation(ItemStack stack) {
        return ItemUseAnimation.DRINK;
    }

    @Override
    public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
        if (entity instanceof ServerPlayer player
            && RestorationService.restoreBottle(player, player, ItemData.get(stack))) stack.shrink(1);
        return stack;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flags) {
        CompoundTag data = ItemData.get(stack);
        if (!data.getCompound(RestorationService.BOTTLE_RECORD).isPresent()) {
            tooltip.accept(Component.translatable("tooltip.conceptpowers.bottle.empty",
                Component.keybind("key.conceptpowers.prepare")));
            return;
        }
        CompoundTag memory = data.getCompoundOrEmpty(RestorationService.BOTTLE_RECORD);
        String categoryKey = switch (memory.getIntOr("category", 0)) {
            case 0 -> "conceptpowers.record.health";
            case 1 -> "conceptpowers.record.hunger";
            default -> "conceptpowers.record.position";
        };
        tooltip.accept(Component.translatable("tooltip.conceptpowers.bottle.record",
            Component.translatable(categoryKey), RecordNames.read(memory)));
        if (memory.getIntOr("category", 0) < 2)
            tooltip.accept(Component.translatable("tooltip.conceptpowers.bottle.value", memory.getFloatOr("value", 0F)));
        tooltip.accept(Component.translatable("tooltip.conceptpowers.bottle.expiry"));
        tooltip.accept(Component.translatable("tooltip.conceptpowers.bottle.use"));
    }
}
