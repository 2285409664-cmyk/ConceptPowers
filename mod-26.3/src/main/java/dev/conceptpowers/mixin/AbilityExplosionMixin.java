package dev.conceptpowers.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.conceptpowers.ExplosionService.AbilityBlastCalculator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.ServerExplosion;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerExplosion.class)
abstract class AbilityExplosionMixin {
    @Shadow @Final private ExplosionDamageCalculator damageCalculator;

    @WrapOperation(method = "explode", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/ServerExplosion;hurtEntities(Ljava/util/List;)V"))
    private void conceptpowers$damageRadius(ServerExplosion explosion, List<BlockPos> blocks, Operation<Void> original) {
        if (damageCalculator instanceof AbilityBlastCalculator ability) {
            // Native hurtEntities skips Detonate entirely at zero terrain power.
            // Ability blasts supply their own radius and apply damage once after the terrain pass.
            ability.detonate(explosion, blocks);
        } else {
            original.call(explosion, blocks);
        }
    }
}
