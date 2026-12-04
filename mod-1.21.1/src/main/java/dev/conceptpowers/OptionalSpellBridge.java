package dev.conceptpowers;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import org.slf4j.LoggerFactory;

/**
 * One optional framework hook for player-initiated Iron's Spells casts, not a spell allowlist.
 * Only verified public APIs are resolved, once and only if the mod is installed.
 */
public final class OptionalSpellBridge {
    private static final String MOD = "irons_spellbooks";
    private static final String CAST_EVENT = "io.redspace.ironsspellbooks.api.events.SpellOnCastEvent";
    private static final String MAGIC_DATA = "io.redspace.ironsspellbooks.api.magic.MagicData";
    private static final String SPELL = "io.redspace.ironsspellbooks.api.spells.AbstractSpell";
    private static final ShotVolley.SourceScope NO_SCOPE = () -> {};
    private static boolean registered;
    private static volatile boolean failed, scopeFailed;
    private static volatile Access activeAccess;
    private static volatile MethodHandle spellIdentity;

    private record Access(MethodHandle eventSpell, MethodHandle eventSource, MethodHandle data,
                          MethodHandle isCasting, MethodHandle castingSpell,
                          MethodHandle castingSource, MethodHandle castingItem) {}

    private OptionalSpellBridge() {}

    public static synchronized void register() {
        if (registered || failed || !ModList.get().isLoaded(MOD)) return;
        try {
            ClassLoader loader = OptionalSpellBridge.class.getClassLoader();
            Class<? extends PlayerEvent> event = Class.forName(CAST_EVENT, false, loader).asSubclass(PlayerEvent.class);
            Class<?> data = Class.forName(MAGIC_DATA, false, loader);
            Method eventSource = event.getMethod("getCastSource");
            Class<?> sourceType = eventSource.getReturnType();
            if (!sourceType.isEnum()) throw new NoSuchMethodException("Iron's cast source is not the verified enum API");
            Access access = new Access(
                getter(event, "getSpellId", String.class, false),
                getter(event, "getCastSource", sourceType, false),
                getter(data, "getPlayerMagicData", data, true, LivingEntity.class),
                getter(data, "isCasting", boolean.class, false),
                getter(data, "getCastingSpellId", String.class, false),
                getter(data, "getCastSource", sourceType, false),
                getter(data, "getPlayerCastingItem", ItemStack.class, false));
            // This event is posted immediately before AbstractSpell.onCast. It is currently
            // non-cancellable; retain the event in the volley for any future cancel support.
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, event,
                cast -> onCast(cast, access));
            activeAccess = access;
            // The event bridge remains useful even when the optional wrapping signature or
            // AbstractSpell's identity getter changes in a future version.
            try {
                Class<?> spell = Class.forName(SPELL, false, loader);
                spellIdentity = getter(spell, "getSpellId", String.class, false);
            } catch (Throwable error) {
                failScope(error);
            }
            registered = true;
        } catch (Throwable error) {
            fail(error);
        }
    }

    private static void onCast(PlayerEvent event, Access access) {
        if (failed || !(event.getEntity() instanceof ServerPlayer player) || !player.isAlive()
                || event instanceof ICancellableEvent cancelled && cancelled.isCanceled()) return;
        try {
            ItemStack source = matchingSource(access, player, access.eventSpell().invoke(event),
                access.eventSource().invoke(event));
            if (source.isEmpty()) return;
            // MagicData holds the actual stack supplied to attemptInitiateCast. A main-hand
            // guess could wrongly attach a proc, command cast or unrelated retained spell.
            // Direct casts without a matching active preparation deliberately remain native.
            ShotVolley.beginExternal(player, source, event);
        } catch (Throwable error) {
            fail(error);
        }
    }

    /**
     * Called by the optional AbstractSpell wrapper before its event and onCast callback.
     * It does not discover classes or consult ModList during mixin/bootstrap initialization.
     */
    public static ShotVolley.SourceScope enterCast(ServerPlayer player, Object spell, Object castSource) {
        Access access = activeAccess;
        MethodHandle identity = spellIdentity;
        if (failed || scopeFailed || access == null || identity == null || player == null
                || !player.isAlive() || spell == null) return NO_SCOPE;
        try {
            ItemStack source = matchingSource(access, player, identity.invoke(spell), castSource);
            return source.isEmpty() ? NO_SCOPE : ShotVolley.enterSource(source, player);
        } catch (Throwable error) {
            failScope(error);
            return NO_SCOPE;
        }
    }

    private static ItemStack matchingSource(Access access, ServerPlayer player, Object spell,
                                            Object castSource) throws Throwable {
        if (!(spell instanceof String id) || id.isBlank() || castSource == null) return ItemStack.EMPTY;
        Object data = access.data().invoke(player);
        if (data == null || !(boolean)access.isCasting().invoke(data)
                || !id.equals(access.castingSpell().invoke(data))
                || castSource != access.castingSource().invoke(data)) return ItemStack.EMPTY;
        Object value = access.castingItem().invoke(data);
        return value instanceof ItemStack source ? source : ItemStack.EMPTY;
    }

    private static MethodHandle getter(Class<?> owner, String name, Class<?> result,
                                       boolean isStatic, Class<?>... parameters)
            throws ReflectiveOperationException {
        Method method = owner.getMethod(name, parameters);
        if (method.getReturnType() != result || Modifier.isStatic(method.getModifiers()) != isStatic)
            throw new NoSuchMethodException(owner.getName() + "." + name + " signature changed");
        return MethodHandles.publicLookup().unreflect(method);
    }

    private static void fail(Throwable error) {
        if (error instanceof VirtualMachineError fatal) throw fatal;
        if (!failed) LoggerFactory.getLogger(ConceptPowers.MODID)
            .warn("Optional Iron's Spells launch bridge unavailable; keeping native spell behavior", error);
        failed = true;
    }

    private static void failScope(Throwable error) {
        if (error instanceof VirtualMachineError fatal) throw fatal;
        if (!scopeFailed) LoggerFactory.getLogger(ConceptPowers.MODID)
            .warn("Optional Iron's Spells cast scope unavailable; retaining conservative event attribution", error);
        scopeFailed = true;
    }
}
