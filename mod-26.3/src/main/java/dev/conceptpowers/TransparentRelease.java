package dev.conceptpowers;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Optional;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * Recognizes only a literal, argument-preserving {@code return super.method(...)} override.
 * This is not a general bytecode evaluator: any work around the parent call makes the method
 * an opaque implementation. No optional class is initialized and no method is invoked.
 */
public final class TransparentRelease {
    private static final int MAX_DELEGATES = 8;
    private TransparentRelease() {}

    /**
     * Returns the first non-transparent public declaration, or unknown when bytecode cannot be
     * inspected safely. Callers must still recognize that declaration's actual weapon rule.
     * A readable custom implementation is returned as itself, never assumed to be vanilla.
     * Class resources describe the available class file; this does not prove that another mod
     * has not subsequently transformed a method's behavior.
     */
    public static Optional<Method> rootImplementation(Class<?> concrete, String methodName,
                                                      Class<?>... parameters) {
        if (concrete == null || methodName == null || parameters == null) return Optional.empty();
        try {
            Method method = concrete.getMethod(methodName, parameters);
            for (int depth = 0; depth <= MAX_DELEGATES; depth++) {
                if (!supported(method)) return Optional.empty();
                Body body = read(method);
                if (body == null) return Optional.empty();
                if (!body.transparent()) return Optional.of(method);
                if (depth == MAX_DELEGATES) return Optional.empty();
                Method parent = parentImplementation(method, body.owner);
                if (parent == null) return Optional.empty();
                method = parent;
            }
        } catch (Throwable error) {
            if (error instanceof VirtualMachineError fatal) throw fatal;
        }
        return Optional.empty();
    }

    private static boolean supported(Method method) {
        int flags = method.getModifiers();
        return Modifier.isPublic(flags) && !Modifier.isStatic(flags) && !Modifier.isAbstract(flags)
            && !Modifier.isNative(flags) && !Modifier.isSynchronized(flags)
            && !method.isBridge() && !method.isSynthetic() && !method.getDeclaringClass().isInterface()
            && method.getReturnType() == boolean.class;
    }

    private static Body read(Method method) throws Exception {
        Class<?> declaring = method.getDeclaringClass();
        String name = Type.getInternalName(declaring), descriptor = Type.getMethodDescriptor(method);
        try (InputStream input = declaring.getResourceAsStream("/" + name + ".class")) {
            if (input == null) return null;
            ClassReader reader = new ClassReader(input);
            Class<?> parent = declaring.getSuperclass();
            if (!name.equals(reader.getClassName()) || (reader.getAccess() & Opcodes.ACC_SUPER) == 0 || parent == null
                || !Type.getInternalName(parent).equals(reader.getSuperName())) return null;
            Body[] found = new Body[1];
            reader.accept(new ClassVisitor(Opcodes.ASM9) {
                @Override public MethodVisitor visitMethod(int access, String candidate, String desc,
                                                           String signature, String[] exceptions) {
                    if (!candidate.equals(method.getName()) || !descriptor.equals(desc)) return null;
                    if (found[0] != null) throw new IllegalArgumentException("Duplicate method");
                    // Reject hidden implicit behavior even if the visible instructions look simple.
                    int relevant = Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT
                        | Opcodes.ACC_NATIVE | Opcodes.ACC_SYNCHRONIZED | Opcodes.ACC_BRIDGE | Opcodes.ACC_SYNTHETIC;
                    if ((access & relevant) != Opcodes.ACC_PUBLIC)
                        throw new IllegalArgumentException("Unsupported method flags");
                    return found[0] = new Body(method.getName(), descriptor);
                }
            }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return found[0] != null && found[0].hasCode ? found[0] : null;
        }
    }

    private static Method parentImplementation(Method current, String owner) throws ReflectiveOperationException {
        Class<?> directParent = current.getDeclaringClass().getSuperclass(), namedParent = directParent;
        while (namedParent != null && !Type.getInternalName(namedParent).equals(owner))
            namedParent = namedParent.getSuperclass();
        if (namedParent == null) return null;
        Method resolved = namedParent.getMethod(current.getName(), current.getParameterTypes());
        // INVOKESPECIAL with ACC_SUPER starts selection at the direct superclass, even when its
        // symbolic owner names a more distant ancestor. Reflection supplies the same public rule.
        Method selected = directParent.getMethod(current.getName(), current.getParameterTypes());
        if (!supported(resolved) || !supported(selected)
            || !resolved.getDeclaringClass().isAssignableFrom(selected.getDeclaringClass())) return null;
        return selected;
    }

    private static final class Body extends MethodVisitor {
        private final String name, descriptor;
        private final Type[] arguments;
        private int instruction, local = 1;
        private boolean exact = true, hasCode;
        private String owner;

        private Body(String name, String descriptor) {
            super(Opcodes.ASM9);
            this.name = name;
            this.descriptor = descriptor;
            arguments = Type.getArgumentTypes(descriptor);
        }
        @Override public void visitCode() { hasCode = true; }
        @Override public void visitVarInsn(int opcode, int var) {
            if (instruction == 0) exact &= opcode == Opcodes.ALOAD && var == 0;
            else if (instruction <= arguments.length) {
                Type argument = arguments[instruction - 1];
                exact &= opcode == argument.getOpcode(Opcodes.ILOAD) && var == local;
                local += argument.getSize();
            } else exact = false;
            instruction++;
        }
        @Override public void visitMethodInsn(int opcode, String owner, String name, String descriptor,
                                              boolean isInterface) {
            exact &= instruction == arguments.length + 1 && opcode == Opcodes.INVOKESPECIAL
                && !isInterface && this.name.equals(name) && this.descriptor.equals(descriptor);
            this.owner = owner;
            instruction++;
        }
        @Override public void visitInsn(int opcode) {
            exact &= instruction == arguments.length + 2 && opcode == Opcodes.IRETURN;
            instruction++;
        }
        @Override public void visitIntInsn(int opcode, int operand) { exact = false; }
        @Override public void visitTypeInsn(int opcode, String type) { exact = false; }
        @Override public void visitFieldInsn(int opcode, String owner, String name, String descriptor) { exact = false; }
        @Override public void visitInvokeDynamicInsn(String name, String descriptor, org.objectweb.asm.Handle handle,
                                                     Object... arguments) { exact = false; }
        @Override public void visitJumpInsn(int opcode, org.objectweb.asm.Label label) { exact = false; }
        @Override public void visitLdcInsn(Object value) { exact = false; }
        @Override public void visitIincInsn(int var, int increment) { exact = false; }
        @Override public void visitTableSwitchInsn(int min, int max, org.objectweb.asm.Label fallback,
                                                  org.objectweb.asm.Label... labels) { exact = false; }
        @Override public void visitLookupSwitchInsn(org.objectweb.asm.Label fallback, int[] keys,
                                                   org.objectweb.asm.Label[] labels) { exact = false; }
        @Override public void visitMultiANewArrayInsn(String descriptor, int dimensions) { exact = false; }
        @Override public void visitTryCatchBlock(org.objectweb.asm.Label start, org.objectweb.asm.Label end,
                                                 org.objectweb.asm.Label handler, String type) { exact = false; }
        private boolean transparent() {
            return hasCode && exact && instruction == arguments.length + 3 && owner != null;
        }
    }
}
