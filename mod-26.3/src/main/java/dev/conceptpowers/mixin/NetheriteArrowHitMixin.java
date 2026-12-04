package dev.conceptpowers.mixin;

import dev.conceptpowers.ArrowFlightAccess;
import dev.conceptpowers.NetheriteArrowEntity;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractArrow.class)
public abstract class NetheriteArrowHitMixin implements ArrowFlightAccess {
    @Shadow protected abstract boolean isInGround();
    @Shadow protected abstract void setInGround(boolean embedded);
    @Shadow protected int inGroundTime;
    @Shadow public int shakeTime;

    @Override public boolean conceptpowers$isEmbedded() { return isInGround(); }

    @Override public boolean conceptpowers$canResumeFlight() {
        return conceptpowers$isEmbedded() && !((AbstractArrow)(Object)this).isNoPhysics();
    }

    @Override public void conceptpowers$setEmbedded(boolean embedded) {
        setInGround(embedded);
        if (!embedded) {
            inGroundTime = 0;
            shakeTime = 0;
        }
    }

    // Only vanilla's successful impact branch plays this sound, after damage and enchantment effects.
    @Inject(method = "onHitEntity", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/projectile/arrow/AbstractArrow;playSound(Lnet/minecraft/sounds/SoundEvent;FF)V", shift = At.Shift.AFTER),
        cancellable = true)
    private void conceptpowers$attachOnAcceptedHit(EntityHitResult hit, CallbackInfo ci) {
        if ((Object)this instanceof NetheriteArrowEntity arrow) {
            arrow.attachAfterSuccessfulHit(hit);
            ci.cancel();
        }
    }
}
