package dev.conceptpowers;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicInterpreter;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.Interpreter;
import org.objectweb.asm.tree.analysis.Frame;
import org.objectweb.asm.tree.analysis.SourceInterpreter;
import org.objectweb.asm.tree.analysis.SourceValue;

/**
 * An additional structural check for an explicitly opted-in public full-state family.
 * A same-named display helper is insufficient: the release must feed the unchanged native
 * counter to that predicate and leave immediately on its false branch. This only proves a
 * necessary gate, not that no separate charge state exists. The family registration must
 * independently guarantee that the predicate describes the final preparation stage and that
 * changing the native counter restores it. This is not authorization for unknown mod weapons.
 */
public final class ReleaseChargeLink {
    public enum Domain { RAW, ARROW_EVENT }
    private enum Kind { OTHER, THIS, STACK, USER, REGISTRY, REMAINING, DURATION, RAW, EVENT, STATE }
    private static final int MAX_INSNS = 2048, MAX_PURE_INSNS = 256;
    private static final ClassValue<Optional<ClassNode>> CLASSES = new ClassValue<>() {
        @Override protected Optional<ClassNode> computeValue(Class<?> type) {
            String name = Type.getInternalName(type);
            try (InputStream input = type.getResourceAsStream("/" + name + ".class")) {
                if (input == null) return Optional.empty();
                byte[] bytes = input.readNBytes(1_000_001);
                if (bytes.length > 1_000_000) return Optional.empty();
                ClassNode node = new ClassNode();
                new ClassReader(bytes).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                return name.equals(node.name) ? Optional.of(node) : Optional.empty();
            } catch (Throwable error) { fatal(error); return Optional.empty(); }
        }
    };

    private ReleaseChargeLink() {}

    /**
     * release must be an instance releaseUsing(stack, level, user, int remaining) implementation.
     * useDuration is its native getUseDuration(stack,user) rule. Nothing is invoked here.
     * eventHookOwner is an internal JVM name, e.g. net/neoforged/neoforge/event/EventHooks.
     */
    public static Optional<Domain> inspect(Method release, Method state, Method useDuration,
                                           Class<?> livingType, String eventHookOwner) {
        return inspect(release == null ? null : release.getDeclaringClass(), release, state, useDuration, livingType, eventHookOwner);
    }

    /** Supply the concrete item class to resolve virtual this.getFullDrawTicks() helpers safely. */
    public static Optional<Domain> inspect(Class<?> concreteItem, Method release, Method state, Method useDuration,
                                           Class<?> livingType, String eventHookOwner) {
        try {
            if (concreteItem == null || release == null || state == null || useDuration == null || livingType == null
                    || eventHookOwner == null || Modifier.isStatic(release.getModifiers())
                    || release.getReturnType() != boolean.class && release.getReturnType() != void.class
                    || release.getParameterCount() != 4
                    || release.getParameterTypes()[3] != int.class
                    || !livingType.isAssignableFrom(release.getParameterTypes()[2])
                    || !release.getDeclaringClass().isAssignableFrom(concreteItem)
                    || !state.getDeclaringClass().isAssignableFrom(concreteItem)
                    || useDuration.getReturnType() != int.class || useDuration.getParameterCount() != 2
                    || !Modifier.isPublic(state.getModifiers())
                    || state.getReturnType() != boolean.class && state.getReturnType() != Boolean.class
                    || !pure(state, concreteItem, 0, new HashSet<>())) return Optional.empty();
            MethodNode code = code(release);
            if (code == null || code.instructions.size() > MAX_INSNS || !code.tryCatchBlocks.isEmpty()) return Optional.empty();
            Flow flow = new Flow(release, state, useDuration, livingType, eventHookOwner, code);
            new Analyzer<>(flow).analyze(Type.getInternalName(release.getDeclaringClass()), code);
            if (flow.calls.size() != 1 || flow.guards.size() != 1 || flow.domain == null) return Optional.empty();
            return Optional.of(flow.domain);
        } catch (Throwable error) { fatal(error); return Optional.empty(); }
    }

