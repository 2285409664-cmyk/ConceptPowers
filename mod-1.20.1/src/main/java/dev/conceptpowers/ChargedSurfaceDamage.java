package dev.conceptpowers;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.entity.PartEntity;

final class ChargedSurfaceDamage {
    private record SurfaceHit(Entity target, float damage) {}

    private ChargedSurfaceDamage() {}

    static void apply(double radius, ServerLevel level, ServerPlayer caster, Projectile carrier, BlockHitResult hit, double minimumDamage) {
        double peak = minimumDamage * .25;
        if (!Double.isFinite(peak) || peak < 1) return;
        double reach = Math.max(1.25, radius + .75);
        BlockPos sourceBlock = hit.getBlockPos();
        Vec3 contact = hit.getLocation();
        Vec3 outsideFace = contact.add(Vec3.atLowerCornerOf(hit.getDirection().getNormal()).scale(.015));
        AABB area = new AABB(contact, contact).inflate(reach);
        AABB rayOrigin = new AABB(outsideFace, outsideFace);
        var sourceShapes = level.getBlockState(sourceBlock).getCollisionShape(level, sourceBlock)
            .toAabbs().stream().map(box -> box.move(sourceBlock)).toList();
        Map<LivingEntity, SurfaceHit> recipients = new HashMap<>();
        for (Entity target : level.getEntities((Entity) null, area,
                e -> e.isAlive() && (e instanceof LivingEntity || MultipartTargets.activePart(e)))) {
            if (!(MultipartTargets.root(target) instanceof LivingEntity root) || !root.isAlive() || root == caster
                || root.isSpectator()) continue;
            AABB body = target.getBoundingBox();
            double distance = Math.sqrt(body.distanceToSqr(contact));
            if (distance >= reach) continue;
            AABB samples = body.intersect(area);
            AABB rayBounds = samples.minmax(rayOrigin);
            if (!level.hasChunksAt(BlockPos.containing(rayBounds.minX, rayBounds.minY, rayBounds.minZ),
                                  BlockPos.containing(rayBounds.maxX, rayBounds.maxY, rayBounds.maxZ))) continue;
            // A creature above the struck surface can be reached around its corner,
            // including on slabs and stairs. All other terrain still occludes the hit.
            boolean aboveSurface = sourceShapes.stream().anyMatch(shape -> body.minY >= shape.maxY - .063
                && body.maxX > shape.minX && body.minX < shape.maxX
                && body.maxZ > shape.minZ && body.minZ < shape.maxZ);
            float exposure = ExplosionService.sampledExposure(level, outsideFace, target, samples,
                aboveSurface ? sourceBlock : null);
            float damage = (float) (peak * (1 - distance / reach) * exposure);
            if (damage < 1) continue;
            SurfaceHit previous = recipients.get(root);
            boolean part = target instanceof PartEntity<?>;
            if (previous == null || (part && !(previous.target instanceof PartEntity<?>))
                || (part == (previous.target instanceof PartEntity<?>) && damage > previous.damage))
                recipients.put(root, new SurfaceHit(target, damage));
        }
        // Projectile damage retains armor, projectile protection, shield direction and caster
        // attribution. The new surface hit has no moving carrier to accelerate a second time.
        DamageSource source = new DamageSource(level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.DAMAGE_TYPE).getHolderOrThrow(DamageTypes.THROWN),
            null, caster, contact);
        for (var entry : recipients.entrySet()) {
            if (entry.getKey() instanceof ServerPlayer player && (!CombatPermissions.canAffectPlayer(caster, player)
                    || MomentumService.blocksPlayerHit(carrier, player))) continue;
            SurfaceHit recipient = entry.getValue();
            if (recipient.target.isAlive()) recipient.target.hurt(source, recipient.damage);
        }
    }
}
