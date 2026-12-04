package dev.conceptpowers;

import java.util.function.IntUnaryOperator;

/** Headless checks for natural full-charge observation and conservative fallback. */
public final class ChargeObservationChecks {
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static IntUnaryOperator threshold(int full) {
        return elapsed -> elapsed >= full ? 1 : 0;
    }

    private static void remainsUnknown(ChargeObservation observation, String message) {
        for (int tick = 50; tick <= 100; tick++) observation.observe(tick, tick >= 60 ? 1 : 0);
        require(observation.fullTicks() == -1, message);
    }

    public static void main(String[] args) {
        ChargeObservation longHold = new ChargeObservation();
        int discoveries = 0;
        for (int tick = 0; tick <= 100; tick++) {
            if (longHold.observe(tick, threshold(40).applyAsInt(tick))) {
                discoveries++;
                require(tick == 40, "the first full tick, not the release tick, must identify preparation");
            }
        }
        require(discoveries == 1 && longHold.fullTicks() == 40,
            "holding a 40-tick bow until tick 100 must still record exactly 40");
        require(!longHold.observe(100, 1), "a repeated full sample must not report another discovery");

        ChargeObservation partial = new ChargeObservation();
        for (int tick = 0; tick < 40; tick++) require(!partial.observe(tick, 0), "partial draw must not learn");
        require(partial.fullTicks() == -1, "release at tick 39 cannot establish full preparation");
        partial.reset();
        require(!partial.observe(0, 0) && partial.fullTicks() == -1,
            "a new use must not combine observations from an earlier short draw");

        ChargeObservation alreadyFull = new ChargeObservation();
        require(!alreadyFull.observe(40, 1), "a first sample already full has no transition evidence");
        remainsUnknown(alreadyFull, "an already-full initial sample must fail closed for the whole use");

        ChargeObservation duplicates = new ChargeObservation();
        for (int tick = 0; tick < 40; tick++) {
            require(!duplicates.observe(tick, 0), "unprepared duplicate sequence must not learn");
            require(!duplicates.observe(tick, 0), "duplicate tick/state should be idempotent");
        }
        require(duplicates.observe(40, 1) && duplicates.fullTicks() == 40,
            "identical duplicate samples must not prevent a valid adjacent transition");

        ChargeObservation conflicting = new ChargeObservation();
        conflicting.observe(0, 0);
        conflicting.observe(0, 1);
        remainsUnknown(conflicting, "two different states at the same elapsed tick are ambiguous");

        ChargeObservation gap = new ChargeObservation();
        gap.observe(0, 0);
        gap.observe(2, 0);
        gap.observe(3, 1);
        remainsUnknown(gap, "missed ticks must invalidate the use even before the observed transition");

        ChargeObservation backwards = new ChargeObservation();
        backwards.observe(0, 0);
        backwards.observe(1, 0);
        backwards.observe(0, 0);
        remainsUnknown(backwards, "a native counter moving backwards must invalidate observation");

        ChargeObservation unknown = new ChargeObservation();
        unknown.observe(0, 0);
        unknown.observe(1, -1);
        remainsUnknown(unknown, "unknown native state must not be treated as not-full");
        unknown.reset();
        unknown.observe(0, 0);
        require(unknown.observe(1, 1) && unknown.fullTicks() == 1,
            "reset must allow a new complete one-tick preparation");
        require(partial.fullTicks() == -1 && longHold.fullTicks() == 40,
            "observations of different users or weapons must remain isolated");

        require(ChargeObservation.boundaryMatches(threshold(40), 40), "unchanged native boundary should validate");
        require(!ChargeObservation.boundaryMatches(threshold(50), 40), "slower current native preparation rejects the old threshold");
        require(!ChargeObservation.boundaryMatches(threshold(30), 40), "faster current native preparation rejects the old threshold");
        require(!ChargeObservation.boundaryMatches(elapsed -> -1, 40), "unknown boundaries must be rejected");
        require(!ChargeObservation.boundaryMatches(elapsed -> 1, 40), "already-full at zero is not an elapsed preparation rule");
        require(ChargeObservation.boundaryMatches(threshold(1), 1), "a native one-tick boundary is valid");

        require(ChargeObservation.validDuration(1, 1), "minimum positive native duration is valid");
        require(ChargeObservation.validDuration(40, 72_000), "full duration may be shorter than maximum use");
        require(ChargeObservation.validDuration(72_000, 72_000), "bounded maximum is inclusive");
        for (int duration : new int[] {-1, 0, 72_001, Integer.MAX_VALUE})
            require(!ChargeObservation.validDuration(duration, Integer.MAX_VALUE), "invalid duration accepted: " + duration);
        require(!ChargeObservation.validDuration(40, 39), "full time cannot exceed the weapon's maximum use");
        require(!ChargeObservation.validDuration(1, 0), "zero maximum use is not a chargeable weapon");
        require(!ChargeObservation.boundaryMatches(threshold(1), -1)
                && !ChargeObservation.boundaryMatches(threshold(1), Integer.MAX_VALUE),
            "invalid learned boundaries must be rejected without arithmetic overflow");

        verifiedIntervals();
        System.out.println("PASS: strict adjacent observations; verified skipped/paused counters; bounded monotonic intervals; changed, unknown and ambiguous rules; first-full evidence, long holds, isolation and native boundaries");
    }

