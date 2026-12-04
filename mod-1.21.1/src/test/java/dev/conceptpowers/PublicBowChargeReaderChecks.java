package dev.conceptpowers;

/** Real reflective signatures and holder-dependent results, with no Minecraft runtime needed. */
public final class PublicBowChargeReaderChecks {
    public record Stack(int baseTicks) {}
    public static class Living { final int haste; Living(int haste) { this.haste = haste; } }
    public static final class Player extends Living { Player(int haste) { super(haste); } }
    public static class Contextual {
        public int getFullDrawTicks() { return 80; }
        public int getFullDrawTicks(Stack stack, Living user) { return stack.baseTicks - user.haste; }
        public boolean isFullyDrawn(int elapsed, Living user, Stack stack) {
            return elapsed >= stack.baseTicks - user.haste;
        }
    }
    public interface Lookup { int modifier(); }
    public record Registry(int modifier) implements Lookup {}
    public static final class RegistryAware {
        public int getChargeTicks(Stack stack, Lookup registry) { return stack.baseTicks - registry.modifier(); }
        public boolean isFullyCharged(Stack stack, Living user, Lookup registry, int elapsed) {
            return elapsed >= stack.baseTicks - user.haste - registry.modifier();
        }
    }
    public static final class DuplicateRegistry {
        public int getChargeTicks(Lookup one, Registry two) { return 20; }
        public boolean isFullyCharged(Lookup one, Registry two, int elapsed) { return elapsed >= 20; }
    }
    public static final class PlayerSpecific {
        public int getFullChargeTicks(Stack stack, Living user) { return 99; }
        public int getFullChargeTicks(Stack stack, Player user) { return stack.baseTicks - user.haste; }
    }
    public static final class StaticApi {
        public static short getChargeDurationTicks(Stack stack) { return (short)stack.baseTicks; }
        public static boolean isChargeComplete(Stack stack, int elapsed) { return elapsed >= stack.baseTicks; }
    }
    public static final class ElapsedOnly {
        public boolean isFullyCharged(int elapsed) { return elapsed >= 35; }
    }
    public static final class TwoStage {
        public int getFullDrawTicks() { return 20; } // First-stage duration, not final charge.
        public boolean isFullyCharged(int elapsed) { return elapsed >= 40; }
    }
    public static final class IndependentComponent {
        private boolean charged;
        public boolean isFullyCharged(int elapsed) { return charged; }
    }
    public static final class ChangingAttribute {
        private int requiredTicks = 40;
        public int getFullDrawTicks() { return requiredTicks; }
        public boolean isFullyDrawn(int elapsed) { return elapsed >= requiredTicks; }
    }
    public static final class Ambiguous {
        public int getFullDrawTicks(Stack stack) { return 30; }
        public int getFullChargeTicks(Stack stack) { return 60; }
    }
    public static final class AmbiguousState {
        public boolean isFullyDrawn(Stack stack, int elapsed) { return elapsed >= 10; }
        public boolean isFullyCharged(int elapsed, Stack stack) { return elapsed >= 50; }
    }
    public static final class Misleading {
        public int getUseDuration(Stack stack, Living user) { return 72000; }
        public float getPowerForTime(int elapsed) { return Math.min(1, elapsed / 20F); }
        public boolean isFullyCharged(Stack stack) { return true; }
        public double getFullDrawTicks() { return Double.NaN; }
        public int getFullChargeTicks(Object stack) { return 20; }
        public boolean isFullyDrawn(int first, int second) { return true; }
    }
    public static final class InvalidValues {
        public long getFullDrawTicks(Stack stack) { return stack.baseTicks == 1 ? Long.MAX_VALUE : stack.baseTicks; }
        public Boolean isFullyDrawn(Stack stack, int elapsed) { return null; }
    }
    public static final class Throwing {
        public int getFullDrawTicks(Stack stack) { throw new IllegalStateException("optional mod failed"); }
        public boolean isFullyDrawn(int elapsed) { throw new NoClassDefFoundError("optional dependency"); }
    }
    public static final class Fatal {
        public int getFullDrawTicks() { throw new OutOfMemoryError("synthetic check"); }
    }
    private static final class PrivateClass {
        public int getFullDrawTicks() { return 20; }
    }
    public static final class WrongParameters {
        public int getFullDrawTicks(Stack first, Stack second) { return 20; }
        public boolean isFullyDrawn(Stack stack, Living living, Player player, int elapsed) { return true; }
        public int isFullyCharged(int elapsed) { return 1; }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static PublicBowChargeReader.Reader reader(Class<?> type) {
        return PublicBowChargeReader.inspect(type, Stack.class, Living.class, Player.class).orElseThrow();
    }

