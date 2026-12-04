package dev.conceptpowers;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;
import org.slf4j.LoggerFactory;

/** Reads actual native preparation rules. Unknown weapons keep their original behavior. */
public final class NativeWeaponCharge {
    public enum Mode { RELEASE, LOAD }

    /**
     * Exact integrations can read attributes/components, or restore an independent preparation counter.
     * Custom restore callbacks must be atomic and manage their own component rollback on failure;
     * Session can only undo the native remaining-use counter.
     */
    public interface Profile {
        int fullTicks(ItemStack stack, LivingEntity user);
        default boolean fullyPrepared(ItemStack stack, LivingEntity user, int elapsed) {
            int full = fullTicks(stack, user);
            return full > 0 && elapsed >= full;
        }
        /** -1 unknown, 0 not full, 1 full. Observed states must be the final charge stage. */
        default int fullState(ItemStack stack, LivingEntity user, int elapsed) {
            int full = fullTicks(stack, user);
            return full > 0 ? (fullyPrepared(stack, user, elapsed) ? 1 : 0) : -1;
        }
        /** True only for a verified state function driven by the native elapsed-use counter. */
        default boolean observesNativeTime() { return false; }
        default void restoreUseTime(ItemStack stack, LivingEntity user) {
            setNativeTime(stack, user, fullTicks(stack, user));
        }
        default void restoreUseTime(ItemStack stack, LivingEntity user, int observedFull) {
            if (observesNativeTime()) setNativeTime(stack, user, observedFull);
            else restoreUseTime(stack, user);
        }
        Mode mode();
        boolean arrowLoose();
    }

    /** A single player's single use. Thresholds are never cached globally by item class. */
    public static final class Session {
        private final Profile profile;
        private final ChargeObservation observation = new ChargeObservation();
        private final int previousFull;
        private int full = -1;
        private boolean failed, restored;

        private Session(Profile profile, Session previous) {
            this.profile = profile;
            previousFull = previous != null && previous.profile == profile ? previous.full : -1;
        }
        public Profile profile() { return profile; }
        public boolean wasRestored() { return restored; }
        public int fullTicks() { return failed ? -1 : full; }
        public boolean sameRule(Session other) {
            return other != null && profile == other.profile && fullTicks() > 0 && fullTicks() == other.fullTicks();
        }
        /** Called only once native use is installed, never from the Start event's pre-use state. */
        public void observe(ItemStack stack, LivingEntity user, int elapsed) {
            if (failed || restored) return;
            try {
                int declared = declaredDuration(stack, user);
                if (declared > 0) { full = declared; return; }
                if (!profile.observesNativeTime()) { full = -1; return; }
                int candidate = full > 0 ? full : previousFull;
                if (candidate > 0 && boundary(stack, user, candidate)) { full = candidate; return; }
                full = -1;
                int state = profile.fullState(stack, user, elapsed);
                if (state < 0) { failed = true; return; }
                observation.observe(elapsed, state, at -> profile.fullState(stack, user, at));
                int learned = observation.fullTicks();
                if (checkedDuration(learned, stack, user) > 0 && boundary(stack, user, learned)) full = learned;
            } catch (Throwable error) { fail(stack, error); }
        }
        private int declaredDuration(ItemStack stack, LivingEntity user) {
            int ticks = checkedDuration(profile.fullTicks(stack, user), stack, user);
            // If both APIs exist they must agree on the actual final stage, not a partial stage.
            return ticks > 0 && (!profile.observesNativeTime() || boundary(stack, user, ticks)) ? ticks : -1;
        }
        private boolean boundary(ItemStack stack, LivingEntity user, int ticks) {
            return checkedDuration(ticks, stack, user) > 0
                && ChargeObservation.boundaryMatches(at -> profile.fullState(stack, user, at), ticks);
        }
        public boolean fullyPrepared(ItemStack stack, LivingEntity user, int elapsed) {
            if (fullTicks() <= 0 || elapsed < full) return false;
            try { return profile.fullState(stack, user, elapsed) == 1; }
            catch (Throwable error) { fail(stack, error); return false; }
        }
        /** Validation happens before payment. Failures undo our native timer change. */
        public boolean restore(ItemStack stack, LivingEntity user) {
            if (fullTicks() <= 0 || user == null || !user.isUsingItem() || user.getUseItem() != stack) return false;
            int before = user.getUseItemRemainingTicks();
            try {
                int declared = declaredDuration(stack, user);
                if (declared > 0 ? declared != full : !profile.observesNativeTime() || !boundary(stack, user, full)) return false;
                profile.restoreUseTime(stack, user, full);
                int elapsed = stack.getUseDuration() - user.getUseItemRemainingTicks();
                if (fullyPrepared(stack, user, elapsed)) { restored = true; return true; }
            } catch (Throwable error) { fail(stack, error); }
            user.useItemRemaining = before;
            return false;
        }
        private void fail(ItemStack stack, Throwable error) {
            failed = true; full = -1; warn(stack.getItem().getClass(), error);
        }
    }

