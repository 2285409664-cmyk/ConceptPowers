package dev.conceptpowers;

import java.lang.reflect.Method;
import java.util.Optional;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.event.entity.ProjectileImpactEvent;

/** Newer Forge 47 builds can skip a contact without marking the event canceled. */
final class LegacyProjectileContact {
    private LegacyProjectileContact() {}

    private static final ClassValue<Optional<Method>> RESULT = new ClassValue<>() {
        @Override protected Optional<Method> computeValue(Class<?> eventType) {
            try {
                Method method = eventType.getMethod("getImpactResult");
                return method.getReturnType().isEnum() ? Optional.of(method) : Optional.empty();
            } catch (NoSuchMethodException ignored) {
                return Optional.empty();
            }
        }
    };

    static boolean accepted(ProjectileImpactEvent event) {
        if (event.isCanceled()) return false;
        var method = RESULT.get(event.getClass());
        if (method.isEmpty()) return true; // The original NeoForge 47 API only supports cancellation.
        try {
            Enum<?> result = (Enum<?>) method.get().invoke(event);
            return switch (result.name()) {
                case "DEFAULT" -> true;
                case "STOP_AT_CURRENT" -> event.getProjectile() instanceof AbstractArrow;
                case "SKIP_ENTITY" -> event.getProjectile() instanceof AbstractArrow
                    && event.getRayTraceResult().getType() == HitResult.Type.BLOCK;
                default -> false;
            };
        } catch (ReflectiveOperationException ignored) {
            return false;
        }
    }
}