    private static void verifiedIntervals() {
        ChargeObservation accelerated = new ChargeObservation();
        require(!accelerated.observe(18, 0, threshold(20)), "a partial first sample cannot establish preparation");
        require(accelerated.observe(24, 1, threshold(20)) && accelerated.fullTicks() == 20,
            "a native jump from 18 to 24 must find the real 20-tick threshold, not the sampled 24");
        require(!accelerated.observe(100, 1, threshold(20)) && accelerated.fullTicks() == 20,
            "holding the accelerated bow longer cannot replace its learned threshold");

        ChargeObservation custom = new ChargeObservation();
        custom.observe(10, 0, threshold(37));
        require(!custom.observe(20, 0, threshold(37)) && !custom.observe(35, 0, threshold(37)),
            "several verified skipped intervals below full may advance the observation");
        require(custom.observe(43, 1, threshold(37)) && custom.fullTicks() == 37,
            "the generic path must discover a weapon's own non-20-tick boundary");

        ChargeObservation paused = new ChargeObservation();
        paused.observe(18, 0, threshold(20));
        for (int repeat = 0; repeat < 20; repeat++)
            require(!paused.observe(18, 0, threshold(20)), "a paused native clock may repeat its unchanged partial sample");
        require(paused.observe(24, 1, threshold(20)) && paused.fullTicks() == 20,
            "a pause followed by acceleration must retain the same actual boundary");

        ChargeObservation alreadyFull = new ChargeObservation();
        alreadyFull.observe(24, 1, threshold(20));
        verifiedUnknown(alreadyFull, "an initial full sample has no actual not-full/full interval");

        ChargeObservation backwards = new ChargeObservation();
        backwards.observe(18, 0, threshold(20));
        backwards.observe(17, 0, threshold(20));
        verifiedUnknown(backwards, "the verified path must still reject backwards native time");

        ChargeObservation conflictingPause = new ChargeObservation();
        conflictingPause.observe(18, 0, threshold(20));
        conflictingPause.observe(18, 1, threshold(18));
        verifiedUnknown(conflictingPause, "a different state at the same elapsed time cannot establish preparation");

        ChargeObservation changedRule = new ChargeObservation();
        changedRule.observe(18, 0, threshold(20));
        changedRule.observe(24, 1, threshold(16));
        verifiedUnknown(changedRule, "a faster current rule that makes the old partial sample full must invalidate the use");

        ChargeObservation changedWhilePaused = new ChargeObservation();
        changedWhilePaused.observe(18, 0, threshold(20));
        changedWhilePaused.observe(18, 0, threshold(16));
        verifiedUnknown(changedWhilePaused, "even an unchanged reported sample must agree with the current native rule");

        ChargeObservation mismatchedCurrent = new ChargeObservation();
        mismatchedCurrent.observe(18, 0, threshold(20));
        mismatchedCurrent.observe(24, 1, threshold(30));
        verifiedUnknown(mismatchedCurrent, "the actual full sample must agree with the current function at the sampled elapsed time");

        IntUnaryOperator phased = tick -> tick < 20 ? 0 : tick < 22 ? 1 : tick < 24 ? 0 : 1;
        ChargeObservation descendingStage = new ChargeObservation();
        descendingStage.observe(18, 0, phased);
        descendingStage.observe(26, 1, phased);
        verifiedUnknown(descendingStage, "a full/partial/full interval must not select the first temporary full stage");

        IntUnaryOperator temporaryFull = tick -> tick >= 20 && tick < 22 ? 1 : 0;
        ChargeObservation partialEndpoints = new ChargeObservation();
        partialEndpoints.observe(18, 0, temporaryFull);
        partialEndpoints.observe(24, 0, temporaryFull);
        verifiedUnknown(partialEndpoints, "partial endpoints must not conceal an intermediate full stage and decline");

        IntUnaryOperator unknownInside = tick -> tick == 21 ? -1 : threshold(20).applyAsInt(tick);
        ChargeObservation unknownInterval = new ChargeObservation();
        unknownInterval.observe(18, 0, unknownInside);
        unknownInterval.observe(24, 1, unknownInside);
        verifiedUnknown(unknownInterval, "every skipped tick must be readable, including ticks after the first full boundary");

        ChargeObservation unknownActual = new ChargeObservation();
        unknownActual.observe(18, 0, threshold(20));
        unknownActual.observe(24, -1, threshold(20));
        verifiedUnknown(unknownActual, "a predicate cannot replace missing actual sample evidence");

        IntUnaryOperator fullAtZero = tick -> tick == 0 || tick >= 20 ? 1 : 0;
        ChargeObservation invalidOrigin = new ChargeObservation();
        invalidOrigin.observe(18, 0, fullAtZero);
        invalidOrigin.observe(24, 1, fullAtZero);
        verifiedUnknown(invalidOrigin, "the interval's boundary must also validate as not full at elapsed zero");

        ChargeObservation excessiveGap = new ChargeObservation();
        excessiveGap.observe(0, 0, threshold(91));
        excessiveGap.observe(257, 1, threshold(91));
        verifiedUnknown(excessiveGap, "an interval wider than 256 must fail closed instead of inferring from a long hold");
        ChargeObservation excessivePartialGap = new ChargeObservation();
        excessivePartialGap.observe(0, 0, threshold(500));
        excessivePartialGap.observe(257, 0, threshold(500));
        verifiedUnknown(excessivePartialGap, "a very large partial-to-partial gap must not silently reset the evidence baseline");

        ChargeObservation largestGap = new ChargeObservation();
        largestGap.observe(0, 0, threshold(91));
        require(largestGap.observe(256, 1, threshold(91)) && largestGap.fullTicks() == 91,
            "the inclusive 256-tick verification bound must work without hardcoded weapon duration");

        ChargeObservation missingReader = new ChargeObservation();
        missingReader.observe(0, 0, null);
        verifiedUnknown(missingReader, "the interpolation overload cannot operate without a trusted reader");
        missingReader.reset();
        missingReader.observe(0, 0, threshold(1));
        require(missingReader.observe(1, 1, threshold(1)) && missingReader.fullTicks() == 1,
            "resetting an invalid verified observation must permit a new natural preparation");

        ChargeObservation brokenReader = new ChargeObservation();
        brokenReader.observe(18, 0, threshold(20));
        brokenReader.observe(24, 1, tick -> { throw new IllegalStateException("optional reader failed"); });
        verifiedUnknown(brokenReader, "an optional reader exception must invalidate the use without authorizing recovery");

        ChargeObservation changedDuringVerification = new ChargeObservation();
        changedDuringVerification.observe(18, 0, threshold(20));
        int[] oldEndpointReads = {0};
        changedDuringVerification.observe(24, 1, tick -> {
            if (tick == 18 && ++oldEndpointReads[0] > 1) return 1;
            return threshold(20).applyAsInt(tick);
        });
        verifiedUnknown(changedDuringVerification,
            "a reader changing its old endpoint while the interval is inspected must not validate a different rule");

        ChargeObservation nearOverflow = new ChargeObservation();
        nearOverflow.observe(Integer.MAX_VALUE - 1, 0, threshold(Integer.MAX_VALUE));
        nearOverflow.observe(Integer.MAX_VALUE, 1, threshold(Integer.MAX_VALUE));
        verifiedUnknown(nearOverflow, "out-of-range thresholds must reject without an integer loop overflow");

        ChargeObservation strictStillStrict = new ChargeObservation();
        strictStillStrict.observe(18, 0);
        strictStillStrict.observe(24, 1);
        remainsUnknown(strictStillStrict, "the original two-argument API must not gain interpolation permission");
    }

    private static void verifiedUnknown(ChargeObservation observation, String message) {
        for (int tick = 40; tick <= 65; tick++) observation.observe(tick, threshold(60).applyAsInt(tick), threshold(60));
        require(observation.fullTicks() == -1, message);
    }
}