    /** Independent duration getters need the same read-only check before reflective invocation. */
    public static boolean isReadOnly(Class<?> concreteItem, Method method) {
        return concreteItem != null && method != null && method.getDeclaringClass().isAssignableFrom(concreteItem)
            && pure(method, concreteItem, 0, new HashSet<>());
    }

    private static MethodNode code(Method method) {
        if (Modifier.isNative(method.getModifiers()) || Modifier.isAbstract(method.getModifiers())) return null;
        ClassNode node = CLASSES.get(method.getDeclaringClass()).orElse(null);
        if (node == null) return null;
        String descriptor = Type.getMethodDescriptor(method);
        for (MethodNode code : node.methods)
            if (code.name.equals(method.getName()) && code.desc.equals(descriptor)) return code;
        return null;
    }

    /** No speculative calls to setters, constructors, callbacks, or unknown virtual helpers. */
    private static boolean pure(Method method, Class<?> concreteItem, int depth, Set<Method> path) {
        if (depth > 4 || !path.add(method)) return false;
        try {
            MethodNode code = code(method);
            if (code == null || code.instructions.size() > MAX_PURE_INSNS || !code.tryCatchBlocks.isEmpty()) return false;
            Frame<SourceValue>[] origins = new Analyzer<>(new SourceInterpreter())
                .analyze(Type.getInternalName(method.getDeclaringClass()), code);
            for (AbstractInsnNode instruction : code.instructions) {
                int opcode = instruction.getOpcode();
                if (opcode == Opcodes.PUTFIELD || opcode == Opcodes.PUTSTATIC || opcode == Opcodes.NEW
                        || opcode == Opcodes.NEWARRAY || opcode == Opcodes.ANEWARRAY || opcode == Opcodes.MULTIANEWARRAY
                        || opcode == Opcodes.INVOKEDYNAMIC || opcode == Opcodes.ATHROW
                        || opcode == Opcodes.MONITORENTER || opcode == Opcodes.MONITOREXIT
                        || opcode >= Opcodes.IASTORE && opcode <= Opcodes.SASTORE
                        || opcode == Opcodes.TABLESWITCH || opcode == Opcodes.LOOKUPSWITCH) return false;
                if (instruction instanceof JumpInsnNode jump
                        && code.instructions.indexOf(jump.label) <= code.instructions.indexOf(jump)) return false;
                if (instruction instanceof MethodInsnNode call) {
                    if (safeRead(call)) continue;
                    Method helper = resolve(call, method.getDeclaringClass().getClassLoader());
                    if (helper == null) return false;
                    // A super call has fixed ACC_SUPER dispatch, not the concrete item's
                    // virtual override. Until that lookup is proved, never rebind it to this.
                    if (opcode == Opcodes.INVOKESPECIAL && !Modifier.isPrivate(helper.getModifiers())) return false;
                    boolean fixed = Modifier.isStatic(helper.getModifiers()) || Modifier.isPrivate(helper.getModifiers())
                        || Modifier.isFinal(helper.getModifiers()) || Modifier.isFinal(helper.getDeclaringClass().getModifiers());
                    Class<?> nextReceiver = helper.getDeclaringClass();
                    if (!fixed) {
                        Frame<SourceValue> frame = origins[code.instructions.indexOf(call)];
                        int receiver = frame == null ? -1 : frame.getStackSize() - Type.getArgumentTypes(call.desc).length - 1;
                        if (receiver < 0 || !directThis(frame.getStack(receiver))
                                || !helper.getDeclaringClass().isAssignableFrom(concreteItem)) return false;
                        helper = concreteItem.getMethod(helper.getName(), helper.getParameterTypes());
                        nextReceiver = concreteItem;
                    }
                    if (!pure(helper, nextReceiver, depth + 1, path)) return false;
                }
            }
            return true;
        } catch (Throwable error) { fatal(error); return false; }
        finally { path.remove(method); }
    }

    private static boolean directThis(SourceValue value) {
        return value.insns.size() == 1 && value.insns.iterator().next() instanceof VarInsnNode load
            && load.getOpcode() == Opcodes.ALOAD && load.var == 0;
    }

