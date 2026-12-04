package dev.conceptpowers.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.conceptpowers.LegacyIncomingDamage;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.common.MinecraftForge;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntity.class)
public abstract class LivingHitCooldownMixin {
    @Unique private LegacyIncomingDamage conceptpowers$hit;

    @WrapMethod(method = "hurt")
    private boolean conceptpowers$incoming(DamageSource source, float amount, Operation<Boolean> original) {
        LivingEntity target = (LivingEntity)(Object)this;
        if (target.level().isClientSide()) return original.call(source, amount);
        LegacyIncomingDamage hit = new LegacyIncomingDamage(target, source, amount);
        if (MinecraftForge.EVENT_BUS.post(hit)) return false;
        LegacyIncomingDamage previous = conceptpowers$hit;
        conceptpowers$hit = hit;
        try {
            return original.call(source, hit.getAmount());
        } finally {
            conceptpowers$hit = previous;
        }
    }

    @WrapOperation(method = "hurt", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
            target = "Lnet/minecraft/world/entity/LivingEntity;invulnerableTime:I"))
    private void conceptpowers$cooldown(LivingEntity entity, int ticks, Operation<Void> original) {
        // Only the accepted first hit writes this field. A stronger difference hit
        // and a rejected hit both leave the existing invulnerability window alone.
        original.call(entity, conceptpowers$hit == null ? ticks : conceptpowers$hit.resolveInvulnerabilityTicks(ticks));
    }
}
