package dev.conceptpowers.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.conceptpowers.MomentumService;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntity.class)
abstract class SelfDashGravityMixin {
    @ModifyReturnValue(method = "getEffectiveGravity()D", at = @At("RETURN"))
    private double conceptpowers$selfDashGravity(double gravity) {
        return (Object)this instanceof Player player ? MomentumService.travelGravity(player, gravity) : gravity;
    }
}
