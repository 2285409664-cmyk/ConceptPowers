package dev.conceptpowers.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.conceptpowers.ExplosionService.AbilityBlastCalculator;
import java.util.List;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Explosion.class)
public abstract class AbilityExplosionMixin {
    @Shadow @Final private ExplosionDamageCalculator damageCalculator;

    @WrapOperation(method = "explode", at = @At(value = "INVOKE",
            target = "Lnet/neoforged/neoforge/event/EventHooks;onExplosionDetonate(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/Explosion;Ljava/util/List;D)V"))
    private void conceptpowers$damageRadius(Level level, Explosion explosion, List<Entity> nativeTargets,
            double diameter, Operation<Void> original) {
        if (damageCalculator instanceof AbilityBlastCalculator ability) {
            List<Entity> targets = ability.damageTargets(level, explosion);
            original.call(level, explosion, targets, diameter);
            ability.finishDetonation(level, explosion, targets);
            // The ability applies damage after terrain processing. Skip vanilla's damage and knockback pass.
            nativeTargets.clear();
        } else {
            original.call(level, explosion, nativeTargets, diameter);
        }
    }
}
