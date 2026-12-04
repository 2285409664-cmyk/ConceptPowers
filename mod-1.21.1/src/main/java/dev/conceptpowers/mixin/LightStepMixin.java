package dev.conceptpowers.mixin;

import dev.conceptpowers.MomentumService;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Leave attribute values intact, including larger step heights supplied by other mods. */
@Mixin(LivingEntity.class)
public abstract class LightStepMixin {
    @Inject(method = "maxUpStep()F", at = @At("RETURN"), cancellable = true)
    private void conceptpowers$lightStep(CallbackInfoReturnable<Float> callback) {
        if (MomentumService.remainingLightStep((LivingEntity)(Object)this) > 0)
            callback.setReturnValue(Math.max(1.0F, callback.getReturnValue()));
    }
}
