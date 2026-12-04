package dev.conceptpowers;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.Optional;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/** Real class-file fixtures; no Minecraft or optional mod needs to be loaded. */
public final class TransparentReleaseChecks {
    private static final Class<?>[] PARAMETERS = {Object.class, Object.class, Object.class, int.class};
    private static int initialized;
    public static class NativeRelease {
        public void release(Object stack, Object level, Object holder, int remaining) { holder.toString(); }
    }
    public static class Inherited extends NativeRelease {}
    public static class Delegate extends NativeRelease {
        @Override public void release(Object stack, Object level, Object holder, int remaining) {
            super.release(stack, level, holder, remaining);
        }
    }
    public static class Delegate2 extends Delegate {
        @Override public void release(Object stack, Object level, Object holder, int remaining) {
            super.release(stack, level, holder, remaining);
        }
    }
    public static class ModifiedCounter extends NativeRelease {
        @Override public void release(Object stack, Object level, Object holder, int remaining) {
            super.release(stack, level, holder, remaining + 1);
        }
    }
    public static class Reordered extends NativeRelease {
        @Override public void release(Object stack, Object level, Object holder, int remaining) {
            super.release(level, stack, holder, remaining);
        }
    }
    public static class Timed extends NativeRelease {
        private long time;
        @Override public void release(Object stack, Object level, Object holder, int remaining) {
            time = System.nanoTime();
            super.release(stack, level, holder, remaining);
        }
    }
    public static class Conditional extends NativeRelease {
        @Override public void release(Object stack, Object level, Object holder, int remaining) {
            if (remaining > 0) super.release(stack, level, holder, remaining);
        }
    }
    public static class AfterCall extends NativeRelease {
        @Override public void release(Object stack, Object level, Object holder, int remaining) {
            super.release(stack, level, holder, remaining);
            holder.toString();
        }
    }
    public static class WithCatch extends NativeRelease {
        @Override public void release(Object stack, Object level, Object holder, int remaining) {
            try { super.release(stack, level, holder, remaining); }
            catch (IllegalStateException ignored) {}
        }
    }
    public static class Loop extends NativeRelease {
        @Override public void release(Object stack, Object level, Object holder, int remaining) {
            for (int i = 0; i < remaining; i++) super.release(stack, level, holder, remaining);
        }
    }
    public static class Synchronized extends NativeRelease {
        @Override public synchronized void release(Object stack, Object level, Object holder, int remaining) {
            super.release(stack, level, holder, remaining);
        }
    }
    public static class Static {
        public static void release(Object stack, Object level, Object holder, int remaining) {}
    }
    public abstract static class Abstract extends NativeRelease {
        @Override public abstract void release(Object stack, Object level, Object holder, int remaining);
    }
    public static class Native extends NativeRelease {
        @Override public native void release(Object stack, Object level, Object holder, int remaining);
    }
    public static class NoInitialization extends NativeRelease {
        static { initialized++; }
        @Override public void release(Object stack, Object level, Object holder, int remaining) {
            super.release(stack, level, holder, remaining);
        }
    }
    public static class Foreign {
        public void release(Object stack, Object level, Object holder, int remaining) {}
    }
    public static class MixedNative {
        public void mixed(long a, double b, float c, int d, Object[] e, boolean f) { e.toString(); }
    }
    public static class MixedDelegate extends MixedNative {
        @Override public void mixed(long a, double b, float c, int d, Object[] e, boolean f) {
            super.mixed(a, b, c, d, e, f);
        }
    }
    public static class D3 extends Delegate2 { public void release(Object a,Object b,Object c,int d) { super.release(a,b,c,d); } }
    public static class D4 extends D3 { public void release(Object a,Object b,Object c,int d) { super.release(a,b,c,d); } }
    public static class D5 extends D4 { public void release(Object a,Object b,Object c,int d) { super.release(a,b,c,d); } }
    public static class D6 extends D5 { public void release(Object a,Object b,Object c,int d) { super.release(a,b,c,d); } }
    public static class D7 extends D6 { public void release(Object a,Object b,Object c,int d) { super.release(a,b,c,d); } }
    public static class D8 extends D7 { public void release(Object a,Object b,Object c,int d) { super.release(a,b,c,d); } }
    public static class D9 extends D8 { public void release(Object a,Object b,Object c,int d) { super.release(a,b,c,d); } }

