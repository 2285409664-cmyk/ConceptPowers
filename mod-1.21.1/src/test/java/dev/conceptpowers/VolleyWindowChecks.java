package dev.conceptpowers;

import java.util.UUID;

/** Pure checks for delayed-shot lifetime, admission limits and per-channel idempotence. */
public final class VolleyWindowChecks {
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static UUID projectile(int index) { return new UUID(0, index); }

    private static void invalidConstructor(Runnable constructor) {
        try {
            constructor.run();
            throw new AssertionError("invalid shot constructor was accepted");
        } catch (IllegalArgumentException expected) {
            // Invalid identity and timing inputs must not silently create a usable ticket.
        }
    }

    public static void main(String[] args) {
        VolleyWindow.Session zero = new VolleyWindow.Session(1, 0);
        require(zero.token() == 1 && zero.startTick() == 0 && zero.expiresAt() == 40,
            "tick zero must be a valid start with a 40-tick window");
        require(!zero.valid(-1) && zero.valid(0), "a pre-start query must fail without damaging tick zero");
        require(zero.valid(40), "the final deadline tick must remain usable");
        require(!zero.valid(41) && zero.isClosed(), "the first tick after the deadline must close the window");
        require(!zero.valid(40) && !zero.refresh(41) && !zero.release(41),
            "expired sessions cannot be revived by backwards time, refresh or release");

        VolleyWindow.Session using = new VolleyWindow.Session(2, 10);
        require(using.refresh(30) && using.expiresAt() == 70, "an ongoing use may refresh its deadline");
        require(!using.refresh(29) && using.expiresAt() == 70, "backwards refresh must not change the deadline");
        require(!using.release(29) && !using.released(), "backwards release must not end the valid use");
        require(using.refresh(70) && using.expiresAt() == 110, "refresh at the inclusive deadline remains valid");
        require(using.release(80) && using.released() && using.expiresAt() == 120,
            "release must set one final delayed-spawn deadline");
        require(!using.release(90) && using.expiresAt() == 120,
            "duplicate release must not extend the final deadline");
        require(!using.refresh(100) && using.expiresAt() == 120,
            "a released shot cannot remain alive through use refreshes");
        require(using.valid(120) && !using.valid(121), "released windows must expire at their fixed deadline");

        VolleyWindow.Session duplicate = new VolleyWindow.Session(3, 0, 4);
        UUID first = projectile(1), second = projectile(2), unknown = projectile(100);
        require(!duplicate.claim(first, "momentum", 0), "claims require an admitted projectile");
        require(duplicate.admit(first, 0) && !duplicate.admit(first, 0)
                && !duplicate.admit(first, 1) && duplicate.size() == 1,
            "repeated joins and late-owner retries must not multiply admission");
        require(duplicate.claim(first, "momentum", 1) && !duplicate.claim(first, "momentum", 1)
                && !duplicate.claim(first, "momentum", 2),
            "one projectile must only be charged once in a channel");
        require(duplicate.claim(first, "explosion", 2) && duplicate.claim(first, "restoration", 2),
            "separate channels must not consume one another's claim");
        require(duplicate.admit(second, 2) && duplicate.claim(second, "momentum", 2),
            "another physical member of the same shot may pay separately");
        require(!duplicate.claim(unknown, "momentum", 2) && !duplicate.contains(unknown),
            "claim attempts must never implicitly admit new entities");
        require(!duplicate.admit(null, 2) && !duplicate.claim(first, null, 2)
                && !duplicate.claim(first, " ", 2), "empty claim identities must fail without mutation");
        require(duplicate.expiresAt() == 40, "admissions and claims must not renew the shot");
        require(!duplicate.admit(projectile(3), 1) && !duplicate.claim(second, "explosion", 1),
            "backwards operations cannot add members or spend a channel");
        require(duplicate.claim(second, "explosion", 2), "a rejected backwards claim must not consume the channel");

        VolleyWindow.Session maximum = new VolleyWindow.Session(4, 0, Integer.MAX_VALUE);
        require(maximum.maxCount() == VolleyWindow.MAX_PROJECTILES && maximum.maxCount() == 64,
            "caller-supplied limits must not bypass the shared 64-member bound");
        for (int i = 1; i <= 64; i++) {
            require(maximum.admit(projectile(i), 0), "every original member through 64 must be admitted");
            require(maximum.claim(projectile(i), "momentum", 0), "each original member must claim separately");
        }
        require(!maximum.admit(projectile(65), 0) && maximum.size() == 64,
            "the 65th member must be rejected without expanding state");
        require(!maximum.admit(first, 0) && maximum.claim(first, "explosion", 0),
            "reaching the member limit must not block another channel on an existing member");

        VolleyWindow.Session smaller = new VolleyWindow.Session(5, 0, 2);
        require(smaller.maxCount() == 2 && smaller.admit(first, 0) && smaller.admit(second, 0)
                && !smaller.admit(projectile(3), 0), "a stricter supplied limit must be honored");
        smaller.close();
        smaller.close();
        require(smaller.isClosed() && !smaller.valid(0) && !smaller.refresh(0) && !smaller.release(0)
                && !smaller.claim(first, "momentum", 0) && !smaller.admit(projectile(3), 0),
            "explicit close must be idempotent and reject every subsequent operation");

        VolleyWindow.Session missed = new VolleyWindow.Session(6, 0);
        require(!missed.refresh(41) && !missed.release(41) && missed.isClosed(),
            "a missed use-refresh deadline must not revive an expired session");
        VolleyWindow.Session high = new VolleyWindow.Session(7, Long.MAX_VALUE - 20);
        require(high.expiresAt() == Long.MAX_VALUE && high.release(Long.MAX_VALUE - 10)
                && high.expiresAt() == Long.MAX_VALUE && high.valid(Long.MAX_VALUE),
            "deadline arithmetic must saturate instead of overflowing to a negative tick");
        invalidConstructor(() -> new VolleyWindow.Session(0, 0));
        invalidConstructor(() -> new VolleyWindow.Session(-1, 0));
        invalidConstructor(() -> new VolleyWindow.Session(1, -1));
        invalidConstructor(() -> new VolleyWindow.Session(1, 0, 0));

        System.out.println("PASS: delayed volley boundaries, monotonic time, fixed release deadline, duplicate admission/claims, independent channels, 64-member cap, explicit close and overflow");
    }
}
