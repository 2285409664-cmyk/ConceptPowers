package dev.conceptpowers;

import java.util.function.IntUnaryOperator;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.eventbus.api.Cancelable;

/** Allow powers to alter a hit before vanilla compares it with the previous raw hit. */
@Cancelable
public final class LegacyIncomingDamage extends LivingEvent {
    private final DamageSource source;
    private float amount;
    private IntUnaryOperator cooldownAdjustment;

    public LegacyIncomingDamage(LivingEntity target, DamageSource source, float amount) {
        super(target);
        this.source = source;
        this.amount = amount;
    }

    public DamageSource getSource() { return source; }
    public float getAmount() { return amount; }
    public void setAmount(float amount) { this.amount = amount; }
    /** Preview for incoming-event listeners, before the accepted hit supplies its actual write value. */
    public int getInvulnerabilityTicks() { return resolveInvulnerabilityTicks(getEntity().invulnerableDuration); }
    public void setInvulnerabilityTicks(int ticks) { cooldownAdjustment = ignored -> ticks; }

    void adjustInvulnerabilityTicks(IntUnaryOperator adjustment) {
        cooldownAdjustment = cooldownAdjustment == null ? adjustment : cooldownAdjustment.andThen(adjustment);
    }

    public int resolveInvulnerabilityTicks(int proposedTicks) {
        return cooldownAdjustment == null ? proposedTicks : cooldownAdjustment.applyAsInt(proposedTicks);
    }
}
