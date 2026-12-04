package dev.conceptpowers;

import java.util.UUID;

/** Regression checks for an old scheduled projectile stealing a later prepared shot. */
public final class DelayedShotGuardChecks {
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        UUID owner = new UUID(0, 1), other = new UUID(0, 2);
        DelayedShotGuard guard = new DelayedShotGuard();
        require(!guard.ambiguous(owner, 0) && guard.size() == 0 && guard.expiresAt(owner) == -1,
            "an owner with no retired action must have no ambiguity record");

        // A starts at 0; another V press/new action B replaces it at 6. A can still
        // spawn at 10. The same held weapon and nearby birth cannot prove it belongs to B.
        VolleyWindow.Session oldShot = new VolleyWindow.Session(1, 0);
        require(oldShot.release(0), "old shot should release normally");
        guard.retire(owner, oldShot.expiresAt());
        oldShot.close();
        VolleyWindow.Session newShot = new VolleyWindow.Session(2, 6);
        require(newShot.release(6) && newShot.valid(10), "the newer shot itself may still be valid");
        require(guard.ambiguous(owner, 6) && guard.ambiguous(owner, 10),
            "closing A must not allow its late birth to consume B's prepared ability");
        require(guard.ambiguous(owner, 40) && !guard.ambiguous(owner, 41),
            "the old deadline remains ambiguous inclusively, then stops blocking");

        guard.retire(owner, 30);
        require(guard.expiresAt(owner) == 40, "retiring an older/shorter window must never shorten the guard");
        for (int i = 0; i < 1_000; i++) guard.retire(owner, oldShot.expiresAt());
        require(guard.expiresAt(owner) == 40 && guard.size() == 1 && !guard.ambiguous(owner, 41),
            "duplicate retirement must neither leak entries nor renew the old deadline");
        guard.expire(40);
        require(guard.size() == 1 && guard.ambiguous(owner, 40),
            "expiration must not remove the final valid ambiguity tick");
        guard.expire(41);
        require(guard.size() == 0 && guard.expiresAt(owner) == -1,
            "expired ambiguity must release its stored entry");

        guard.retire(owner, 70);
        guard.retire(other, 90);
        guard.retire(owner, 80);
        require(guard.size() == 2 && guard.expiresAt(owner) == 80 && guard.expiresAt(other) == 90,
            "multiple retirements keep only one independent maximum per owner");
        guard.expire(81);
        require(!guard.ambiguous(owner, 81) && guard.ambiguous(other, 81) && guard.size() == 1,
            "one player's expiration must not affect another player's delayed task");

        // Disconnect does not destroy scheduled world work. Re-login/clone uses an
        // equivalent UUID, so the caller must retain this map until the old deadline.
        UUID reconnectedOther = UUID.fromString(other.toString());
        require(reconnectedOther != other && guard.ambiguous(reconnectedOther, 85),
            "re-login with the same UUID must not let a pre-disconnect task steal new preparation");
        guard.expire(91);
        require(!guard.ambiguous(reconnectedOther, 91) && guard.size() == 0,
            "a retained disconnect guard must still expire naturally");

        guard.retire(owner, 0);
        require(guard.ambiguous(owner, 0) && !guard.ambiguous(owner, 1),
            "tick zero deadlines must not be confused with an absent record");
        guard.removeOwner(owner);
        require(guard.size() == 0, "explicit administrative owner removal must work");
        guard.retire(owner, 100);
        guard.retire(other, 120);
        guard.clear();
        require(guard.size() == 0 && !guard.ambiguous(owner, 0) && !guard.ambiguous(other, 0),
            "server teardown must clear every retained deadline");

        try {
            guard.retire(owner, -1);
            throw new AssertionError("negative deadline was accepted");
        } catch (IllegalArgumentException expected) {
            require(guard.size() == 0, "invalid deadlines must not mutate state");
        }

        System.out.println("PASS: old scheduled births cannot claim a newer shot, inclusive ambiguity deadlines, fixed retirement, per-owner isolation, bounded entries, reconnect retention and cleanup");
    }
}