    private static Optional<Method> root(Class<?> type) {
        return TransparentRelease.rootImplementation(type, "release", PARAMETERS);
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    private static void declaredBy(Class<?> type, Class<?> expected) {
        require(root(type).map(Method::getDeclaringClass).orElse(null) == expected,
            type.getSimpleName() + " should resolve to " + expected.getSimpleName());
    }

    /** Custom loaders exercise missing resources and non-direct INVOKESPECIAL owners. */
    private static Class<?> generated(String suffix, Class<?> parent, Class<?> owner, boolean resources,
                                       boolean corruptResource) {
        String binaryName = "dev.conceptpowers.generated.Transparent" + suffix;
        String internalName = binaryName.replace('.', '/');
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null,
            Type.getInternalName(parent), null);
        String descriptor = "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;I)V";
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, "release", descriptor, null, null);
        method.visitCode();
        for (int local = 0; local <= 3; local++) method.visitVarInsn(Opcodes.ALOAD, local);
        method.visitVarInsn(Opcodes.ILOAD, 4);
        method.visitMethodInsn(Opcodes.INVOKESPECIAL, Type.getInternalName(owner), "release", descriptor, false);
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(5, 5);
        method.visitEnd();
        writer.visitEnd();
        byte[] bytes = writer.toByteArray();
        class FixtureLoader extends ClassLoader {
            private FixtureLoader() { super(TransparentReleaseChecks.class.getClassLoader()); }
            private Class<?> define() { return defineClass(binaryName, bytes, 0, bytes.length); }
            @Override public InputStream getResourceAsStream(String name) {
                if (name.equals(internalName + ".class")) return !resources ? null
                    : new ByteArrayInputStream(corruptResource ? new byte[]{0, 1, 2} : bytes);
                return super.getResourceAsStream(name);
            }
        }
        return new FixtureLoader().define();
    }

    public static void main(String[] args) {
        declaredBy(NativeRelease.class, NativeRelease.class);
        declaredBy(Inherited.class, NativeRelease.class);
        declaredBy(Delegate.class, NativeRelease.class);
        declaredBy(Delegate2.class, NativeRelease.class);
        declaredBy(D8.class, NativeRelease.class);
        require(root(D9.class).isEmpty(), "a ninth delegation must not exceed the inspection limit");
        for (Class<?> opaque : new Class<?>[]{ModifiedCounter.class, Reordered.class, Timed.class,
                Conditional.class, AfterCall.class, WithCatch.class, Loop.class}) declaredBy(opaque, opaque);
        for (Class<?> unknown : new Class<?>[]{Synchronized.class, Static.class, Abstract.class, Native.class,
                Object.class}) require(root(unknown).isEmpty(), "unsupported implementation must stay unknown");
        require(TransparentRelease.rootImplementation(MixedDelegate.class, "mixed", long.class, double.class,
                float.class, int.class, Object[].class, boolean.class).orElseThrow().getDeclaringClass() == MixedNative.class,
            "argument slots must preserve reference, integer, floating-point and two-slot values");
        declaredBy(NoInitialization.class, NativeRelease.class);
        require(initialized == 0, "inspection must never initialize an optional weapon class");
        declaredBy(generated("Ancestor", Delegate.class, NativeRelease.class, true, false), NativeRelease.class);
        declaredBy(generated("AncestorOverride", ModifiedCounter.class, NativeRelease.class, true, false), ModifiedCounter.class);
        require(root(generated("Missing", NativeRelease.class, NativeRelease.class, false, false)).isEmpty(),
            "missing class resources must retain native behavior");
        require(root(generated("Corrupt", NativeRelease.class, NativeRelease.class, true, true)).isEmpty(),
            "malformed resources must not escape the safe fallback");
        require(root(generated("Foreign", NativeRelease.class, Foreign.class, true, false)).isEmpty(),
            "an INVOKESPECIAL owner outside the real superclass chain must never be accepted");
        require(TransparentRelease.rootImplementation(null, "release", PARAMETERS).isEmpty()
            && TransparentRelease.rootImplementation(Delegate.class, null, PARAMETERS).isEmpty()
            && TransparentRelease.rootImplementation(Delegate.class, "release", (Class<?>[])null).isEmpty(),
            "invalid lookup input must remain unknown");
        System.out.println("PASS: exact superclass delegates, inherited and nested dispatch, parameter preservation, "
            + "non-transparent behavior, depth bound, optional-class initialization and bytecode failures");
    }
}