    private record FixedProfile(int ticks, Mode mode, boolean arrowLoose) implements Profile {
        @Override public int fullTicks(ItemStack stack, LivingEntity user) { return ticks; }
    }
    private static final Profile BOW = new FixedProfile(BowItem.MAX_DRAW_DURATION, Mode.RELEASE, true);
    private static final Profile TRIDENT = new FixedProfile(TridentItem.THROW_THRESHOLD_TIME, Mode.RELEASE, false);
    private static final Profile CROSSBOW = new Profile() {
        @Override public int fullTicks(ItemStack stack, LivingEntity user) { return CrossbowItem.getChargeDuration(stack); }
        @Override public Mode mode() { return Mode.LOAD; }
        @Override public boolean arrowLoose() { return false; }
    };
    private static final Map<ResourceLocation, Profile> REGISTERED = new ConcurrentHashMap<>();
    private static final Set<Class<? extends Item>> PUBLIC_FAMILIES = ConcurrentHashMap.newKeySet();
    private static final Set<Class<?>> WARNED = ConcurrentHashMap.newKeySet();
    private static final String ITEM_RELEASE = net.minecraftforge.fml.util.ObfuscationReflectionHelper.findMethod(Item.class, "m_5551_", ItemStack.class, Level.class, LivingEntity.class, int.class).getName();
    private static final String ITEM_DURATION = net.minecraftforge.fml.util.ObfuscationReflectionHelper.findMethod(Item.class, "m_8105_", ItemStack.class).getName();
    private static final ClassValue<Optional<Method>> RELEASE_METHOD = new ClassValue<>() {
        @Override protected Optional<Method> computeValue(Class<?> type) {
            try {
                Method method = type.getMethod(ITEM_RELEASE, ItemStack.class, Level.class, LivingEntity.class, int.class);
                Class<?> declaring = method.getDeclaringClass();
                if (declaring == BowItem.class || declaring == CrossbowItem.class || declaring == TridentItem.class)
                    return Optional.of(method);
                // Only exact, unchanged super delegation is peeled off; arbitrary wrappers remain unknown.
                return TransparentRelease.rootImplementation(type, ITEM_RELEASE,
                    ItemStack.class, Level.class, LivingEntity.class, int.class);
            } catch (ReflectiveOperationException | SecurityException ignored) { return Optional.empty(); }
        }
    };
    static Class<?> releaseImplementation(Class<?> type) {
        return RELEASE_METHOD.get(type).map(Method::getDeclaringClass).orElse(Void.class);
    }
    private record PublicRule(PublicBowChargeReader.Reader reader, Method useDuration) {}
    private static final ClassValue<Optional<PublicRule>> PUBLIC_RULES = new ClassValue<>() {
        @Override protected Optional<PublicRule> computeValue(Class<?> type) {
            try {
                PublicBowChargeReader.Reader reader = PublicBowChargeReader.inspect(type, ItemStack.class,
                    LivingEntity.class, Player.class, HolderLookup.Provider.class, RegistryAccess.class).orElse(null);
                return reader == null ? Optional.empty() : Optional.of(new PublicRule(reader,
                    type.getMethod(ITEM_DURATION, ItemStack.class)));
            } catch (ReflectiveOperationException | SecurityException ignored) { return Optional.empty(); }
        }
    };
    /** Used only after an explicit family contract; structure alone cannot prove the final charge stage. */
    private static final ClassValue<Optional<Profile>> PUBLIC_READERS = new ClassValue<>() {
        @Override protected Optional<Profile> computeValue(Class<?> type) {
            try {
                Method release = RELEASE_METHOD.get(type).orElse(null);
                if (release == null) return Optional.empty();
                PublicRule rule = PUBLIC_RULES.get(type).orElse(null);
                if (rule == null || !rule.reader().hasState()) return Optional.empty();
                PublicBowChargeReader.Reader reader = rule.reader();
                Method duration = rule.useDuration();
                ReleaseChargeLink.Domain domain = ReleaseChargeLink.inspect(type, release, reader.stateMethod(), duration,
                    LivingEntity.class, "net/minecraftforge/event/ForgeEventFactory").orElse(null);
                if (domain == null) return Optional.empty();
                boolean safeDuration = reader.hasDuration() && ReleaseChargeLink.isReadOnly(type, reader.durationMethod());
                return Optional.of(new Profile() {
                    @Override public int fullTicks(ItemStack stack, LivingEntity user) {
                        return safeDuration ? reader.duration(stack.getItem(), stack, user, user.level().registryAccess()) : -1;
                    }
                    @Override public int fullState(ItemStack stack, LivingEntity user, int elapsed) {
                        return reader.state(stack.getItem(), stack, user, user.level().registryAccess(), elapsed);
                    }
                    @Override public boolean observesNativeTime() { return true; }
                    @Override public Mode mode() { return Mode.RELEASE; }
                    @Override public boolean arrowLoose() { return domain == ReleaseChargeLink.Domain.ARROW_EVENT; }
                });
            } catch (Throwable error) {
                warn(type, error); return Optional.empty();
            }
        }
    };
    private NativeWeaponCharge() {}
    public static void register(ResourceLocation item, Profile profile) {
        Objects.requireNonNull(profile, "profile"); Objects.requireNonNull(profile.mode(), "profile.mode");
        REGISTERED.put(Objects.requireNonNull(item, "item"), profile);
    }
    /**
     * Opt in a verified shared weapon class, without registering every item ID. The integrator
     * must confirm that its public elapsed predicate describes the FINAL preparation stage,
     * and that changing the native use counter is sufficient to restore it. A name or a
     * necessary release gate alone cannot establish this contract. Unknown classes never opt in.
     * Descendants are accepted only while they retain the family's release and public rules.
     */
    public static void registerPublicFamily(Class<? extends Item> family) {
        PUBLIC_FAMILIES.add(Objects.requireNonNull(family, "family"));
    }
    private static boolean registeredPublicFamily(Class<?> type) {
        for (Class<? extends Item> family : PUBLIC_FAMILIES) {
            if (!family.isAssignableFrom(type)) continue;
            Method release = RELEASE_METHOD.get(type).orElse(null);
            if (release == null || !release.equals(RELEASE_METHOD.get(family).orElse(null))) continue;
            PublicRule root = PUBLIC_RULES.get(family).orElse(null);
            PublicRule actual = PUBLIC_RULES.get(type).orElse(null);
            if (root != null && actual != null && root.reader().hasState()
                    && Objects.equals(root.reader().stateMethod(), actual.reader().stateMethod())
                    && Objects.equals(root.reader().durationMethod(), actual.reader().durationMethod())
                    && root.useDuration().equals(actual.useDuration())) return true;
        }
        return false;
    }
    public static Optional<Profile> resolve(ItemStack stack, LivingEntity user) {
        if (stack == null || stack.isEmpty() || user == null) return Optional.empty();
        try {
            Optional<Profile> result = resolveKnown(stack, user);
            return result.filter(profile -> profile.mode() != null);
        } catch (Throwable error) {
            warn(stack.getItem().getClass(), error);
            return Optional.empty();
        }
    }
    private static Optional<Profile> resolveKnown(ItemStack stack, LivingEntity user) {
        Profile registered = REGISTERED.get(BuiltInRegistries.ITEM.getKey(stack.getItem()));
        if (registered != null) return Optional.of(registered);
        Optional<Profile> specific = OptionalBowProfiles.resolve(stack, user);
        if (specific.isPresent()) return specific;
        Class<?> implementation = releaseImplementation(stack.getItem().getClass());
        if (stack.getItem() instanceof CrossbowItem)
            return implementation == CrossbowItem.class ? Optional.of(CROSSBOW) : Optional.empty();
        if (stack.getItem() instanceof TridentItem)
            return implementation == TridentItem.class ? Optional.of(TRIDENT) : Optional.empty();
        // A stray similarly named helper must not replace a verified native release rule.
        if (stack.getItem() instanceof BowItem && implementation == BowItem.class) return Optional.of(BOW);
        if ((stack.getItem() instanceof BowItem || stack.getUseAnimation() == UseAnim.BOW)
                && registeredPublicFamily(stack.getItem().getClass())) {
            Optional<Profile> reader = PUBLIC_READERS.get(stack.getItem().getClass());
            if (reader.isPresent()) return reader;
        }
        return Optional.empty();
    }
    public static Session begin(Profile profile, Session previous) { return new Session(profile, previous); }
    public static int fullTicks(ItemStack stack, LivingEntity user) {
        Profile profile = resolve(stack, user).orElse(null);
        if (profile == null) return -1;
        try {
            int full = checkedDuration(profile.fullTicks(stack, user), stack, user);
            return full > 0 && (!profile.observesNativeTime()
                || ChargeObservation.boundaryMatches(at -> profile.fullState(stack, user, at), full)) ? full : -1;
        }
        catch (Throwable error) { warn(stack.getItem().getClass(), error); return -1; }
    }
    private static int checkedDuration(int ticks, ItemStack stack, LivingEntity user) {
        return ChargeObservation.validDuration(ticks, stack.getUseDuration()) ? ticks : -1;
    }
    private static void setNativeTime(ItemStack stack, LivingEntity user, int full) {
        if (user != null && stack != null && !stack.isEmpty() && checkedDuration(full, stack, user) > 0)
            user.useItemRemaining = Math.min(user.useItemRemaining, stack.getUseDuration() - full);
    }
    private static void warn(Class<?> type, Throwable error) {
        if (error instanceof VirtualMachineError fatal) throw fatal;
        if (WARNED.add(type)) LoggerFactory.getLogger(ConceptPowers.MODID)
            .warn("Native charge reader failed for {}; preserving native preparation", type.getName(), error);
    }
    public static boolean isReleaseWeapon(ItemStack stack, LivingEntity user) {
        return resolve(stack, user).map(profile -> profile.mode() == Mode.RELEASE).orElse(false);
    }
    public static boolean isLoadWeapon(ItemStack stack, LivingEntity user) {
        return resolve(stack, user).map(profile -> profile.mode() == Mode.LOAD).orElse(false);
    }
}
