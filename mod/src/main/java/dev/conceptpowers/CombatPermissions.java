package dev.conceptpowers;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import javax.annotation.Nullable;

/** Server-side permission for an ability to harm or forcibly move a player. */
final class CombatPermissions {
    private CombatPermissions() {}

    static boolean canAffectPlayer(@Nullable ServerPlayer caster, ServerPlayer target) {
        if (caster == null) return false;
        if (caster == target) return true;
        return !target.isCreative() && !target.isSpectator()
            && caster.server.isPvpAllowed() && caster.canHarmPlayer(target);
    }

    static boolean canMoveEntity(@Nullable ServerPlayer caster, Entity entity) {
        if (entity instanceof ServerPlayer player && !canAffectPlayer(caster, player)) return false;
        if (entity.isVehicle()) {
            for (Entity passenger : entity.getIndirectPassengers()) {
                if (passenger instanceof ServerPlayer player && !canAffectPlayer(caster, player)) return false;
            }
        }
        return true;
    }
}
