package dev.conceptpowers;

import java.lang.reflect.Method;
import java.util.Optional;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/** Actual bytecode/dataflow fixtures, not hand-authored claims about what a method calls. */
public final class ReleaseChargeLinkChecks {
    public static class Stack {
        public int ticks = 40;
        public int getUseDuration(User user) { return 72000; }
    }
    public static class Level { public long getGameTime() { return 40; } }
    public static class User {
        public int haste;
        public int getTicksUsingItem() { return 40; }
        public Registry registryAccess() { return new Registry(); }
    }
    public static final class Player extends User {}
    public static final class Registry { public int modifier; }
    public static class Hooks {
        public static int onArrowLoose(Stack stack, Level level, User user, int charge, boolean ammo) { return charge; }
    }
    public static class Bow {
        public int shots;
        public int getUseDuration(Stack stack, User user) { return 72000; }
        public boolean isFullyCharged(int elapsed) { return elapsed >= 40; }
        public void releaseUsing(Stack stack, Level level, User user, int remaining) { shoot(); }
        public void shoot() { shots++; }
        public void hint() { shots += 0; }
    }
    public static final class Raw extends Bow {
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            int elapsed = getUseDuration(stack, user) - remaining;
            if (!isFullyCharged(elapsed)) return;
            shoot();
        }
    }
    public static final class ViaStack extends Bow {
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            if (!isFullyCharged(stack.getUseDuration(user) - remaining)) return;
            shoot();
        }
    }
    public static final class ViaUser extends Bow {
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            if (!isFullyCharged(user.getTicksUsingItem())) return;
            shoot();
        }
    }
    public static final class ArrowEvent extends Bow {
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            int elapsed = getUseDuration(stack, user) - remaining;
            elapsed = Hooks.onArrowLoose(stack, level, user, elapsed, true);
            if (elapsed < 0) return;
            if (!isFullyCharged(elapsed)) return;
            shoot();
        }
    }
    public static final class Contextual extends Bow {
        public boolean isChargeComplete(int elapsed, Stack stack, Player user, Registry registry) {
            return elapsed >= stack.ticks - user.haste + registry.modifier;
        }
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            if (!(user instanceof Player player)) return;
            int elapsed = getUseDuration(stack, user) - remaining;
            if (!isChargeComplete(elapsed, stack, player, user.registryAccess())) return;
            shoot();
        }
    }
    public static final class StaticState extends Bow {
        public static boolean isChargeComplete(Stack stack, int elapsed) { return elapsed >= stack.ticks; }
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            if (!isChargeComplete(stack, getUseDuration(stack, user) - remaining)) return;
            shoot();
        }
    }
    public static final class Boxed extends Bow {
        public Boolean isChargeComplete(int elapsed) { return elapsed >= 40; }
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            if (!isChargeComplete(getUseDuration(stack, user) - remaining)) return;
            shoot();
        }
    }
    public static class Getter extends Bow {
        public int threshold = 40;
        public int getFullDrawTicks() { return threshold; }
        @Override public boolean isFullyCharged(int elapsed) { return elapsed >= getFullDrawTicks(); }
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            if (!isFullyCharged(getUseDuration(stack, user) - remaining)) return;
            shoot();
        }
    }
    public static final class ImpureGetterOverride extends Getter {
        @Override public int getFullDrawTicks() { return threshold++; }
    }
    public static final class PureGetterOverride extends Getter {
        @Override public int getFullDrawTicks() { return threshold * 2; }
    }
    public static class ImpureSuperGetter extends Getter {
        @Override public int getFullDrawTicks() { return threshold++; }
    }
    public static final class HiddenSuperMutation extends ImpureSuperGetter {
        @Override public int getFullDrawTicks() { return threshold; }
        @Override public boolean isFullyCharged(int elapsed) { return elapsed >= super.getFullDrawTicks(); }
    }
    public static final class CountingNumber extends Number {
        static int reads;
        @Override public int intValue() { reads++; return 40; }
        @Override public long longValue() { return 40; }
        @Override public float floatValue() { return 40; }
        @Override public double doubleValue() { return 40; }
    }
    public static final class NumberGetter extends Getter {
        private final Number fullDrawTicks = new CountingNumber();
        @Override public int getFullDrawTicks() { return fullDrawTicks.intValue(); }
    }
    public static final class FinalWrapperGetter extends Getter {
        private final Integer fullDrawTicks = 40;
        @Override public int getFullDrawTicks() { return fullDrawTicks.intValue(); }
    }
    public static final class UIOnly extends Bow {}
    public static final class UIHint extends Bow {
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            if (isFullyCharged(getUseDuration(stack, user) - remaining)) hint();
            shoot();
        }
    }
    public static final class Unused extends Bow {
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            isFullyCharged(getUseDuration(stack, user) - remaining);
            shoot();
        }
    }
    public static final class WrongDirection extends Bow {
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            if (isFullyCharged(getUseDuration(stack, user) - remaining)) return;
            shoot();
        }
    }
    public static final class ChangedTime extends Bow {
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            if (!isFullyCharged((getUseDuration(stack, user) - remaining) * 2)) return;
            shoot();
        }
    }
    public static final class WrongTime extends Bow {
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            if (!isFullyCharged(remaining)) return;
            shoot();
        }
    }
    public static final class TwoStages extends Bow {
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            int elapsed = getUseDuration(stack, user) - remaining;
            if (elapsed < 80) return;
            if (!isFullyCharged(elapsed)) return;
            shoot();
        }
    }
    public static final class MultipleCalls extends Bow {
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            int elapsed = getUseDuration(stack, user) - remaining;
            if (!isFullyCharged(elapsed)) return;
            if (!isFullyCharged(elapsed)) return;
            shoot();
        }
    }
    public static final class IndependentClock extends Bow {
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            if (level.getGameTime() < 80) return;
            if (!isFullyCharged(getUseDuration(stack, user) - remaining)) return;
            shoot();
        }
    }
    public static final class EscapesTime extends Bow {
        public void stash(int elapsed) { shots = elapsed; }
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            int elapsed = getUseDuration(stack, user) - remaining;
            stash(elapsed);
            if (!isFullyCharged(elapsed)) return;
            shoot();
        }
    }
    public static final class Mutates extends Bow {
        @Override public boolean isFullyCharged(int elapsed) { shots++; return elapsed >= 40; }
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            if (!isFullyCharged(getUseDuration(stack, user) - remaining)) return;
            shoot();
        }
    }
    public static final class WrongContext extends Bow {
        public boolean isChargeComplete(int elapsed, Stack stack) { return elapsed >= stack.ticks; }
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            if (!isChargeComplete(getUseDuration(stack, user) - remaining, new Stack())) return;
            shoot();
        }
    }
    public static final class UnknownHelper extends Bow {
        public boolean external(int elapsed) { return elapsed >= 40; }
        @Override public boolean isFullyCharged(int elapsed) { return new Bow().isFullyCharged(elapsed); }
        @Override public void releaseUsing(Stack stack, Level level, User user, int remaining) {
            if (!isFullyCharged(getUseDuration(stack, user) - remaining)) return;
            shoot();
        }
    }

    private static Optional<ReleaseChargeLink.Domain> inspect(Class<?> concrete, String state, Class<?>... parameters) throws Exception {
        Method release = concrete.getMethod("releaseUsing", Stack.class, Level.class, User.class, int.class);
        return ReleaseChargeLink.inspect(concrete, release, concrete.getMethod(state, parameters),
            concrete.getMethod("getUseDuration", Stack.class, User.class), User.class, Type.getInternalName(Hooks.class));
    }
    private static Optional<ReleaseChargeLink.Domain> inspect(Class<?> type) throws Exception {
        return inspect(type, "isFullyCharged", int.class);
    }
    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }

    public static void main(String[] args) throws Exception {
        for (Class<?> accepted : new Class<?>[]{Raw.class, ViaStack.class, ViaUser.class, Getter.class, PureGetterOverride.class, FinalWrapperGetter.class})
            require(inspect(accepted).orElseThrow() == ReleaseChargeLink.Domain.RAW, "native linkage: " + accepted.getSimpleName());
        require(inspect(ArrowEvent.class).orElseThrow() == ReleaseChargeLink.Domain.ARROW_EVENT,
            "an event-derived charge must restore at ArrowLoose, not at Stop");
        require(inspect(Contextual.class, "isChargeComplete", int.class, Stack.class, Player.class, Registry.class).isPresent(),
            "actual stack, cast holder and holder registry must remain bound to the release");
        require(inspect(StaticState.class, "isChargeComplete", Stack.class, int.class).isPresent(), "static predicates can be actual release gates");
        require(inspect(Boxed.class, "isChargeComplete", int.class).isPresent(), "Boolean unboxing must retain the actual predicate result");
        for (Class<?> rejected : new Class<?>[]{UIOnly.class, UIHint.class, Unused.class, WrongDirection.class,
                ChangedTime.class, WrongTime.class, TwoStages.class, MultipleCalls.class, IndependentClock.class,
                EscapesTime.class, Mutates.class, UnknownHelper.class, ImpureGetterOverride.class,
                HiddenSuperMutation.class, NumberGetter.class})
            require(inspect(rejected).isEmpty(), "unproven or unsafe release must remain native: " + rejected.getSimpleName());
        require(inspect(WrongContext.class, "isChargeComplete", int.class, Stack.class).isEmpty(),
            "a predicate called on a fabricated stack does not describe the equipped weapon");
        require(ReleaseChargeLink.isReadOnly(Getter.class, Getter.class.getMethod("getFullDrawTicks")), "read-only duration query is allowed");
        require(!ReleaseChargeLink.isReadOnly(ImpureGetterOverride.class, ImpureGetterOverride.class.getMethod("getFullDrawTicks")),
            "a duration query with writes must never be probed");
        require(!ReleaseChargeLink.isReadOnly(HiddenSuperMutation.class, HiddenSuperMutation.class.getMethod("isFullyCharged", int.class)),
            "super dispatch must not be rebound to the child's pure override");
        require(!ReleaseChargeLink.isReadOnly(NumberGetter.class, NumberGetter.class.getMethod("getFullDrawTicks")),
            "abstract Number conversion must not authorize a possibly mutating override");
        require(ReleaseChargeLink.isReadOnly(FinalWrapperGetter.class, FinalWrapperGetter.class.getMethod("getFullDrawTicks")),
            "a final wrapper conversion retains its fixed read-only implementation");
        require(CountingNumber.reads == 0, "verification must never execute the candidate numeric conversion");
        require(inspect(resourceLessClass()).isEmpty(), "missing class bytes cannot become guessed authority");
        System.out.println("PASS: direct native/event charge linkage, full-state release gate, contextual arguments, virtual/super getter purity, final-wrapper reads, unused/UI helpers, altered counters, extra stages, clock sources and unavailable bytecode");
    }

    private static Class<?> resourceLessClass() {
        String name = "dev/conceptpowers/UnresourcedChargeFixture";
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, name, null, Type.getInternalName(Bow.class), null);
        var constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode(); constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, Type.getInternalName(Bow.class), "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN); constructor.visitMaxs(1, 1); constructor.visitEnd();
        String descriptor = Type.getMethodDescriptor(Type.VOID_TYPE, Type.getType(Stack.class), Type.getType(Level.class), Type.getType(User.class), Type.INT_TYPE);
        var release = writer.visitMethod(Opcodes.ACC_PUBLIC, "releaseUsing", descriptor, null, null);
        release.visitCode(); release.visitInsn(Opcodes.RETURN); release.visitMaxs(0, 5); release.visitEnd(); writer.visitEnd();
        byte[] bytes = writer.toByteArray();
        class HiddenLoader extends ClassLoader {
            HiddenLoader() { super(ReleaseChargeLinkChecks.class.getClassLoader()); }
            Class<?> define() { return defineClass(name.replace('/', '.'), bytes, 0, bytes.length); }
        }
        return new HiddenLoader().define();
    }
}