    public static void main(String[] args) {
        Stack stack = new Stack(40);
        Player slow = new Player(0), fast = new Player(10);
        Contextual item = new Contextual();
        var contextual = reader(Contextual.class);
        require(contextual.hasDuration() && contextual.hasState(), "discover duration and state independently");
        require(contextual.duration(item, stack, slow) == 40 && contextual.duration(item, stack, fast) == 30,
            "read the actual holder and stack rather than caching a class-wide threshold");
        require(contextual.state(item, stack, slow, 39) == 0 && contextual.state(item, stack, slow, 40) == 1,
            "bind elapsed, holder and stack in the API's declared order");
        require(contextual.duration(item, new Stack(55), slow) == 55,
            "a different item stack retains its own full draw duration");

        var registryReader = PublicBowChargeReader.inspect(RegistryAware.class, Stack.class,
            Living.class, Player.class, Lookup.class, Registry.class).orElseThrow();
        RegistryAware registryItem = new RegistryAware();
        require(registryReader.duration(registryItem, stack, slow, new Registry(5)) == 35
                && registryReader.state(registryItem, stack, fast, new Registry(5), 24) == 0
                && registryReader.state(registryItem, stack, fast, new Registry(5), 25) == 1,
            "bind the current registry provider alongside the actual stack, holder and elapsed counter");
        require(registryReader.stateMethod() != null && registryReader.durationMethod() != null,
            "release linkage can inspect the exact methods selected by discovery");
        require(registryReader.duration(registryItem, stack, slow) == -1
                && registryReader.state(registryItem, stack, slow, new Object(), 40) == -1,
            "missing or mismatched registry context must remain unknown rather than invoke a wrong API");
        require(PublicBowChargeReader.inspect(RegistryAware.class, Stack.class, Living.class, Player.class).isEmpty()
                && PublicBowChargeReader.inspect(DuplicateRegistry.class, Stack.class, Living.class, Player.class,
                    Lookup.class, Registry.class).isEmpty(),
            "unknown context types and duplicate provider parameters must not be guessed");

        var specific = reader(PlayerSpecific.class);
        require(specific.duration(new PlayerSpecific(), stack, fast) == 30,
            "prefer the more specific holder overload when both supply the same context");
        require(specific.duration(new PlayerSpecific(), stack, new Living(1)) == -1,
            "a holder incompatible with the selected signature must not be guessed or cast");

        var statics = reader(StaticApi.class);
        require(statics.duration(null, stack, slow) == 40 && statics.state(null, stack, slow, 40) == 1,
            "public static APIs need no receiver and integer primitive widths are supported");
        var elapsed = reader(ElapsedOnly.class);
        require(!elapsed.hasDuration() && elapsed.hasState() && elapsed.duration(new ElapsedOnly(), stack, slow) == -1,
            "a state-only API never fabricates a duration");
        require(elapsed.state(new ElapsedOnly(), stack, slow, 34) == 0
            && elapsed.state(new ElapsedOnly(), stack, slow, 35) == 1,
            "read a state function with only the explicit elapsed argument");

        TwoStage stagedItem = new TwoStage();
        var stagedReader = reader(TwoStage.class);
        require(stagedReader.duration(stagedItem, stack, slow) == 20
            && !ChargeObservation.boundaryMatches(at -> stagedReader.state(stagedItem, stack, slow, at), 20),
            "a declared first-stage duration must fail validation against the actual final-state API");
        ChargeObservation stagedObservation = new ChargeObservation();
        int learnedTransitions = 0;
        for (int tick = 0; tick <= 100; tick++)
            if (stagedObservation.observe(tick, stagedReader.state(stagedItem, stack, slow, tick))) learnedTransitions++;
        require(learnedTransitions == 1 && stagedObservation.fullTicks() == 40,
            "observe the actual full stage at 40 ticks even when the player keeps holding until 100");
        for (int candidate = 1; candidate <= 100; candidate++)
            require(ChargeObservation.boundaryMatches(at -> stagedReader.state(stagedItem, stack, slow, at), candidate)
                == (candidate == 40), "only the final 40-tick boundary may be accepted, not an earlier stage or later release");

        IndependentComponent independentItem = new IndependentComponent();
        var independentReader = reader(IndependentComponent.class);
        ChargeObservation independentObservation = new ChargeObservation();
        for (int tick = 0; tick <= 100; tick++) {
            independentItem.charged = tick >= 40;
            independentObservation.observe(tick, independentReader.state(independentItem, stack, slow, tick));
        }
        require(independentObservation.fullTicks() == 40,
            "natural observation alone can see a component transition that merely happens at tick 40");
        require(!ChargeObservation.boundaryMatches(
                at -> independentReader.state(independentItem, stack, slow, at), independentObservation.fullTicks()),
            "a component-only state ignoring elapsed must never authorize native-timer restoration");

        ChangingAttribute changingItem = new ChangingAttribute();
        var changingReader = reader(ChangingAttribute.class);
        ChargeObservation changingObservation = new ChargeObservation();
        for (int tick = 0; tick <= 40; tick++)
            changingObservation.observe(tick, changingReader.state(changingItem, stack, slow, tick));
        int previousBoundary = changingObservation.fullTicks();
        require(previousBoundary == 40 && ChargeObservation.boundaryMatches(
            at -> changingReader.state(changingItem, stack, slow, at), previousBoundary), "the original rule validates at 40");
        changingItem.requiredTicks = 30;
        require(changingReader.duration(changingItem, stack, slow) == 30
            && !ChargeObservation.boundaryMatches(at -> changingReader.state(changingItem, stack, slow, at), previousBoundary),
            "an attribute change must invalidate the old boundary without a class-wide cached duration");
        changingObservation.reset();
        for (int tick = 0; tick <= 30; tick++)
            changingObservation.observe(tick, changingReader.state(changingItem, stack, slow, tick));
        require(changingObservation.fullTicks() == 30 && ChargeObservation.boundaryMatches(
            at -> changingReader.state(changingItem, stack, slow, at), changingObservation.fullTicks()),
            "fresh natural preparation must learn and validate the changed 30-tick rule");

        for (Class<?> rejected : new Class<?>[]{Ambiguous.class, AmbiguousState.class, Misleading.class,
                PrivateClass.class, WrongParameters.class, Object.class})
            require(PublicBowChargeReader.inspect(rejected, Stack.class, Living.class, Player.class).isEmpty(),
                "unsupported or ambiguous signatures must remain unknown: " + rejected.getSimpleName());

        var invalid = reader(InvalidValues.class);
        for (int ticks : new int[]{-3, 0, 1}) require(invalid.duration(new InvalidValues(), new Stack(ticks), slow) == -1,
            "negative, zero and overflowing duration values must be rejected");
        require(invalid.state(new InvalidValues(), stack, slow, 40) == -1,
            "null Boolean is unknown, not a full charge");
        require(contextual.state(item, stack, slow, -1) == -1 && contextual.duration(item, null, slow) == -1
            && contextual.duration(new Object(), stack, slow) == -1,
            "invalid inputs must retain native behavior without invoking a mismatched API");
        var throwing = reader(Throwing.class);
        require(throwing.duration(new Throwing(), stack, slow) == -1
            && throwing.state(new Throwing(), stack, slow, 40) == -1,
            "ordinary optional-method and linkage failures return unknown");
        boolean fatalPropagated = false;
        try { reader(Fatal.class).duration(new Fatal(), stack, slow); }
        catch (OutOfMemoryError expected) { fatalPropagated = true; }
        require(fatalPropagated, "virtual-machine errors must not be swallowed");
        System.out.println("PASS: public charge API signatures, holder/stack context, overload ambiguity, final-stage observation, independent-component rejection, changed attributes and safe failure");
    }
}
