package dev.conceptpowers;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import org.slf4j.LoggerFactory;

/**
 * Verified optional native charge rules; no optional mod classes are linked or initialized here.
 * The caller observes these predicates during an unmodified draw and learns its first full tick.
 */
public final class OptionalBowProfiles {
    private static final ResourceLocation CURSED_BOW = new ResourceLocation("cataclysm", "cursed_bow");
    private static final ResourceLocation DESERT_BOW = new ResourceLocation("cataclysm", "wrath_of_the_desert");
    private static final String CURSED_CLASS = "com.github.L_Ender.cataclysm.items.Cursed_bow";
    private static final String DESERT_CLASS = "com.github.L_Ender.cataclysm.items.Wrath_of_the_desert";
    private static final String L2_BOW = "dev.xkmc.l2archery.content.item.GenericBowItem";
    private static final String L2_DOUBLE = "dev.xkmc.l2archery.content.feature.bow.DoubleChargeFeature";
    private static final String TRIPLE_BOW = "twilightforest.item.TripleBowItem";
    private static final String ARS_BOW = "com.hollingsworth.arsnouveau.common.items.SpellBow";
    private static final String MODULAR_BOW = "com.brandon3055.draconicevolution.items.equipment.ModularBow";
    private static final Set<Class<?>> WARNED = ConcurrentHashMap.newKeySet();

    private static final String BOW_POWER = net.minecraftforge.fml.util.ObfuscationReflectionHelper.findMethod(BowItem.class, "m_40661_", int.class).getName();

    private enum Kind { NONE, CATACLYSM, L2, TRIPLE, ARS, MODULAR }
    private record Access(Kind kind, MethodHandle power, MethodHandle features, MethodHandle duration) {
        private static final Access NONE = new Access(Kind.NONE, null, null, null);
    }

    /** Discover only verified public signatures, once per actual item class. */
    private static final ClassValue<Access> ACCESS = new ClassValue<>() {
        @Override protected Access computeValue(Class<?> type) {
            try {
                Class<?> release = NativeWeaponCharge.releaseImplementation(type);
                if (release.getName().equals(L2_BOW)) {
                    Method power = release.getMethod("getRawPowerForTime", LivingEntity.class, float.class);
                    Method features = release.getMethod("getFeatures", ItemStack.class);
                    if (Modifier.isStatic(power.getModifiers()) || power.getReturnType() != float.class
                            || Modifier.isStatic(features.getModifiers()) || features.getReturnType().isPrimitive())
                        throw new NoSuchMethodException("L2 native charge signatures changed");
                    return new Access(Kind.L2, publicHandle(power), publicHandle(features), null);
                }
                if (release.getName().equals(TRIPLE_BOW)) return new Access(Kind.TRIPLE, null, null, null);
                if (release.getName().equals(ARS_BOW)) {
                    // The verified SpellBow release calls the inherited native curve, not its render controller.
                    if (release.getMethod(BOW_POWER, int.class).getDeclaringClass() != BowItem.class)
                        throw new NoSuchMethodException("Ars native bow curve changed");
                    return new Access(Kind.ARS, null, null, null);
                }
                if (release.getName().equals(MODULAR_BOW)) {
                    Method power = release.getMethod("getPowerForTime", int.class, ItemStack.class, HolderLookup.Provider.class);
                    Method duration = release.getMethod("getChargeTicks", ItemStack.class, HolderLookup.Provider.class);
                    if (!Modifier.isStatic(power.getModifiers()) || power.getReturnType() != float.class
                            || !Modifier.isStatic(duration.getModifiers()) || duration.getReturnType() != int.class)
                        throw new NoSuchMethodException("Modular bow native charge signatures changed");
                    return new Access(Kind.MODULAR, publicHandle(power), null, publicHandle(duration));
                }
                if (release.getName().equals(CURSED_CLASS) || release.getName().equals(DESERT_CLASS)) {
                    Method power = release.getMethod("getPowerForTime", int.class);
                    if (power.getDeclaringClass() == BowItem.class || !Modifier.isStatic(power.getModifiers())
                            || power.getReturnType() != float.class)
                        throw new NoSuchMethodException("Cataclysm native charge signature changed");
                    return new Access(Kind.CATACLYSM, publicHandle(power), null, null);
                }
            } catch (Throwable error) {
                warn(type, error);
            }
            return Access.NONE;
        }
    };

    private static final ClassValue<Optional<MethodHandle>> FEATURE_LIST = new ClassValue<>() {
        @Override protected Optional<MethodHandle> computeValue(Class<?> type) {
            try {
                Method all = type.getMethod("all");
                if (Modifier.isStatic(all.getModifiers()) || !Iterable.class.isAssignableFrom(all.getReturnType()))
                    return Optional.empty();
                return Optional.of(publicHandle(all));
            } catch (Throwable error) {
                if (error instanceof VirtualMachineError fatal) throw fatal;
                return Optional.empty();
            }
        }
    };

