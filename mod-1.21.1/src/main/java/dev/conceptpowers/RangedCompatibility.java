package dev.conceptpowers;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

/** Optional adapters: exact registry IDs, public APIs cached once per actual runtime class. */
public final class RangedCompatibility {
    private static final ResourceLocation CURSED_BOW = id("cursed_bow");
    private static final ResourceLocation DESERT_BOW = id("wrath_of_the_desert");
    private static final ResourceLocation PHANTOM = id("phantom_arrow");
    private static final ResourceLocation SANDSTORM = id("cursed_sandstorm");
    private static final Set<Class<?>> WARNED = ConcurrentHashMap.newKeySet();
    private record Access(MethodHandle damage, MethodHandle setDamage, MethodHandle power,
                          MethodHandle state, MethodHandle visual) {}
    private static final ClassValue<Access> ACCESS = new ClassValue<>() {
        @Override protected Access computeValue(Class<?> type) {
            return new Access(method(type, "getDamage"), method(type, "setDamage", float.class),
                    method(type, "getPower"), method(type, "getState"),
                    method(type, "setUseTime", ItemStack.class, int.class));
        }
    };

    private RangedCompatibility() {}
    private static ResourceLocation id(String path) { return ResourceLocation.fromNamespaceAndPath("cataclysm", path); }
    private static ResourceLocation itemId(ItemStack stack) { return BuiltInRegistries.ITEM.getKey(stack.getItem()); }
    private static ResourceLocation entityId(Entity entity) { return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()); }

    public static boolean isCataclysmBow(ItemStack stack) {
        return !stack.isEmpty() && (CURSED_BOW.equals(itemId(stack)) || DESERT_BOW.equals(itemId(stack)));
    }

    public static boolean hasLoadedNetheriteArrow(ItemStack weapon) {
        var chamber = weapon.getOrDefault(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.EMPTY);
        return !chamber.isEmpty() && chamber.getItems().getFirst().is(ModItems.NETHERITE_ARROW.get())
            && !chamber.contains(Items.FIREWORK_ROCKET);
    }

    public static int volleySize(Player player, ItemStack stack) {
        if (stack.getItem() instanceof CrossbowItem) {
            ChargedProjectiles loaded = stack.getOrDefault(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.EMPTY);
            if (!loaded.isEmpty()) return Math.max(1, loaded.getItems().size());
        }
        if (DESERT_BOW.equals(itemId(stack))) return 3;
        if (CURSED_BOW.equals(itemId(stack))) {
            ItemStack ammo = player.getProjectile(stack);
            return ammo.isEmpty() || ammo.is(Items.ARROW) ? 3 : 2;
        }
        int nativeCount = player.level() instanceof ServerLevel level && stack.getItem() instanceof ProjectileWeaponItem
            ? Math.max(1, EnchantmentHelper.processProjectileCount(level, stack, player, 1)) : 1;
        return twilightTriple(stack) ? (int)Math.min(Integer.MAX_VALUE, nativeCount * 3L) : nativeCount;
    }

    private static boolean twilightTriple(ItemStack stack) {
        for(Class<?> type=stack.getItem().getClass();type!=null;type=type.getSuperclass())
            if(type.getName().equals("twilightforest.item.TripleBowItem"))return true;
        return false;
    }

    public static boolean isSupportedProjectile(Entity entity) {
        return entity instanceof Projectile;
    }
    public static Vec3 guidancePower(Projectile projectile) {
        if (!SANDSTORM.equals(entityId(projectile))) return Vec3.ZERO;
        MethodHandle getter = ACCESS.get(projectile.getClass()).power();
        if (getter != null) try {
            Vec3 power = (Vec3)getter.invoke(projectile);
            return finite(power) ? power : Vec3.ZERO;
        } catch (Throwable error) { warn(projectile.getClass(), error); }
        return Vec3.ZERO;
    }
    public static boolean matchesShot(Projectile projectile, ItemStack bow) {
        if (bow.isEmpty()) return false;
        if (DESERT_BOW.equals(itemId(bow))) return SANDSTORM.equals(entityId(projectile));
        if (CURSED_BOW.equals(itemId(bow))) return projectile instanceof AbstractArrow && !(projectile instanceof ThrownTrident);
        if (projectile instanceof ThrownTrident) return bow.getItem() instanceof TridentItem;
        if (projectile instanceof AbstractArrow arrow && !(projectile instanceof ThrownTrident)) {
            ItemStack weapon = arrow.getWeaponItem();
            if (weapon != null && !weapon.isEmpty()) return weapon.getItem() == bow.getItem();
        }
        // Generic projectiles have no weapon-stack API. Callers must still verify the owner
        // and the active, bounded release context; this is not a persistent inheritance tag.
        return true;
    }

    public static Vec3 launchDirection(Projectile projectile, ServerPlayer owner) {
        Vec3 direction = projectile.getDeltaMovement();
        if (direction.lengthSqr() < 1e-8 && SANDSTORM.equals(entityId(projectile))) {
            MethodHandle getter = ACCESS.get(projectile.getClass()).power();
            if (getter != null) try { direction = (Vec3)getter.invoke(projectile); }
            catch (Throwable error) { warn(projectile.getClass(), error); }
        }
        return finite(direction) && direction.lengthSqr() > 1e-8 ? direction.normalize() : owner.getLookAngle();
    }
    private static boolean finite(Vec3 vector) {
        return vector != null && Double.isFinite(vector.x) && Double.isFinite(vector.y) && Double.isFinite(vector.z);
    }

    public static boolean speedScaledDamage(Projectile projectile) {
        return projectile instanceof AbstractArrow && !(projectile instanceof ThrownTrident) && !PHANTOM.equals(entityId(projectile));
    }
    public static boolean hasMutableDamage(Projectile projectile) {
        if (projectile instanceof ThrownTrident) return false; // Native hit ignores AbstractArrow.baseDamage.
        if (projectile instanceof AbstractArrow) return true;
        Access access = ACCESS.get(projectile.getClass());
        return access.damage() != null && access.setDamage() != null;
    }
    public static double baseDamage(Projectile projectile) {
        if (projectile instanceof AbstractArrow arrow) return arrow.getBaseDamage();
        MethodHandle getter = ACCESS.get(projectile.getClass()).damage();
        if (getter != null) try { return ((Number)getter.invoke(projectile)).doubleValue(); }
        catch (Throwable error) { warn(projectile.getClass(), error); }
        return 0;
    }
    public static void setBaseDamage(Projectile projectile, double damage) {
        if (!Double.isFinite(damage) || damage < 0) return;
        if (projectile instanceof AbstractArrow arrow) { arrow.setBaseDamage(damage); return; }
        MethodHandle setter = ACCESS.get(projectile.getClass()).setDamage();
        if (setter != null) try { setter.invoke(projectile, (float)Math.min(Float.MAX_VALUE, damage)); }
        catch (Throwable error) { warn(projectile.getClass(), error); }
    }
    public static boolean needsGuidanceCompensation(Projectile projectile) {
        return PHANTOM.equals(entityId(projectile)) || SANDSTORM.equals(entityId(projectile));
    }
    public static boolean projectileActive(Projectile projectile) {
        if (!projectile.isAlive() || projectile.isRemoved()) return false;
        if (SANDSTORM.equals(entityId(projectile))) {
            MethodHandle getter = ACCESS.get(projectile.getClass()).state();
            if (getter != null) try { return ((Number)getter.invoke(projectile)).intValue() != 2; }
            catch (Throwable error) { warn(projectile.getClass(), error); }
        }
        return true;
    }
    public static boolean acceptsEntityImpact(Projectile projectile) {
        if (!projectileActive(projectile)) return false;
        if (SANDSTORM.equals(entityId(projectile))) {
            MethodHandle getter = ACCESS.get(projectile.getClass()).state();
            if (getter != null) try { return ((Number)getter.invoke(projectile)).intValue() == 0; }
            catch (Throwable error) { warn(projectile.getClass(), error); }
        }
        return true;
    }

    public static void setBowVisualUseTime(ItemStack bow, int ticks) {
        if (!isCataclysmBow(bow)) return;
        MethodHandle setter = ACCESS.get(bow.getItem().getClass()).visual();
        if (setter != null) try { setter.invoke(bow, ticks); }
        catch (Throwable error) { warn(bow.getItem().getClass(), error); }
    }
    private static MethodHandle method(Class<?> type, String name, Class<?>... args) {
        try { return MethodHandles.publicLookup().unreflect(type.getMethod(name, args)); }
        catch (ReflectiveOperationException ignored) { return null; }
    }
    private static void warn(Class<?> type, Throwable error) {
        if (error instanceof VirtualMachineError fatal) throw fatal;
        if (WARNED.add(type)) LoggerFactory.getLogger(ConceptPowers.MODID)
                .warn("Optional ranged adapter failed for {}; keeping native behavior", type.getName(), error);
    }
}
