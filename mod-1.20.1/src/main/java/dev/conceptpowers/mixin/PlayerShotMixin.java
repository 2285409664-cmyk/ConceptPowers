package dev.conceptpowers.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.conceptpowers.ShotVolley;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;

/** Attribute synchronous sword waves and other melee-created projectiles to their attack. */
@Mixin(Player.class)
public abstract class PlayerShotMixin {
    @WrapMethod(method = "attack(Lnet/minecraft/world/entity/Entity;)V")
    private void conceptpowers$attack(Entity target, Operation<Void> original) {
        Player player = (Player)(Object)this;
        try (ShotVolley.SourceScope scope = ShotVolley.enterSource(player.getMainHandItem(), player)) {
            original.call(target);
        }
    }
}
