package dev.conceptpowers.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.conceptpowers.ShotVolley;
import java.util.function.Function;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The stack entry points surround native and modded Item implementations alike. The scope
 * identifies synchronous launches without guessing a weapon class or retaining a thread-local
 * marker after the item call returns (including when a mod throws).
 */
@Mixin(ItemStack.class)
public abstract class ItemStackShotMixin {
    // The loader invokes the item's before-block hook here, after the interaction checks.
    // Normal server-side useOn runs through ItemUseOnShotMixin instead.
    @WrapOperation(method = "onItemUse", remap = false,
            at = @At(value = "INVOKE", target = "Ljava/util/function/Function;apply(Ljava/lang/Object;)Ljava/lang/Object;"))
    private Object conceptpowers$blockItemCallback(Function<?, ?> callback, Object argument,
            Operation<Object> original, UseOnContext context) {
        try (var scope = ShotVolley.enterSource((ItemStack)(Object)this, context.getPlayer())) {
            return original.call(callback, argument);
        }
    }

    @WrapMethod(method = "use(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResultHolder;")
    private InteractionResultHolder<ItemStack> conceptpowers$use(Level level, Player player,
            InteractionHand hand, Operation<InteractionResultHolder<ItemStack>> original) {
        try (ShotVolley.SourceScope scope = ShotVolley.enterSource((ItemStack)(Object)this, player)) {
            return original.call(level, player, hand);
        }
    }

    @WrapMethod(method = "releaseUsing(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/LivingEntity;I)V")
    private void conceptpowers$release(Level level, LivingEntity user, int remaining,
            Operation<Void> original) {
        try (ShotVolley.SourceScope scope = ShotVolley.enterSource((ItemStack)(Object)this, user)) {
            original.call(level, user, remaining);
        }
    }

    @WrapMethod(method = "onUseTick(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/LivingEntity;I)V")
    private void conceptpowers$useTick(Level level, LivingEntity user, int remaining,
            Operation<Void> original) {
        try (ShotVolley.SourceScope scope = ShotVolley.enterSource((ItemStack)(Object)this, user)) {
            original.call(level, user, remaining);
        }
    }

    @WrapMethod(method = "finishUsingItem(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/LivingEntity;)Lnet/minecraft/world/item/ItemStack;")
    private ItemStack conceptpowers$finish(Level level, LivingEntity user, Operation<ItemStack> original) {
        try (ShotVolley.SourceScope scope = ShotVolley.enterSource((ItemStack)(Object)this, user)) {
            return original.call(level, user);
        }
    }
}
