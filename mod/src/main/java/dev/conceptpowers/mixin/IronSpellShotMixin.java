package dev.conceptpowers.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.conceptpowers.OptionalSpellBridge;
import dev.conceptpowers.ShotVolley;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.Coerce;

/** Optional framework boundary; neither the class nor its CastSource enum is a hard dependency. */
@Pseudo
@Mixin(targets = "io.redspace.ironsspellbooks.api.spells.AbstractSpell", remap = false)
public abstract class IronSpellShotMixin {
    @WrapMethod(method = "castSpell(Lnet/minecraft/world/level/Level;ILnet/minecraft/server/level/ServerPlayer;Lio/redspace/ironsspellbooks/api/spells/CastSource;Z)V",
        remap = false, require = 0)
    private void conceptpowers$cast(Level level, int spellLevel, ServerPlayer player,
            @Coerce Object castSource, boolean triggerCooldown, Operation<Void> original) {
        try (ShotVolley.SourceScope scope = OptionalSpellBridge.enterCast(player, this, castSource)) {
            original.call(level, spellLevel, player, castSource, triggerCooldown);
        }
    }
}