    private static final NativeWeaponCharge.Profile CURSED = new ObservedProfile(Kind.CATACLYSM, true);
    private static final NativeWeaponCharge.Profile DESERT = new ObservedProfile(Kind.CATACLYSM, false);
    private static final NativeWeaponCharge.Profile L2 = new ObservedProfile(Kind.L2, true);
    private static final NativeWeaponCharge.Profile TRIPLE = new ObservedProfile(Kind.TRIPLE, true);
    private static final NativeWeaponCharge.Profile ARS = new ObservedProfile(Kind.ARS, true);
    private static final NativeWeaponCharge.Profile MODULAR = new ObservedProfile(Kind.MODULAR, true);

    private OptionalBowProfiles() {}

    public static Optional<NativeWeaponCharge.Profile> resolve(ItemStack stack, LivingEntity user) {
        if (stack == null || stack.isEmpty() || user == null) return Optional.empty();
        Access access = ACCESS.get(stack.getItem().getClass());
        if (access.kind() == Kind.L2) return Optional.of(L2);
        if (access.kind() == Kind.TRIPLE) return Optional.of(TRIPLE);
        if (access.kind() == Kind.ARS) return Optional.of(ARS);
        if (access.kind() == Kind.MODULAR) return Optional.of(MODULAR);
        if (access.kind() == Kind.CATACLYSM) {
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (CURSED_BOW.equals(id)) return Optional.of(CURSED);
            if (DESERT_BOW.equals(id)) return Optional.of(DESERT);
        }
        return Optional.empty();
    }

    private record ObservedProfile(Kind kind, boolean arrowLoose) implements NativeWeaponCharge.Profile {
        @Override public int fullTicks(ItemStack stack, LivingEntity user) {
            if (kind != Kind.MODULAR || stack == null || stack.isEmpty() || user == null) return -1;
            Access access = ACCESS.get(stack.getItem().getClass());
            if (access.kind() != kind || access.duration() == null) return -1;
            try { return (int)access.duration().invoke(stack, user.level().registryAccess()); }
            catch (Throwable error) { warn(stack.getItem().getClass(), error); return -1; }
        }
        @Override public boolean observesNativeTime() { return true; }
        @Override public NativeWeaponCharge.Mode mode() { return NativeWeaponCharge.Mode.RELEASE; }

        @Override public int fullState(ItemStack stack, LivingEntity user, int elapsed) {
            if (stack == null || stack.isEmpty() || user == null || elapsed < 0) return -1;
            Class<?> type = stack.getItem().getClass();
            Access access = ACCESS.get(type);
            if (access.kind() != kind) return -1;
            try {
                if (kind == Kind.TRIPLE || kind == Kind.ARS) return state(BowItem.getPowerForTime(elapsed), 1);
                if (kind == Kind.MODULAR) return state((float)access.power().invoke(elapsed, stack, user.level().registryAccess()), 1);
                if (kind == Kind.CATACLYSM) return state((float)access.power().invoke(elapsed), 1);
                if (kind == Kind.L2) {
                    Object features = access.features().invoke(stack.getItem(), stack);
                    if (features == null) return -1;
                    MethodHandle getter = FEATURE_LIST.get(features.getClass()).orElse(null);
                    if (getter == null) {
                        warn(type, new NoSuchMethodException("L2 feature list has no public all()"));
                        return -1;
                    }
                    Object result = getter.invoke(features);
                    if (!(result instanceof Iterable<?> all)) return -1;
                    int threshold = 1;
                    for (Object feature : all) {
                        if (feature != null && inherits(feature.getClass(), L2_DOUBLE)) {
                            threshold = 2;
                            break;
                        }
                    }
                    // The unclamped function includes Quick Pull effects. The ordinary power
                    // function caps at one and would silently miss DoubleCharge's second stage.
                    float power = (float)access.power().invoke(stack.getItem(), user, (float)elapsed);
                    return state(power, threshold);
                }
            } catch (Throwable error) {
                warn(type, error);
            }
            return -1;
        }
    }

    private static int state(float power, int threshold) {
        return !Float.isFinite(power) || power < 0 ? -1 : power >= threshold ? 1 : 0;
    }

    private static boolean inherits(Class<?> type, String expected) {
        for (Class<?> cursor = type; cursor != null; cursor = cursor.getSuperclass())
            if (cursor.getName().equals(expected)) return true;
        return false;
    }

    private static MethodHandle publicHandle(Method method) throws IllegalAccessException {
        return MethodHandles.publicLookup().unreflect(method);
    }

    private static void warn(Class<?> type, Throwable error) {
        if (error instanceof VirtualMachineError fatal) throw fatal;
        if (WARNED.add(type)) LoggerFactory.getLogger(ConceptPowers.MODID)
            .warn("Native bow charge adapter failed for {}; keeping native preparation", type.getName(), error);
    }
}
