package dev.conceptpowers.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Pure native collision preview; does not move or teleport the entity. */
@Mixin(Entity.class)
public interface EntityStepAccess {
    @Invoker("collide")
    Vec3 conceptpowers$collide(Vec3 movement);
}