    private static boolean safeRead(MethodInsnNode call) {
        if ((call.owner.equals("java/lang/Math") || call.owner.equals("java/lang/StrictMath"))
                && Set.of("min", "max", "abs", "ceil", "floor", "round").contains(call.name)) return true;
        // Only final wrappers have a fixed implementation. Number's conversions can
        // dispatch to arbitrary user code, including getters with writes.
        if (Set.of("java/lang/Integer", "java/lang/Long", "java/lang/Float", "java/lang/Double",
                "java/lang/Short", "java/lang/Byte", "java/lang/Boolean").contains(call.owner)
                && Set.of("intValue", "longValue", "floatValue", "doubleValue", "shortValue", "byteValue", "booleanValue", "valueOf").contains(call.name)) return true;
        if (call.owner.equals("net/minecraft/world/item/ItemStack")
                && Set.of("get", "getOrDefault", "has", "getDamageValue", "isEmpty").contains(call.name)) return true;
        if (call.owner.equals("net/minecraft/world/entity/LivingEntity")
                && Set.of("getAttributeValue", "getEffect", "hasEffect").contains(call.name)) return true;
        if (call.owner.equals("net/minecraft/world/effect/MobEffectInstance")
                && Set.of("getAmplifier", "getDuration").contains(call.name)) return true;
        return Set.of("net/neoforged/neoforge/common/ModConfigSpec$ConfigValue",
                "net/neoforged/neoforge/common/ModConfigSpec$IntValue",
                "net/neoforged/neoforge/common/ModConfigSpec$DoubleValue",
                "net/neoforged/neoforge/common/ModConfigSpec$BooleanValue").contains(call.owner) && call.name.equals("get");
    }

    private static Method resolve(MethodInsnNode call, ClassLoader loader) {
        try {
            Class<?> owner = Class.forName(call.owner.replace('/', '.'), false, loader);
            for (Class<?> cursor = owner; cursor != null; cursor = cursor.getSuperclass())
                for (Method method : cursor.getDeclaredMethods())
                    if (method.getName().equals(call.name) && Type.getMethodDescriptor(method).equals(call.desc)) return method;
        } catch (Throwable error) { fatal(error); }
        return null;
    }
    private static boolean matches(MethodInsnNode call, Method selected, ClassLoader loader) {
        if (!call.name.equals(selected.getName()) || !call.desc.equals(Type.getMethodDescriptor(selected))) return false;
        Method actual = resolve(call, loader);
        if (actual == null) return false;
        if (call.getOpcode() == Opcodes.INVOKESTATIC || call.getOpcode() == Opcodes.INVOKESPECIAL)
            return actual.equals(selected);
        return actual.getDeclaringClass().isAssignableFrom(selected.getDeclaringClass())
            || actual.equals(selected);
    }
    private static boolean timed(Value value) {
        return value.kind == Kind.REMAINING || value.kind == Kind.DURATION || value.kind == Kind.RAW || value.kind == Kind.EVENT;
    }
    private static boolean sensitive(Value value) { return timed(value) || value.kind == Kind.STATE; }
    private static Value wrap(BasicValue value, Kind kind) { return value == null ? null : new Value(value.getType(), kind); }
    private static final class Value extends BasicValue {
        final Kind kind;
        Value(Type type, Kind kind) { super(type); this.kind = kind; }
        @Override public boolean equals(Object other) { return other instanceof Value value && kind == value.kind && super.equals(other); }
        @Override public int hashCode() { return 31 * super.hashCode() + kind.ordinal(); }
    }

