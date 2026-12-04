package dev.conceptpowers.mixin;

import dev.conceptpowers.MomentumService;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(LivingEntity.class)
public abstract class SelfDashGravityMixin {
    // At this point travel has applied Slow Falling and is about to select the movement medium.
    @ModifyVariable(method = "travel(Lnet/minecraft/world/phys/Vec3;)V", ordinal = 0,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;", ordinal = 0))
    private double conceptpowers$selfDashGravity(double gravity) {
        return (Object)this instanceof Player player ? MomentumService.travelGravity(player, gravity) : gravity;
    }
}
