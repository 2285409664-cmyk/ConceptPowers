package dev.conceptpowers;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Conservative discovery of explicit public full-charge APIs, independent of Minecraft classes.
 * Discovery alone does not prove that a weapon can restore its state by changing native use time;
 * the caller must decide that separately. This reader never changes an item or invokes a setter.
 */
public final class PublicBowChargeReader {
    private static final Set<String> DURATION_NAMES = Set.of("getFullDrawTicks", "getFullChargeTicks",
        "getMaxChargeTicks", "getDrawDurationTicks", "getChargeDurationTicks", "getChargeTicks", "getDrawTicks");
    private static final Set<String> STATE_NAMES = Set.of("isFullyCharged", "isFullyDrawn", "isChargeComplete");
    private static final Set<String> VANILLA_DECLARATIONS = Set.of("net.minecraft.world.item.BowItem",
        "net.minecraft.world.item.CrossbowItem");
    private static final int STACK = 0, USER = 1, ELAPSED = 2, REGISTRY = 3;

    private PublicBowChargeReader() {}

    /** Unknown values, inaccessible APIs and invocation failures return -1, never a guessed time. */
    public static final class Reader {
        private final Access duration, state;

        private Reader(Access duration, Access state) {
            this.duration = duration;
            this.state = state;
        }

        public boolean hasDuration() { return duration != null; }
        public boolean hasState() { return state != null; }
        /** Discovery is separate from proving that the actual release consumes this state. */
        public Method stateMethod() { return state == null ? null : state.method(); }
        public Method durationMethod() { return duration == null ? null : duration.method(); }

        public int duration(Object item, Object stack, Object user) { return duration(item, stack, user, null); }
        public int duration(Object item, Object stack, Object user, Object registry) {
            Object value = invoke(duration, item, stack, user, registry, 0);
            if (!(value instanceof Number number)) return -1;
            long ticks = number.longValue();
            return ticks > 0 && ticks <= Integer.MAX_VALUE ? (int)ticks : -1;
        }

        /** -1 means unknown, 0 means not fully charged, and 1 means fully charged. */
        public int state(Object item, Object stack, Object user, int elapsed) { return state(item, stack, user, null, elapsed); }
        public int state(Object item, Object stack, Object user, Object registry, int elapsed) {
            if (elapsed < 0) return -1;
            Object value = invoke(state, item, stack, user, registry, elapsed);
            return value instanceof Boolean complete ? complete ? 1 : 0 : -1;
        }
    }

    private record Access(Method method, int[] arguments, int score) {}

    /**
     * Prefer an API taking both stack and holder over less contextual overloads. At the same
     * context count, Player is more specific than LivingEntity. Equal best candidates are
     * ambiguous and are rejected. Results may be cached by the caller per concrete item class.
     */
    public static Optional<Reader> inspect(Class<?> itemClass, Class<?> stackType,
                                         Class<?> livingType, Class<?> playerType, Class<?>... registryTypes) {
        if (itemClass == null || stackType == null || livingType == null || playerType == null
            || !livingType.isAssignableFrom(playerType)) return Optional.empty();
        List<Access> durations = new ArrayList<>(), states = new ArrayList<>();
        try {
            for (Method method : itemClass.getMethods()) {
                if (!Modifier.isPublic(method.getModifiers()) || method.isBridge() || method.isSynthetic()
                    || VANILLA_DECLARATIONS.contains(method.getDeclaringClass().getName())) continue;
                boolean duration = DURATION_NAMES.contains(method.getName()) && integerType(method.getReturnType());
                boolean state = STATE_NAMES.contains(method.getName())
                    && (method.getReturnType() == boolean.class || method.getReturnType() == Boolean.class);
                if (!duration && !state) continue;
                Access access = bind(method, state, stackType, livingType, playerType, registryTypes);
                if (access == null) continue;
                // Public methods on inaccessible classes still must not become reflective back doors.
                try { MethodHandles.publicLookup().unreflect(method); }
                catch (IllegalAccessException ignored) { continue; }
                (duration ? durations : states).add(access);
            }
        } catch (Throwable error) {
            rethrowFatal(error);
            return Optional.empty();
        }
        Access duration = uniqueBest(durations), state = uniqueBest(states);
        return duration == null && state == null ? Optional.empty() : Optional.of(new Reader(duration, state));
    }

    private static Access bind(Method method, boolean state, Class<?> stackType,
                               Class<?> livingType, Class<?> playerType, Class<?>[] registryTypes) {
        Class<?>[] parameters = method.getParameterTypes();
        if (parameters.length > (state ? 4 : 3)) return null;
        int[] arguments = new int[parameters.length];
        boolean stack = false, user = false, elapsed = false, player = false, registry = false;
        for (int i = 0; i < parameters.length; i++) {
            Class<?> parameter = parameters[i];
            if (parameter == stackType && !stack) {
                arguments[i] = STACK; stack = true;
            } else if ((parameter == livingType || parameter == playerType) && !user) {
                arguments[i] = USER; user = true; player = parameter == playerType;
            } else if (!registry && registryTypes != null && java.util.Arrays.asList(registryTypes).contains(parameter)) {
                arguments[i] = REGISTRY; registry = true;
            } else if (state && parameter == int.class && !elapsed) {
                arguments[i] = ELAPSED; elapsed = true;
            } else return null;
        }
        if (state && !elapsed) return null;
        return new Access(method, arguments, ((stack ? 1 : 0) + (user ? 1 : 0) + (registry ? 1 : 0)) * 10 + (player ? 1 : 0));
    }

    private static boolean integerType(Class<?> type) {
        return type == int.class || type == Integer.class || type == long.class || type == Long.class
            || type == short.class || type == Short.class || type == byte.class || type == Byte.class;
    }

    private static Access uniqueBest(List<Access> candidates) {
        Access best = null;
        boolean ambiguous = false;
        for (Access candidate : candidates) {
            if (best == null || candidate.score > best.score) {
                best = candidate; ambiguous = false;
            } else if (candidate.score == best.score) ambiguous = true;
        }
        return ambiguous ? null : best;
    }

    private static Object invoke(Access access, Object item, Object stack, Object user, Object registry, int elapsed) {
        if (access == null) return null;
        Method method = access.method;
        if (!Modifier.isStatic(method.getModifiers()) && !method.getDeclaringClass().isInstance(item)) return null;
        Object[] values = new Object[access.arguments.length];
        Class<?>[] types = method.getParameterTypes();
        for (int i = 0; i < values.length; i++) {
            values[i] = switch (access.arguments[i]) { case STACK -> stack; case USER -> user; case REGISTRY -> registry; default -> elapsed; };
            if (access.arguments[i] != ELAPSED && !types[i].isInstance(values[i])) return null;
        }
        try {
            return method.invoke(Modifier.isStatic(method.getModifiers()) ? null : item, values);
        } catch (Throwable error) {
            rethrowFatal(error);
            return null;
        }
    }

    private static void rethrowFatal(Throwable error) {
        Throwable cause = error instanceof InvocationTargetException invocation ? invocation.getCause() : error;
        if (cause instanceof VirtualMachineError fatal) throw fatal;
    }
}