    private static final class Flow extends Interpreter<Value> {
        private final BasicInterpreter basic = new BasicInterpreter();
        private final Method release, state, duration;
        private final Class<?> living;
        private final String hook;
        private final MethodNode code;
        private final Set<AbstractInsnNode> calls = new HashSet<>(), guards = new HashSet<>();
        private Domain domain;
        Flow(Method release, Method state, Method duration, Class<?> living, String hook, MethodNode code) {
            super(Opcodes.ASM9); this.release = release; this.state = state; this.duration = duration;
            this.living = living; this.hook = hook; this.code = code;
        }
        @Override public Value newValue(Type type) { return wrap(basic.newValue(type), Kind.OTHER); }
        @Override public Value newParameterValue(boolean instance, int local, Type type) {
            Kind kind = switch (local) { case 0 -> Kind.THIS; case 1 -> Kind.STACK; case 3 -> Kind.USER; case 4 -> Kind.REMAINING; default -> Kind.OTHER; };
            return new Value(type, kind);
        }
        @Override public Value newOperation(AbstractInsnNode node) throws AnalyzerException {
            if (node instanceof FieldInsnNode field && Set.of("tickCount", "useItemRemaining", "useItemRemainingTicks").contains(field.name))
                throw bad(node, "independent timer field");
            return wrap(basic.newOperation(node), Kind.OTHER);
        }
        @Override public Value copyOperation(AbstractInsnNode node, Value value) { return value; }
        @Override public Value unaryOperation(AbstractInsnNode node, Value value) throws AnalyzerException {
            int op = node.getOpcode();
            if (node instanceof FieldInsnNode field && Set.of("tickCount", "useItemRemaining", "useItemRemainingTicks").contains(field.name))
                throw bad(node, "independent timer field");
            if (value.kind == Kind.STATE) {
                if (!(node instanceof JumpInsnNode jump) || op != Opcodes.IFEQ && op != Opcodes.IFNE || !fullGuard(jump))
                    throw bad(node, "full-state result is not a positive release gate");
                guards.add(node);
            } else if (timed(value) && !((value.kind == Kind.RAW || value.kind == Kind.EVENT)
                    && (op == Opcodes.IFLT || op == Opcodes.IFGE))) throw bad(node, "transformed or independent time use");
            BasicValue result = basic.unaryOperation(node, value);
            return wrap(result, op == Opcodes.CHECKCAST ? value.kind : Kind.OTHER);
        }
        @Override public Value binaryOperation(AbstractInsnNode node, Value first, Value second) throws AnalyzerException {
            BasicValue result = basic.binaryOperation(node, first, second);
            if (node.getOpcode() == Opcodes.ISUB && first.kind == Kind.DURATION && second.kind == Kind.REMAINING)
                return wrap(result, Kind.RAW);
            if (sensitive(first) || sensitive(second)) throw bad(node, "elapsed arithmetic or extra charge stage");
            return wrap(result, Kind.OTHER);
        }
        @Override public Value ternaryOperation(AbstractInsnNode node, Value first, Value second, Value third) throws AnalyzerException {
            if (sensitive(first) || sensitive(second) || sensitive(third)) throw bad(node, "time stored outside the release");
            return wrap(basic.ternaryOperation(node, first, second, third), Kind.OTHER);
        }
        @Override public Value naryOperation(AbstractInsnNode node, List<? extends Value> values) throws AnalyzerException {
            BasicValue result = basic.naryOperation(node, values);
            if (node instanceof MethodInsnNode call) {
                ClassLoader loader = release.getDeclaringClass().getClassLoader();
                if (Set.of("getGameTime", "getDayTime", "getUseItemRemainingTicks").contains(call.name))
                    throw bad(node, "independent timer getter");
                if (call.getOpcode() != Opcodes.INVOKESTATIC && matches(call, duration, loader)
                        && values.size() == 3 && values.get(0).kind == Kind.THIS
                        && values.get(1).kind == Kind.STACK && values.get(2).kind == Kind.USER)
                    return wrap(result, Kind.DURATION);
                if (call.name.equals("getUseDuration") && values.size() == 2
                        && values.get(0).kind == Kind.STACK && values.get(1).kind == Kind.USER
                        && Type.getReturnType(call.desc).equals(Type.INT_TYPE)) return wrap(result, Kind.DURATION);
                if (call.name.equals("getTicksUsingItem") && call.desc.equals("()I") && values.size() == 1 && values.get(0).kind == Kind.USER)
                    return wrap(result, Kind.RAW);
                if (call.name.equals("registryAccess") && values.size() == 1 && values.get(0).kind == Kind.USER)
                    return wrap(result, Kind.REGISTRY);
                if (call.owner.equals(hook) && call.name.equals("onArrowLoose") && call.getOpcode() == Opcodes.INVOKESTATIC
                        && (values.size() == 4 || values.size() == 5) && values.get(0).kind == Kind.STACK && values.get(2).kind == Kind.USER
                        && values.get(3).kind == Kind.RAW && Type.getReturnType(call.desc).equals(Type.INT_TYPE))
                    return wrap(result, Kind.EVENT);
                if (matches(call, state, loader)) {
                    int offset = Modifier.isStatic(state.getModifiers()) ? 0 : 1;
                    if (offset == 1 && values.getFirst().kind != Kind.THIS) throw bad(node, "predicate receiver is unrelated");
                    Domain found = null;
                    Class<?>[] parameters = state.getParameterTypes();
                    for (int i = 0; i < parameters.length; i++) {
                        Value argument = values.get(i + offset);
                        if (parameters[i] == int.class) {
                            if (found != null || argument.kind != Kind.RAW && argument.kind != Kind.EVENT)
                                throw bad(node, "predicate does not consume unchanged elapsed");
                            found = argument.kind == Kind.EVENT ? Domain.ARROW_EVENT : Domain.RAW;
                        } else if (parameters[i] == release.getParameterTypes()[0]) {
                            if (argument.kind != Kind.STACK) throw bad(node, "wrong stack context");
                        } else if (living.isAssignableFrom(parameters[i])) {
                            if (argument.kind != Kind.USER) throw bad(node, "wrong holder context");
                        } else if (argument.kind != Kind.REGISTRY) throw bad(node, "unknown predicate context");
                    }
                    if (found == null || domain != null && domain != found) throw bad(node, "mixed charge domains");
                    domain = found; calls.add(node); return wrap(result, Kind.STATE);
                }
                if (call.owner.equals("java/lang/Boolean") && call.name.equals("booleanValue")
                        && call.desc.equals("()Z") && values.size() == 1 && values.getFirst().kind == Kind.STATE)
                    return wrap(result, Kind.STATE);
            }
            if (values.stream().anyMatch(ReleaseChargeLink::sensitive)) throw bad(node, "time escaped through an unknown helper");
            return wrap(result, Kind.OTHER);
        }
        @Override public void returnOperation(AbstractInsnNode node, Value value, Value expected) throws AnalyzerException {
            if (sensitive(value)) throw bad(node, "time escaped through a return");
        }
        @Override public Value merge(Value first, Value second) {
            if (first.equals(second)) return first;
            // Preserve taint on mixed control-flow paths, which will fail at any actual consumer.
            Kind kind = sensitive(first) || sensitive(second) ? Kind.REMAINING : first.kind == second.kind ? first.kind : Kind.OTHER;
            return wrap(basic.merge(new BasicValue(first.getType()), new BasicValue(second.getType())), kind);
        }
        private boolean fullGuard(JumpInsnNode jump) {
            AbstractInsnNode falsePath = jump.getOpcode() == Opcodes.IFEQ ? jump.label : jump.getNext();
            AbstractInsnNode truePath = jump.getOpcode() == Opcodes.IFEQ ? jump.getNext() : jump.label;
            return returnsImmediately(falsePath) && !returnsImmediately(truePath);
        }
        private boolean returnsImmediately(AbstractInsnNode cursor) {
            Set<AbstractInsnNode> seen = new HashSet<>();
            boolean falseValue = false;
            while (cursor != null && seen.size() < 16 && seen.add(cursor)) {
                if (cursor.getOpcode() < 0 || cursor.getOpcode() == Opcodes.NOP) { cursor = cursor.getNext(); continue; }
                if (cursor instanceof JumpInsnNode jump && jump.getOpcode() == Opcodes.GOTO) { cursor = jump.label; continue; }
                if (cursor.getOpcode() == Opcodes.ICONST_0 && !falseValue) {
                    falseValue = true;
                    cursor = cursor.getNext();
                    continue;
                }
                return falseValue ? cursor.getOpcode() == Opcodes.IRETURN : cursor.getOpcode() == Opcodes.RETURN;
            }
            return false;
        }
        private AnalyzerException bad(AbstractInsnNode node, String message) { return new AnalyzerException(node, message); }
    }
    private static void fatal(Throwable error) { if (error instanceof VirtualMachineError fatal) throw fatal; }
}
